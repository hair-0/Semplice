package app.semplice.player

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.semplice.player.data.AppSettings
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.library.Track
import app.semplice.player.library.TrackSelection
import app.semplice.player.playback.PlaybackClient
import app.semplice.player.playback.asMediaItem
import app.semplice.player.sources.CatalogItem
import app.semplice.player.sources.ManifestError
import app.semplice.player.sources.SourceFormatException
import app.semplice.player.sources.SourceManifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.sempliceGraph
    val library = graph.library
    val covers = graph.covers
    val catalog = graph.catalog
    val playback = PlaybackClient(app)
    val settings = graph.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())
    val favorites = library.favorites.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val playlists = library.playlists.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val downloads = graph.downloads.tasks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val messageBus = Channel<Int>(Channel.BUFFERED)
    val messages = messageBus.receiveAsFlow()
    private val mutableImporting = MutableStateFlow(false)
    val importing = mutableImporting.asStateFlow()
    private var startPlayback: Job? = null

    init { library.startObserving() }

    fun onVisible() {
        library.requestScan()
        playback.connect()
        runAction { graph.downloads.reconcile() }
    }

    fun play(track: Track, selection: TrackSelection? = null) {
        startPlayback?.cancel()
        startPlayback = runAction(R.string.failed_playback) {
            val rows = selection?.let { library.queueTracks(it) }.orEmpty()
            val start = rows.indexOfFirst { it.id == track.id }
            val items = withContext(Dispatchers.Default) {
                if (start < 0) listOf(track.asMediaItem()) else rows.map { it.asMediaItem() }
            }
            if (!playback.play(items, start.coerceAtLeast(0))) messageBus.trySend(R.string.player_connecting)
        }
    }

    fun addToQueue(track: Track, next: Boolean) = runAction(R.string.failed_playback) {
        if (!playback.add(track.asMediaItem(), next)) messageBus.trySend(R.string.player_connecting)
        else messageBus.trySend(if (next) R.string.play_next_added else R.string.queue_added)
    }

    fun importAudio(uri: Uri) = runAction(R.string.failed_audio_import) {
        library.importDocument(uri)
        messageBus.trySend(R.string.audio_added)
    }

    fun toggleFavorite(id: String) = runAction { library.toggleFavorite(id) }
    fun createPlaylist(name: String, addId: String? = null) = runAction {
        val created = library.createPlaylist(name)
        if (addId != null) library.addToPlaylist(created, addId)
        messageBus.trySend(if (addId == null) R.string.playlist_created else R.string.playlist_added)
    }
    fun renamePlaylist(id: Long, name: String) = runAction { library.renamePlaylist(id, name) }
    fun deletePlaylist(id: Long) = runAction { library.deletePlaylist(id) }
    fun addToPlaylist(id: Long, track: Track) = runAction {
        library.addToPlaylist(id, track.id)
        messageBus.trySend(R.string.playlist_added)
    }
    fun removeFromPlaylist(id: Long, track: Track) = runAction { library.removeFromPlaylist(id, track.id) }

    fun setGlass(value: Boolean) = runAction { graph.settings.setGlass(value) }
    fun setDynamicColor(value: Boolean) = runAction { graph.settings.setDynamicColor(value) }

    fun importSource(uri: Uri) = importSource { catalog.fromFile(uri) }
    fun importSource(url: String) = importSource { catalog.fromUrl(url) }
    fun importDemo() = importSource { catalog.demo() }
    fun removeSource(id: String) = runAction { catalog.remove(id) }

    private fun importSource(load: suspend () -> SourceManifest) {
        if (!mutableImporting.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                catalog.install(load())
                messageBus.trySend(R.string.source_installed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceFormatException) {
                messageBus.trySend(when (e.error) {
                    ManifestError.VERSION -> R.string.source_invalid_version
                    ManifestError.URL -> R.string.source_invalid_url
                    ManifestError.TOO_LARGE -> R.string.source_too_large
                    ManifestError.AUDIO_TYPE -> R.string.source_invalid_type
                    ManifestError.DUPLICATE -> R.string.source_duplicate
                    else -> R.string.source_invalid_manifest
                })
            } catch (_: Exception) {
                messageBus.trySend(R.string.source_unreadable)
            } finally {
                mutableImporting.value = false
            }
        }
    }

    fun download(item: CatalogItem, current: DownloadTask?) = runAction(R.string.download_transfer_error) {
        val key = current?.trackKey
        val track = key?.let { library.availableByIds(listOf(it))[it] }
        if (track != null) play(track) else graph.downloads.enqueue(item)
    }
    fun retry(task: DownloadTask) = runAction(R.string.download_transfer_error) { graph.downloads.retry(task) }
    fun cancel(task: DownloadTask) = runAction { graph.downloads.cancel(task) }
    fun playDownload(task: DownloadTask) = runAction(R.string.download_file_missing) {
        val key = task.trackKey
        val track = key?.let { library.availableByIds(listOf(it))[it] }
        if (track == null) messageBus.trySend(R.string.download_file_missing)
        else play(track)
    }

    private fun runAction(error: Int = R.string.action_failed, block: suspend () -> Unit): Job =
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                messageBus.trySend(error)
            }
        }

    override fun onCleared() { playback.close() }
}
