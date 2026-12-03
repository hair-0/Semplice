package app.semplice.player

import android.app.Application
import app.semplice.player.ai.AiChange
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.ai.MusicCandidate
import android.app.RecoverableSecurityException
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.cachedIn
import app.semplice.player.data.AppSettings
import app.semplice.player.data.OnlineFavorite
import app.semplice.player.data.SearchRecord
import androidx.room.withTransaction
import app.semplice.player.data.AccentMode
import app.semplice.player.data.LauncherIconMode
import app.semplice.player.data.SystemThemeSlot
import app.semplice.player.data.ThemePack
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.downloads.DownloadStage
import app.semplice.player.library.LibraryCategory
import app.semplice.player.library.Track
import app.semplice.player.library.TrackFilter
import app.semplice.player.library.TrackOrder
import app.semplice.player.library.TrackSelection
import app.semplice.player.library.TrackTags
import app.semplice.player.library.TagWriteException
import app.semplice.player.library.TagWriteFailure
import app.semplice.player.library.WrongFolder
import app.semplice.player.playback.PlaybackClient
import app.semplice.player.playback.HistoryEntry
import app.semplice.player.playback.QueueSong
import app.semplice.player.playback.asMediaItem
import app.semplice.player.plugins.BiliAction
import app.semplice.player.plugins.BiliBrowser
import app.semplice.player.plugins.BiliQuery
import app.semplice.player.plugins.bilibiliPage
import app.semplice.player.plugins.historyKeyword
import app.semplice.player.plugins.parseBiliQuery
import app.semplice.player.plugins.BILI_DOWNLOAD_SOURCE
import app.semplice.player.plugins.PluginTrack
import app.semplice.player.plugins.biliTrackId
import app.semplice.player.plugins.downloadKey
import app.semplice.player.plugins.parseBiliTrackKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.sempliceGraph
    val library = graph.library
    val covers = graph.covers
    internal val biliArtwork = graph.biliArtwork
    internal val themeImages = graph.themeImages
    internal val lyrics = graph.lyrics
    private val lyricChanges = MutableStateFlow(0)
    internal val lyricRevision = lyricChanges.asStateFlow()
    val playback = PlaybackClient(app)
    internal val updates = graph.updates
    internal val effects = graph.effects
    internal val aiTools = graph.aiTools
    internal suspend fun applyAiChange(original: Track, candidate: MusicCandidate) {
        val current = library.availableByIds(listOf(original.id))[original.id] ?: throw AiFailure(AiIssue.CHANGED)
        if (original.title != current.title || original.artist != current.artist ||
            original.album != current.album || original.durationMs != current.durationMs) throw AiFailure(AiIssue.CHANGED)
        when (val change = candidate.change) {
            is AiChange.Lyrics -> { lyrics.saveText(current.id, change.text); lyricChanges.value++ }
            is AiChange.Cover -> covers.setOverride(current.id, aiTools.cover(change.release))
            is AiChange.Metadata -> library.saveMetadata(current.id, change.tags)
        }
    }
    internal val fileTags = graph.fileTags
    val settings = graph.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())
    val favorites = library.favorites.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val playlists = library.playlists.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val history = graph.history.recent.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val pluginDownloads = graph.downloads.pluginTasks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    internal val biliBrowser = BiliBrowser(graph.bilibili, viewModelScope, graph.biliPacer, ::biliAction)
    internal val searchHistory = graph.db.organizing().searchHistory(graph.bilibili.providerId)
    internal fun searchBilibili(input: String) {
        biliBrowser.search(input)
        val parsed = runCatching { parseBiliQuery(input) }.getOrNull() ?: return
        val (key, label) = when (parsed) {
            is BiliQuery.Keyword -> "query:" + historyKeyword(parsed.text) to parsed.text
            is BiliQuery.Video -> "video:${parsed.id}:${parsed.part}" to bilibiliPage(parsed.id, parsed.part).toString()
        }
        runAction {
            val dao = graph.db.organizing()
            graph.db.withTransaction {
                dao.saveSearch(SearchRecord(graph.bilibili.providerId, key, label, System.currentTimeMillis()))
                dao.pruneSearches(graph.bilibili.providerId)
            }
        }
    }
    internal fun deleteSearchHistory(keys: Set<String>) = runAction {
        graph.db.organizing().deleteSearches(graph.bilibili.providerId, keys.toList())
    }
    internal fun deleteDownloadRecords(tasks: List<DownloadTask>) = runAction { graph.downloads.deleteRecords(tasks) }
    // Keep a paging snapshot for each tab's root lists so restoring scroll doesn't
    // briefly present an empty/header-only list or load again from the first track.
    private val rootTrackLists = listOf(TrackFilter.ALL, TrackFilter.FAVORITES).flatMap { filter ->
        TrackOrder.entries.map { order -> TrackSelection(filter = filter, order = order) }
    }.associateWith { library.tracks(it).cachedIn(viewModelScope) }
    private val rootGroups = listOf(TrackFilter.ALBUM, TrackFilter.ARTIST, TrackFilter.FOLDER)
        .associateWith { library.groups(it).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()) }
    private val messageBus = Channel<Int>(Channel.BUFFERED)
    val messages = messageBus.receiveAsFlow()
    private val textBus = Channel<String>(Channel.BUFFERED)
    internal val textMessages = textBus.receiveAsFlow()
    internal fun showText(text: String) { textBus.trySend(text) }
    private var startPlayback: Job? = null
    private val folderScans = mutableMapOf<String, Job>()

    fun onVisible() {
        runAction { library.refreshNow() }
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

    internal fun biliAction(track: PluginTrack, action: BiliAction) {
        if (action == BiliAction.PLAY) {
            startPlayback?.cancel()
            startPlayback = runAction(R.string.failed_playback) {
                if (!graph.settings.settings.first().bilibiliEnabled) showMessage(R.string.bili_disabled)
                else if (!playback.play(listOf(track.asMediaItem()), 0)) showMessage(R.string.player_connecting)
            }
        } else {
            runAction(R.string.bili_download_failed) {
                if (graph.settings.settings.first().bilibiliEnabled) {
                    graph.downloads.enqueue(track)
                    showMessage(R.string.bili_download_queued)
                } else showMessage(R.string.bili_disabled)
            }
        }
    }
    fun cancelDownload(task: DownloadTask) = runAction(R.string.bili_download_failed) { graph.downloads.cancel(task) }
    fun retryDownload(task: DownloadTask) = runAction(R.string.bili_download_failed) {
        if (graph.settings.settings.first().bilibiliEnabled) graph.downloads.retry(task)
        else showMessage(R.string.bili_disabled)
    }
    fun playDownload(task: DownloadTask) = runAction(R.string.failed_playback) {
        val key = task.trackKey ?: return@runAction
        val track = library.availableByIds(listOf(key))[key]
        if (track == null) showMessage(R.string.metadata_no_track) else play(track)
    }
    internal fun downloadPlaying(song: QueueSong) = runAction(R.string.bili_download_failed) {
        val id = parseBiliTrackKey(song.id.removePrefix("plugin:bilibili:")) ?: return@runAction
        if (!graph.settings.settings.first().bilibiliEnabled) {
            showMessage(R.string.bili_disabled)
            return@runAction
        }
        val task = graph.bilibili.tracks(id.sourceId).firstOrNull { it.id == id } ?: error("Audio not found")
        graph.downloads.enqueue(task)
        showMessage(R.string.bili_download_queued)
    }
    fun playHistory(entry: HistoryEntry) {
        startPlayback?.cancel()
        startPlayback = runAction(R.string.failed_playback) {
            val online = entry.videoId?.let { video -> entry.cid?.let { biliTrackId(video, it) } }
            val localId = if (online == null) entry.mediaId else
                withContext(Dispatchers.IO) { graph.downloads.published(BILI_DOWNLOAD_SOURCE, online.downloadKey()) }
            val localItem = localId?.let { library.availableByIds(listOf(it))[it] }
            val item = when {
                localItem != null -> localItem.asMediaItem()
                online == null -> { showMessage(R.string.history_unavailable); return@runAction }
                !graph.settings.settings.first().bilibiliEnabled -> { showMessage(R.string.bili_disabled); return@runAction }
                else -> graph.bilibili.tracks(online.sourceId).firstOrNull { it.id == online }?.asMediaItem()
                    ?: run { showMessage(R.string.history_unavailable); return@runAction }
            }
            if (!playback.play(listOf(item), 0)) showMessage(R.string.player_connecting)
        }
    }
    fun removeHistory(id: String) = graph.history.remove(id)
    fun clearHistory() = graph.history.clear()
    internal fun importLyrics(id: String, uri: Uri) = runAction(R.string.player_lyrics_failed) {
        lyrics.import(id, uri)
        lyricChanges.value++
    }
    internal fun clearLyrics(id: String) = runAction(R.string.player_lyrics_failed) {
        lyrics.clear(id)
        lyricChanges.value++
    }

    fun importAudio(uri: Uri) = importAudio(listOf(uri))
    fun importAudio(uris: List<Uri>) = runAction(R.string.failed_audio_import) {
        var added = 0
        var skipped = 0
        for (uri in uris.distinct()) {
            try { library.importDocument(uri); added++ }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { skipped++ }
        }
        val resources = getApplication<Application>().resources
        showText(resources.getString(R.string.manual_import_report, added, skipped))
    }
    internal fun addScanExclusion(uri: Uri) = runAction(R.string.folder_import_failed) { library.addExclusion(uri) }
    internal fun setScanExclusion(rule: app.semplice.player.data.ScanExclusion, enabled: Boolean) =
        runAction { library.setExclusion(rule, enabled) }
    internal fun removeScanExclusion(rule: app.semplice.player.data.ScanExclusion) =
        runAction { library.removeExclusion(rule) }

    fun addMusicFolder(uri: Uri, expected: String?) = runAction(R.string.folder_import_failed) {
        try {
            rescanFolder(library.authorizeFolder(uri, expected))
        } catch (_: WrongFolder) {
            showMessage(R.string.folder_wrong_selection)
        } catch (_: SecurityException) {
            showMessage(R.string.folder_reauthorization_needed)
        }
    }

    fun rescanFolder(uri: String) {
        if (folderScans[uri]?.isCompleted == false) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                library.rescanFolder(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showMessage(R.string.folder_import_failed)
            } finally {
                folderScans.remove(uri)
            }
        }
        folderScans[uri] = job
        job.start()
    }
    fun cancelFolderScan(uri: String) { folderScans[uri]?.cancel() }
    fun removeMusicFolder(uri: String) = runAction(R.string.folder_import_failed) { library.removeFolder(uri) }

    internal suspend fun editMetadata(id: String, tags: TrackTags?) {
        if (tags != null && tags.title.isBlank()) {
            showMessage(R.string.metadata_empty_title)
            return
        }
        library.saveMetadata(id, tags)
        showMessage(R.string.metadata_saved)
    }

    internal suspend fun writeMetadata(
        id: String, tags: TrackTags, permissionUri: Uri?, mayAsk: Boolean, restoring: Boolean,
    ): MetadataResult {
        val track = library.track(id)?.takeIf { it.available } ?: return MetadataResult.Error(R.string.metadata_no_track)
        if (!restoring && !graph.settings.settings.first().writeFileTags) {
            return MetadataResult.Error(R.string.metadata_unwritable)
        }
        val value = tags.normalized()
        if (!restoring && value.title.isBlank()) return MetadataResult.Error(R.string.metadata_empty_title)
        val uri = permissionUri ?: Uri.parse(track.uri)
        var resume: () -> Unit = {}
        val pause: suspend () -> Unit = {
            withContext(Dispatchers.Main.immediate) { resume = playback.holdFileForTagWrite(id) }
        }
        return try {
            if (restoring) {
                fileTags.restore(track, uri, pause)
            } else {
                fileTags.write(track, uri, value, pause)
                withContext(NonCancellable) { library.saveMetadata(id, value, written = true) }
            }
            MetadataResult.Saved
        } catch (err: CancellationException) {
            throw err
        } catch (err: TagWriteException) {
            MetadataResult.Error(when (err.failure) {
                TagWriteFailure.UNSUPPORTED -> R.string.metadata_unwritable
                TagWriteFailure.WRONG_FILE -> R.string.metadata_choose_original
                TagWriteFailure.FILE_CHANGED -> R.string.metadata_file_changed
                TagWriteFailure.RECOVERY -> R.string.metadata_recovery_needed
                TagWriteFailure.WRITE_FAILED -> R.string.metadata_write_failed
            })
        } catch (err: SecurityException) {
            if (!mayAsk) MetadataResult.Error(R.string.metadata_write_denied)
            else if (uri.authority != MediaStore.AUTHORITY) MetadataResult.ChooseDocument
            else if (Build.VERSION.SDK_INT >= 30) {
                val app = getApplication<Application>()
                val request = runCatching { MediaStore.createWriteRequest(app.contentResolver, listOf(uri)) }.getOrNull()
                if (request == null) MetadataResult.ChooseDocument else MetadataResult.Consent(request.intentSender)
            } else if (err is RecoverableSecurityException) {
                MetadataResult.Consent(err.userAction.actionIntent.intentSender)
            } else MetadataResult.ChooseDocument
        } catch (_: java.io.FileNotFoundException) {
            if (mayAsk && uri.authority != MediaStore.AUTHORITY) MetadataResult.ChooseDocument
            else MetadataResult.Error(R.string.metadata_unwritable)
        } catch (_: Exception) {
            MetadataResult.Error(R.string.metadata_write_failed)
        } catch (_: LinkageError) {
            MetadataResult.Error(R.string.metadata_unwritable)
        } finally {
            resume()
        }
    }

    internal fun favoriteQueue(items: List<QueueSong>) = runAction {
        val online = items.mapNotNull { song ->
            if (!song.id.startsWith("plugin:bilibili:")) return@mapNotNull null
            val id = parseBiliTrackKey(song.id.removePrefix("plugin:bilibili:")) ?: return@mapNotNull null
            OnlineFavorite(id.providerId, id.sourceId, id.trackId, song.title, song.artist, song.album, song.artwork)
        }
        library.favoriteBatch(items.map { it.id }.filterNot { it.startsWith("plugin:") }, online)
        showMessage(R.string.queue_favorited)
    }
    internal fun removeOnlineFavorite(item: OnlineFavorite) = runAction { library.removeOnlineFavorite(item) }
    internal fun playOnlineFavorite(favorite: OnlineFavorite) {
        startPlayback?.cancel()
        startPlayback = runAction(R.string.failed_playback) {
            if (!graph.settings.settings.first().bilibiliEnabled) {
                showMessage(R.string.bili_disabled)
                return@runAction
            }
            val item = graph.bilibili.tracks(favorite.video).firstOrNull { it.id.trackId == favorite.part } ?: error("No audio")
            if (!playback.play(listOf(item.asMediaItem()), 0)) showMessage(R.string.player_connecting)
        }
    }

    fun toggleFavorite(id: String) = runAction { library.toggleFavorite(id) }
    fun createPlaylist(name: String, addId: String? = null, onCreated: ((Long) -> Unit)? = null) = runAction {
        val created = library.createPlaylist(name)
        if (addId != null) library.addToPlaylist(created, addId)
        onCreated?.invoke(created)
        messageBus.trySend(if (addId == null) R.string.playlist_created else R.string.playlist_added)
    }
    fun renamePlaylist(id: Long, name: String) = runAction { library.renamePlaylist(id, name) }
    fun deletePlaylist(id: Long) = runAction { library.deletePlaylist(id) }
    fun setPlaylistStar(id: Long, starred: Boolean) = runAction { library.setPlaylistStar(id, starred) }
    fun managePlaylists(ids: Set<Long>, removeStarsOnly: Boolean) = runAction { library.managePlaylists(ids, removeStarsOnly) }
    fun addToPlaylist(id: Long, track: Track) = runAction {
        library.addToPlaylist(id, track.id)
        messageBus.trySend(R.string.playlist_added)
    }
    fun removeFromPlaylist(id: Long, track: Track) = runAction { library.removeFromPlaylist(id, track.id) }

    fun setGlass(value: Boolean) = runAction { graph.settings.setGlass(value) }
    fun setFollowSystem(value: Boolean, systemDark: Boolean) = runAction { graph.settings.setFollowSystem(value, systemDark) }
    fun chooseTheme(value: ThemePack, systemDark: Boolean) = runAction { graph.settings.chooseTheme(value, systemDark) }
    fun bindTheme(slot: SystemThemeSlot, value: ThemePack) = runAction { graph.settings.bindTheme(slot, value) }
    fun setAccent(value: AccentMode) = runAction { graph.settings.setAccent(value) }
    fun setAlphabet(value: Boolean) = runAction { graph.settings.setAlphabet(value) }
    fun setHistoryShortcut(value: Boolean) = runAction { graph.settings.setHistoryShortcut(value) }
    fun setDownloadsShortcut(value: Boolean) = runAction { graph.settings.setDownloadsShortcut(value) }
    fun replaceWallpaper(pack: ThemePack, uri: Uri) = runAction(R.string.wallpaper_failed) { themeImages.replace(pack, uri) }
    fun removeWallpaper(pack: ThemePack) = runAction(R.string.wallpaper_failed) { themeImages.remove(pack) }
    internal fun tuneWallpaper(pack: ThemePack, file: String, blur: Int? = null, visibility: Int? = null, opacity: Int? = null) =
        runAction(R.string.wallpaper_failed) { graph.settings.tuneBackground(pack, file, blur, visibility, opacity) }
    fun setWriteFileTags(value: Boolean) = runAction { graph.settings.setWriteFileTags(value) }
    fun setBilibiliEnabled(value: Boolean) = runAction {
        graph.settings.setBilibiliEnabled(value)
        if (!value) {
            biliBrowser.clear()
            graph.downloads.stopPluginTasks()
        }
    }
    fun setLibraryOrder(value: List<LibraryCategory>, hidden: Set<LibraryCategory> = emptySet()) =
        runAction { graph.settings.setLibraryOrder(value, hidden) }
    internal fun setListOrder(scope: String, order: TrackOrder) = runAction { library.setOrder(scope, order) }
    internal fun togglePin(scope: String, item: String) = runAction { library.togglePin(scope, item) }
    internal fun reorderList(scope: String, ids: List<String>) = runAction { library.reorder(scope, ids) }
    internal fun addBatchToPlaylist(id: Long?, name: String?, selection: TrackSelection, ids: Set<String>,
        done: () -> Unit) = runAction {
        val (added, duplicates) = library.addBatchToPlaylist(id, name, selection, ids)
        showText(getApplication<Application>().resources.getString(R.string.batch_playlist_result, added, duplicates))
        done()
    }
    internal fun changeCover(id: String, uri: Uri?) = runAction(R.string.cover_failed) {
        if (uri == null) covers.clearOverride(id) else covers.setOverride(id, uri)
    }
    fun setLauncherIcon(value: LauncherIconMode) = runAction(R.string.launcher_icon_failed) { graph.launcherIcons.choose(value) }
    fun showMessage(message: Int) { messageBus.trySend(message) }
    fun onAudioPermissionResult(granted: Boolean) {
        runAction { library.refreshNow() }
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

internal sealed interface MetadataResult {
    data object Saved : MetadataResult
    data object ChooseDocument : MetadataResult
    data class Consent(val sender: IntentSender) : MetadataResult
    data class Error(val message: Int) : MetadataResult
}
