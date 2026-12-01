package app.semplice.player

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.cachedIn
import app.semplice.player.data.AppSettings
import app.semplice.player.data.LauncherIconMode
import app.semplice.player.data.ThemeMode
import app.semplice.player.library.Track
import app.semplice.player.library.TrackFilter
import app.semplice.player.library.TrackOrder
import app.semplice.player.library.TrackSelection
import app.semplice.player.playback.PlaybackClient
import app.semplice.player.playback.asMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.sempliceGraph
    val library = graph.library
    val covers = graph.covers
    val playback = PlaybackClient(app)
    internal val updates = graph.updates
    val settings = graph.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())
    val favorites = library.favorites.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val playlists = library.playlists.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    // Keep a paging snapshot for each tab's root lists so restoring scroll doesn't
    // briefly present an empty/header-only list or load again from the first track.
    private val rootTrackLists = listOf(TrackFilter.ALL, TrackFilter.FAVORITES).flatMap { filter ->
        TrackOrder.entries.map { order -> TrackSelection(filter = filter, order = order) }
    }.associateWith { library.tracks(it).cachedIn(viewModelScope) }
    private val rootGroups = listOf(TrackFilter.ALBUM, TrackFilter.ARTIST, TrackFilter.FOLDER)
        .associateWith { library.groups(it).cachedIn(viewModelScope) }
    private val messageBus = Channel<Int>(Channel.BUFFERED)
    val messages = messageBus.receiveAsFlow()
    private var startPlayback: Job? = null

    init { library.startObserving() }

    fun onVisible() {
        library.requestScan()
        playback.connect()
        viewModelScope.launch { graph.downloads.retireLegacyDownloads() }
        runAction(R.string.launcher_icon_failed) { graph.launcherIcons.reconcile() }
    }

    internal fun tracks(selection: TrackSelection) = rootTrackLists[selection] ?: library.tracks(selection)
    internal fun groups(filter: TrackFilter) = rootGroups.getValue(filter)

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
    fun setTheme(value: ThemeMode) = runAction { graph.settings.setTheme(value) }
    fun setLauncherIcon(value: LauncherIconMode) = runAction(R.string.launcher_icon_failed) { graph.launcherIcons.choose(value) }
    fun showMessage(message: Int) { messageBus.trySend(message) }
    fun onAudioPermissionResult(granted: Boolean) {
        library.requestScan()
        runAction { graph.settings.recordAudioPermission(granted) }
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
