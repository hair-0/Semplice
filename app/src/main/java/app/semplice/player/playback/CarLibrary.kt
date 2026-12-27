package app.semplice.player.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession.ControllerInfo
import androidx.media3.session.SessionError
import app.semplice.player.R
import app.semplice.player.library.Track
import app.semplice.player.library.TrackFilter
import app.semplice.player.library.TrackSelection
import app.semplice.player.sempliceGraph
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** Android Auto also has clients that ignore pageSize. Keep each Binder reply bounded. */
@OptIn(UnstableApi::class)
internal open class CarLibrary(private val context: Context, private val scope: CoroutineScope) : MediaLibrarySession.Callback {
    private val library get() = context.sempliceGraph.library
    private val root = folder("root", context.getString(R.string.app_name))
    private val sections = listOf(
        folder("songs", context.getString(R.string.category_songs)),
        folder("playlists", context.getString(R.string.category_playlists)),
        folder("favorites", context.getString(R.string.category_favorites)),
        folder("recent", context.getString(R.string.history_title)),
    )

    private fun folder(id: String, title: String) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()).build()

    private fun trackItem(track: Track) = MediaItem.Builder().setMediaId("track/" + track.id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(context.sempliceGraph.languages.title(track.id, track.title))
            .setArtist(track.artist).setAlbumTitle(track.album).setIsBrowsable(false).setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build()).build()

    private fun <T> async(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        val job = scope.launch {
            try { future.set(block()) }
            catch (e: CancellationException) { future.cancel(false); throw e }
            catch (e: Exception) { future.setException(e) }
        }
        job.invokeOnCompletion { if (!future.isDone) future.cancel(false) }
        future.addListener({ if (future.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
        return future
    }

    override fun onGetLibraryRoot(session: MediaLibrarySession, browser: ControllerInfo, params: LibraryParams?) =
        Futures.immediateFuture(LibraryResult.ofItem(root, params))

    override fun onGetItem(session: MediaLibrarySession, browser: ControllerInfo, mediaId: String):
            ListenableFuture<LibraryResult<MediaItem>> = async {
        val entry = when {
            mediaId == root.mediaId -> root
            mediaId.startsWith("track/") -> library.track(mediaId.removePrefix("track/"))?.takeIf(Track::available)?.let(::trackItem)
            mediaId.startsWith("list/") -> library.playlists.first().firstOrNull { "list/" + it.id == mediaId }?.let { folder(mediaId, it.name) }
            else -> sections.firstOrNull { it.mediaId == mediaId }
        }
        if (entry == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE) else LibraryResult.ofItem(entry, null)
    }

    private suspend fun byIds(ids: List<String>): List<MediaItem> {
        val tracks = library.availableByIds(ids)
        return ids.mapNotNull { id -> tracks[id]?.let(::trackItem) }
    }

    private suspend fun items(parent: String, offset: Int, size: Int): List<MediaItem> {
        if (parent == root.mediaId) return sections.drop(offset).take(size)
        val hasNext: Boolean
        val page = if (parent == "playlists") {
            val playlists = library.playlists.first()
            hasNext = offset + size < playlists.size
            playlists.drop(offset).take(size).map { folder("list/" + it.id, it.name) }
        } else {
            val ids = when {
                parent == "songs" -> library.selectionIds(TrackSelection(), size + 1, offset)
                parent == "favorites" -> library.selectionIds(TrackSelection(TrackFilter.FAVORITES), size + 1, offset)
                parent == "recent" -> context.sempliceGraph.db.history().recent().first().drop(offset).take(size + 1).map { it.mediaId }
                parent.startsWith("list/") -> {
                    val number = parent.removePrefix("list/").toLongOrNull() ?: return emptyList()
                    library.selectionIds(TrackSelection(TrackFilter.PLAYLIST, number.toString()), size + 1, offset)
                }
                else -> return emptyList()
            }
            hasNext = ids.size > size
            byIds(ids.take(size))
        }
        return if (hasNext && size == 80)
            page + folder("more/${offset + size}/$parent", context.getString(R.string.bili_more))
        else page
    }

    override fun onGetChildren(session: MediaLibrarySession, browser: ControllerInfo, parentId: String, page: Int, pageSize: Int,
        params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = async {
        val size = pageSize.coerceIn(1, 80)
        val path = parentId.split('/', limit = 3)
        val continuation = path.size == 3 && path.first() == "more"
        val offset = (if (continuation) path[1].toLongOrNull()?.coerceIn(0, Int.MAX_VALUE.toLong()) ?: 0L else 0L) + page.toLong() * size
        val rows = if (offset in 0..Int.MAX_VALUE.toLong() - size)
            items(if (continuation) path[2] else parentId, offset.toInt(), size) else emptyList()
        LibraryResult.ofItemList(rows, params)
    }

    private suspend fun search(query: String) = if (query.isBlank()) emptyList()
        else library.selectionIds(TrackSelection(query = query.take(200)), limit = 80)
    override fun onSearch(session: MediaLibrarySession, browser: ControllerInfo, query: String, params: LibraryParams?) = async {
        session.notifySearchResultChanged(browser, query, search(query).size, params)
        LibraryResult.ofVoid(params)
    }

    override fun onGetSearchResult(session: MediaLibrarySession, browser: ControllerInfo, query: String, page: Int, pageSize: Int,
        params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = async {
        val size = pageSize.coerceIn(1, 80)
        val ids = search(query).drop(page.coerceIn(0, 80) * size).take(size)
        LibraryResult.ofItemList(byIds(ids), params)
    }

    // Only local IDs from this catalog may resolve to content://. Never use controller-supplied URIs or extras.
    protected fun resolveTrusted(requests: List<MediaItem>) = async {
        val ids = requests.take(80).flatMap { request ->
            val query = request.requestMetadata.searchQuery
            when {
                request.mediaId.startsWith("track/") -> listOf(request.mediaId.removePrefix("track/"))
                !query.isNullOrBlank() -> search(query).take(1)
                else -> emptyList()
            }
        }
        val tracks = library.availableByIds(ids)
        ids.mapNotNull { id -> tracks[id]?.takeIf { it.uri.startsWith("content://") }?.asMediaItem()?.withQueueIdentity() }
    }
}
