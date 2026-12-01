package app.semplice.player.library

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.provider.MediaStore
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import app.semplice.player.data.SempliceDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ScanState(val running: Boolean = false, val failed: Boolean = false)

class LibraryRepository(
    private val context: Context,
    private val db: SempliceDatabase,
    private val appScope: CoroutineScope,
) {
    private val dao = db.library()
    private val index = MediaIndex(context)
    private val scans = Channel<Unit>(Channel.CONFLATED)
    private val scanLock = Mutex()
    private var started = false
    private val mutableScan = MutableStateFlow(ScanState())
    val scanState = mutableScan.asStateFlow()
    private val mutablePermission = MutableStateFlow(index.hasAudioPermission())
    val hasPermission = mutablePermission.asStateFlow()
    val audioPermission: String get() = MediaIndex.audioPermission
    val count = dao.count()
    val favorites = dao.favoriteIds().map(List<String>::toSet)
    val playlists = dao.playlists()
    fun playlistMembers(playlist: Long) = dao.playlistMemberIds(playlist).map(List<String>::toSet)

    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean, uri: Uri?) { requestScan() }
    }

    @OptIn(FlowPreview::class)
    @Synchronized
    fun startObserving() {
        if (started) return
        started = true
        context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
        appScope.launch { scans.receiveAsFlow().debounce(350).collect { refreshNow() } }
    }

    fun requestScan() {
        mutablePermission.value = index.hasAudioPermission()
        scans.trySend(Unit)
    }

    suspend fun refreshNow() = withContext(Dispatchers.IO) {
        scanLock.withLock {
            mutableScan.value = ScanState(running = true)
            try {
                val hasPermission = index.hasAudioPermission()
                mutablePermission.value = hasPermission
                val known = dao.indexRows()
                val previous = known.associateBy { it.id }
                val readableDocs = index.readableDocuments(known)
                val volumes = index.volumes()
                val found = mutableMapOf<String, Track>()
                val scannedVolumes = mutableSetOf<String>()
                for (volume in volumes) {
                    val items = runCatching { index.readVolume(volume) }.getOrNull() ?: continue
                    scannedVolumes.add(volume)
                    for (item in items) {
                        found[item.id] = item.copy(documentUri = previous[item.id]?.documentUri)
                    }
                }
                val changed = found.values.filter { it != previous[it.id] }.toMutableList()
                for (old in known) {
                    if (old.id in found) continue
                    val document = old.documentUri
                    val updated = when {
                        document != null && document in readableDocs -> old.copy(uri = document, available = true)
                        old.volume == null || old.volume in scannedVolumes || old.volume !in volumes ||
                            (!hasPermission && !old.ownedByApp) -> old.copy(available = false)
                        else -> old // A transient provider failure isn't evidence of deletion.
                    }
                    if (old != updated) changed.add(updated)
                }
                storeChanges(changed)
                mutableScan.value = ScanState(failed = scannedVolumes.size < volumes.size)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableScan.value = ScanState(failed = true)
            } finally {
                if (mutableScan.value.running) mutableScan.value = ScanState()
            }
        }
    }

    fun tracks(selection: TrackSelection): Flow<PagingData<Track>> = Pager(pagingConfig) {
        if (selection.filter == TrackFilter.PLAYLIST) dao.playlistTracks(selection.key.toLong())
        else dao.tracks(selection.filter.name, selection.key, searchPattern(selection.query), selection.order.name)
    }.flow

    fun groups(filter: TrackFilter): Flow<PagingData<LibraryGroup>> = Pager(pagingConfig) {
        dao.groups(filter.name)
    }.flow

    suspend fun queueTracks(selection: TrackSelection): List<Track> =
        if (selection.filter == TrackFilter.PLAYLIST) dao.playlistTracksForQueue(selection.key.toLong())
        else dao.tracksForQueue(selection.filter.name, selection.key, searchPattern(selection.query), selection.order.name)

    suspend fun availableByIds(ids: List<String>): Map<String, Track> =
        ids.distinct().chunked(500).flatMap { dao.availableTracks(it) }.associateBy { it.id }

    fun observeTrack(id: String) = dao.observeTrack(id)

    suspend fun importDocument(uri: Uri) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            require(uri.scheme == ContentResolver.SCHEME_CONTENT)
            val resolver = context.contentResolver
            val alreadyGranted = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                val track = index.readDocument(uri)
                val previous = dao.track(track.id)
                dao.upsertTracks(listOf(track.copy(dateAdded = previous?.dateAdded ?: track.dateAdded)))
                val oldDocument = previous?.documentUri
                if (oldDocument != null && oldDocument != uri.toString()) {
                    runCatching { resolver.releasePersistableUriPermission(Uri.parse(oldDocument), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                }
            } catch (e: Exception) {
                if (!alreadyGranted) runCatching {
                    resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                throw e
            }
        }
    }

    suspend fun indexPublished(uri: Uri): Track = withContext(Dispatchers.IO) {
        scanLock.withLock {
            val track = index.readMedia(uri) ?: error("Published audio is not indexed")
            val merged = track.copy(documentUri = dao.track(track.id)?.documentUri)
            dao.upsertTracks(listOf(merged))
            merged
        }
    }

    private suspend fun storeChanges(updates: List<Track>) {
        if (updates.isEmpty()) return
        db.withTransaction { updates.chunked(256).forEach { dao.upsertTracks(it) } }
    }

    suspend fun toggleFavorite(id: String) {
        db.withTransaction {
            val item = Favorite(id)
            if (dao.isFavorite(id)) dao.deleteFavorite(item) else dao.addFavorite(item)
        }
    }

    suspend fun createPlaylist(name: String) = dao.createPlaylist(Playlist(name = playlistName(name)))
    suspend fun renamePlaylist(id: Long, name: String) = dao.renamePlaylist(id, playlistName(name))
    suspend fun deletePlaylist(id: Long) = dao.deletePlaylist(id)
    suspend fun removeFromPlaylist(id: Long, trackId: String) = dao.removeFromPlaylist(id, trackId)
    suspend fun addToPlaylist(id: Long, trackId: String) {
        db.withTransaction {
            if (dao.playlistExists(id)) dao.addToPlaylist(PlaylistEntry(id, trackId, dao.nextPosition(id)))
        }
    }

    private fun playlistName(input: String) = input.trim().also { require(it.isNotEmpty() && it.length <= 80) }

    companion object {
        private val pagingConfig = PagingConfig(pageSize = 48, prefetchDistance = 12, maxSize = 240, enablePlaceholders = false)
    }
}
