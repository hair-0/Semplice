package app.semplice.player

import android.app.Application
import app.semplice.player.ai.WorkflowRunner
import app.semplice.player.ai.ChangeJournal
import app.semplice.player.ai.MatchedLyrics
import app.semplice.player.ai.TranslationLine
import app.semplice.player.ai.translateMissing
import app.semplice.player.plugins.published
import app.semplice.player.plugins.PublishedResult
import app.semplice.player.plugins.PublishedTranslation
import app.semplice.player.plugins.LyricSource
import app.semplice.player.playback.TextLanguage
import app.semplice.player.ai.AiChange
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.ai.MusicCandidate
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.semplice.player.script.PluginImport
import androidx.paging.cachedIn
import app.semplice.player.data.DiscoverModule
import app.semplice.player.data.LibraryTransfer
import app.semplice.player.data.FontSlot
import app.semplice.player.data.StylePage
import app.semplice.player.data.VisualStyle
import app.semplice.player.data.AppSettings
import app.semplice.player.data.OnlineFavorite
import app.semplice.player.data.SearchRecord
import androidx.room.withTransaction
import app.semplice.player.data.AccentMode
import app.semplice.player.data.SystemThemeSlot
import app.semplice.player.data.ThemePack
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.downloads.MediaSubmission
import app.semplice.player.downloads.DownloadCovers
import app.semplice.player.library.LibraryCategory
import app.semplice.player.library.Track
import app.semplice.player.library.TrackFilter
import app.semplice.player.library.TrackOrder
import app.semplice.player.library.TrackSelection
import app.semplice.player.library.TrackTags
import app.semplice.player.library.WrongFolder
import app.semplice.player.playback.PlaybackClient
import app.semplice.player.playback.HistoryEntry
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricSaveResult
import app.semplice.player.playback.QueueSong
import app.semplice.player.library.SongFiles
import app.semplice.player.library.RestoreState
import app.semplice.player.playback.asMediaItem
import app.semplice.player.playback.withQueueIdentity
import app.semplice.player.plugins.BiliAction
import app.semplice.player.plugins.SourceBrowser
import app.semplice.player.plugins.BiliQuery
import app.semplice.player.plugins.bilibiliPage
import app.semplice.player.plugins.historyKeyword
import app.semplice.player.plugins.parseBiliQuery
import app.semplice.player.plugins.PluginTrack
import app.semplice.player.plugins.biliTrackId
import app.semplice.player.plugins.downloadKey
import app.semplice.player.plugins.BILI_ID
import app.semplice.player.plugins.YOUTUBE_ID
import app.semplice.player.plugins.onlineMediaId
import app.semplice.player.plugins.sourceTrackId
import app.semplice.player.plugins.sourceKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class MainViewModel(app: Application) : AndroidViewModel(app), ExtensionHost {
    override val applicationContext = app
    override val storage by lazy { ExtensionStorage(app.sempliceGraph.db) }
    internal fun resetAppearance() = runAction { graph.themeImages.resetAppearance() }
    internal fun setLocalModule(module: DiscoverModule, enabled: Boolean) = runAction {
        graph.settings.setLocalModule(module, enabled)
        if (!enabled && module == DiscoverModule.BATCH) workflow.pause()
    }
    private val graph = app.sempliceGraph
    override val library = graph.library
    override val covers = graph.covers
    override val biliArtwork = graph.biliArtwork
    internal val themeImages = graph.themeImages
    override val lyrics = graph.lyrics
    // The player, desktop overlay and widget must observe the same committed edit,
    // including edits made by a plugin, an undo or a restored backup.
    internal val lyricRevision = lyrics.revision.asStateFlow()
    val playback = PlaybackClient(app)
    internal val updates = graph.updates
    internal val diagnostics = graph.diagnostics
    internal val effects = graph.effects
    override val aiTools = graph.aiTools
    override val changeJournal by lazy { ChangeJournal(this) }
    internal val scripts = graph.scripts
    private val transferSession = lazy {
        LibraryTransfer(applicationContext, graph.archive.library, viewModelScope, ::showMessage)
    }
    internal val libraryTransfer by transferSession
    internal val pluginImport = PluginImport(scripts.store, viewModelScope) { scripts.engine.validate(it) }
    override val aiEnabled = scripts.store.installed.map { plugins -> plugins.any { it.readyToRun && it.manifest.id == "ai-library" && "ai" in it.permissions } }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    override val workflow by lazy { WorkflowRunner(this, storage, graph.settings, viewModelScope) }
    override fun setAiEnabled(enabled: Boolean) = runAction { aiTools.profiles.setEnabled(enabled) }
    override fun recordingDetails(id: String) = graph.db.organizing().recordingDetails(id)

    /** Capture before opening a picker or matching images. Never use the currently playing ID on return. */
    override suspend fun coverTarget(id: String): CoverTarget {
        val revision = covers.version(id)
        if (id.startsWith("playlist-cover:") || id.startsWith("artist-cover:"))
            return CoverTarget(id, null, revision, null)
        val track = library.track(id)?.takeIf { it.available } ?: throw AiFailure(AiIssue.CHANGED)
        return CoverTarget(id, track.uri, revision, fileTags.pictureStamp(track))
    }

    override suspend fun savePickedCover(target: CoverTarget, image: ByteArray, write: Boolean,
        authorize: suspend (WriteRequest) -> WriteGrant?, automatic: Boolean,
        validate: suspend () -> Unit): AiApplied = covers.editCover(target.id) {
        suspend fun checkedTrack(): Track {
            validate()
            val track = library.track(target.id)?.takeIf { it.available && it.uri == target.uri }
                ?: throw AiFailure(AiIssue.CHANGED)
            if (target.revision != covers.version(target.id)) throw AiFailure(AiIssue.CHANGED)
            if (automatic && (covers.hasOverride(track.id) || covers.load(track, 128) != null))
                throw AiFailure(AiIssue.CHANGED)
            if (target.artwork != fileTags.pictureStamp(track)) throw AiFailure(AiIssue.CHANGED)
            return track
        }
        if (target.uri == null) {
            if (target.id.startsWith("playlist-cover:") &&
                !graph.db.library().playlistExists(target.id.substringAfter(':').toLong())) throw AiFailure(AiIssue.CHANGED)
            if (target.revision != covers.version(target.id)) throw AiFailure(AiIssue.CHANGED)
            covers.setOverride(target.id, image)
            return@editCover AiApplied.LOCAL
        }
        val track = checkedTrack()
        if (!write) {
            covers.setOverride(target.id, image)
            return@editCover AiApplied.LOCAL
        }
        if (!automatic && target.artwork == null) throw MetadataWriteFailure(R.string.metadata_unwritable)
        writeMetadata(track, TrackTags(track.title, track.artist, track.album), authorize,
            cover = image, textFields = emptySet(), replaceArtwork = target.takeUnless { automatic }?.artwork,
            validate = { checkedTrack() })
        withContext(NonCancellable) {
            try { library.refreshEmbeddedCover(track) } catch (_: Exception) { diagnostics.event("cover", "rescan") }
        }
        AiApplied.FILE
    }

    override suspend fun applyAiChange(original: Track, candidate: MusicCandidate, writeBack: Boolean,
        authorize: suspend (WriteRequest) -> WriteGrant?,
        coverBytes: (suspend (String) -> ByteArray)?, textFields: Set<String>?,
        validate: suspend () -> Unit, replacement: CoverTarget?): AiApplied =
        applyReviewedAiChange(original, candidate, writeBack, authorize, coverBytes, textFields, validate, replacement)

    internal suspend fun applyReviewedAiChange(original: Track, candidate: MusicCandidate, writeBack: Boolean,
        authorize: suspend (WriteRequest) -> WriteGrant?,
        coverBytes: (suspend (String) -> ByteArray)? = null, textFields: Set<String>?,
        validate: suspend () -> Unit, replacement: CoverTarget?,
        expectedFile: app.semplice.player.library.EmbeddedMetadata? = null, image: ByteArray? = null): AiApplied {
        require(image == null || writeBack && candidate.change is AiChange.Metadata && replacement != null)
        if (!aiEnabled.value) throw AiFailure(AiIssue.DISABLED)
        val current = library.availableByIds(listOf(original.id))[original.id] ?: throw AiFailure(AiIssue.CHANGED)
        if (original.title != current.title || original.artist != current.artist ||
            original.album != current.album || original.durationMs != current.durationMs ||
            original.uri != current.uri) throw AiFailure(AiIssue.CHANGED)
        val kind = when (candidate.change) {
            is AiChange.Metadata -> if (image != null) "METADATA_COVER" else "METADATA"
            is AiChange.Lyrics -> "LYRICS"
            is AiChange.Cover -> "COVER"
        }
        return changeJournal.record(current.id, current.title, kind, candidate.source) {
            if (!aiEnabled.value) throw AiFailure(AiIssue.DISABLED)
            if (library.track(current.id) != current) throw AiFailure(AiIssue.CHANGED)
            validate()
            when (val change = candidate.change) {
            is AiChange.Lyrics -> {
                if (!lyrics.saveText(current.id, change.text)) showMessage(R.string.lyrics_app_only)
                AiApplied.LOCAL
            }
            is AiChange.Cover -> {
                if (replacement != null && (replacement.id != current.id || replacement.uri != current.uri))
                    throw AiFailure(AiIssue.CHANGED)
                val target = replacement ?: coverTarget(current.id)
                val image = coverBytes?.invoke(change.release) ?: aiTools.cover(change.release)
                savePickedCover(target, image, writeBack, authorize, automatic = replacement == null) {
                    if (!aiEnabled.value) throw AiFailure(AiIssue.DISABLED)
                    validate()
                }
            }
            is AiChange.Metadata -> {
                val dao = graph.db.organizing()
                val previous = dao.recordingDetailsNow(current.id)
                val details = app.semplice.player.data.RecordingDetails(current.id, change.releaseYear ?: previous?.releaseYear,
                    change.trackNumber ?: previous?.trackNumber, candidate.source)
                if (writeBack) {
                    suspend fun commit() {
                        if (image != null && replacement?.artwork == null)
                            throw MetadataWriteFailure(R.string.metadata_unwritable)
                        writeMetadata(current, change.tags, authorize, year = change.releaseYear, trackNumber = change.trackNumber,
                            textFields = textFields, cover = image, replaceArtwork = replacement?.artwork,
                            expectedFile = expectedFile, validate = {
                                if (!aiEnabled.value) throw AiFailure(AiIssue.DISABLED)
                                validate()
                                if (dao.recordingDetailsNow(current.id) != previous ||
                                    image != null && replacement != coverTarget(current.id)) throw AiFailure(AiIssue.CHANGED)
                            })
                    }
                    // FileTags verifies the candidate, then commits the tags and image as one file.
                    if (image == null) commit() else covers.editCover(current.id) { commit() }
                } else {
                    if (!aiEnabled.value) throw AiFailure(AiIssue.DISABLED)
                    validate()
                    if (!library.saveReviewedMetadata(current, previous, change.tags, details)) throw AiFailure(AiIssue.CHANGED)
                }
                if (writeBack) AiApplied.FILE else AiApplied.LOCAL
            }
            }
        }
    }
    internal val fileTags = graph.fileTags
    override val settings = graph.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())
    val favorites = library.favorites.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val playlists = library.playlists.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val history = graph.history.recent.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    override val pluginDownloads = graph.downloads.pluginTasks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    override val youtube = graph.youtube
    override val youtubeBrowser = SourceBrowser(graph.youtube, viewModelScope, graph.youtubePacer, ::biliAction)
    override fun rememberYoutubeQuery(query: String) = storeSearch("youtube", app.semplice.player.plugins.searchKey(query), query.trim())
    internal fun setYoutubeEnabled(value: Boolean) = runAction {
        graph.settings.setYoutubeEnabled(value)
        if (!value) {
            youtubeBrowser.clear()
            graph.downloads.stopPluginTasks("plugin:youtube")
        }
    }
    override val biliBrowser = SourceBrowser(graph.bilibili, viewModelScope, graph.biliPacer, ::biliAction)
    override val pendingBiliInput = MutableStateFlow<String?>(null)
    internal val sharedBiliLink = MutableStateFlow<String?>(null)
    override val searchHistoryCount = graph.db.organizing().searchHistoryCount()
    internal val downloadHistoryCount = graph.db.downloads().historyCount()
    internal val coverPublications = graph.db.organizing().coverPublications()
    internal val downloadCovers = DownloadCovers(app)
    internal fun repairDownloadCovers(rows: List<app.semplice.player.downloads.CoverCandidate>) = runAction {
        downloadCovers.enqueue(rows)
    }
    override fun searchHistory(source: String) = graph.db.organizing().searchHistory(source)
    override suspend fun clearSearchHistory() {
        graph.biliPacer.forget()
        graph.youtubePacer.forget()
        graph.db.organizing().clearSearchHistory()
    }
    internal fun clearDownloadHistory() = runAction { graph.downloads.clearHistory() }
    override fun searchBilibili(input: String) {
        biliBrowser.search(input)
        val parsed = runCatching { parseBiliQuery(input) }.getOrNull() ?: return
        val (key, label) = when (parsed) {
            is BiliQuery.Keyword -> "query:" + historyKeyword(parsed.text) to parsed.text
            is BiliQuery.Video -> "video:${parsed.id}:${parsed.part}" to bilibiliPage(parsed.id, parsed.part).toString()
        }
        storeSearch(BILI_ID, key, label)
    }
    private fun storeSearch(provider: String, key: String, label: String) = runAction {
        val dao = graph.db.organizing()
        graph.db.withTransaction {
            dao.saveSearch(SearchRecord(provider, key, label, System.currentTimeMillis()))
            dao.pruneSearches(provider)
        }
    }
    override fun deleteSearchHistory(provider: String, keys: Set<String>) = runAction {
        if (provider == BILI_ID) graph.biliPacer.forget(keys.filter { it.startsWith("query:") }.mapTo(hashSetOf()) { it.removePrefix("query:") })
        if (provider == YOUTUBE_ID) graph.youtubePacer.forget(keys)
        graph.db.organizing().deleteSearches(provider, keys.toList())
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
        graph.recoverPendingWrites()
        runAction { library.refreshNow() }
        runAction { graph.downloads.retireLegacyDownloads(); graph.downloads.reconcilePluginDownloads() }
        runAction(R.string.launcher_icon_failed) { graph.launcherIcons.reconcile() }
    }

    internal fun tracks(selection: TrackSelection) = rootTrackLists[selection] ?: library.tracks(selection)
    override fun groups(filter: TrackFilter) = rootGroups.getValue(filter)

    private suspend fun playableItem(track: Track): androidx.media3.common.MediaItem {
        val remote = app.semplice.player.plugins.onlineMediaId(track.id) ?: return track.asMediaItem()
        val local = graph.downloads.published("plugin:" + remote.providerId, remote.downloadKey())?.let { library.track(it) }
        return (local ?: track).asMediaItem()
    }

    override fun play(track: Track, selection: TrackSelection?) {
        playFrom(track) { selection?.let { library.queueTracks(it) }.orEmpty() }
    }

    internal fun playFromIds(track: Track, ids: List<String>) = playFrom(track) {
        withContext(Dispatchers.Default) {
            val tracks = library.availableByIds(ids)
            ids.mapNotNull { tracks[it] }
        }
    }

    private fun playFrom(track: Track, load: suspend () -> List<Track>) {
        startPlayback?.cancel()
        startPlayback = runAction(R.string.failed_playback) {
            val first = playableItem(track)
            val entry = playback.beginSelection(first)
            if (entry == null) {
                showMessage(R.string.player_connecting)
                return@runAction
            }
            val rows = load()
            if (rows.size < 2) return@runAction
            val split = withContext(Dispatchers.Default) {
                val start = rows.indexOfFirst { it.id == track.id }
                if (start < 0) return@withContext null
                suspend fun items(slice: List<Track>) = slice.map {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    playableItem(it).withQueueIdentity()
                }
                items(rows.subList(0, start)) to items(rows.subList(start + 1, rows.size))
            } ?: return@runAction
            playback.completeSelection(entry, split.first, split.second)
        }
    }

    internal fun playCollection(selection: TrackSelection, shuffled: Boolean) {
        startPlayback?.cancel()
        startPlayback = runAction(R.string.failed_playback) {
            val rows = library.queueTracks(selection)
            if (rows.isEmpty()) showMessage(R.string.empty_playlist)
            else {
                val items = withContext(Dispatchers.Default) { rows.map { playableItem(it) } }
                if (!playback.play(items, if (shuffled) items.indices.random() else 0, shuffled))
                    showMessage(R.string.player_connecting)
            }
        }
    }

    fun addToQueue(track: Track, next: Boolean) = runAction(R.string.failed_playback) {
        if (!playback.add(playableItem(track), next)) messageBus.trySend(R.string.player_connecting)
        else messageBus.trySend(if (next) R.string.play_next_added else R.string.queue_added)
    }

    override fun biliAction(track: PluginTrack, action: BiliAction) {
        runAction(if (action == BiliAction.DOWNLOAD) R.string.bili_download_failed else R.string.failed_playback) {
            if (!graph.settings.settings.first().sourceEnabled(track.id.providerId)) showMessage(R.string.bili_disabled)
            else reportSubmission(submitMedia(track, action))
        }
    }

    private fun reportSubmission(result: MediaSubmission) {
        showMessage(when (result) {
            MediaSubmission.SAVED -> R.string.bili_downloaded
            MediaSubmission.ACTIVE -> R.string.download_active
            MediaSubmission.QUEUED -> R.string.bili_download_queued
            MediaSubmission.REQUESTED -> return
        })
    }

    internal suspend fun submitMedia(track: PluginTrack, action: BiliAction): MediaSubmission {
        check(graph.settings.settings.first().sourceEnabled(track.id.providerId))
        if (action == BiliAction.DOWNLOAD) return graph.downloads.enqueue(track)
        return kotlinx.coroutines.coroutineScope {
            startPlayback?.cancel()
            startPlayback = coroutineContext[kotlinx.coroutines.Job]
            check(playback.play(listOf(track.asMediaItem()), 0))
            MediaSubmission.REQUESTED
        }
    }
    fun cancelDownload(task: DownloadTask) = runAction(R.string.bili_download_failed) { graph.downloads.cancel(task) }
    fun retryDownload(task: DownloadTask) = runAction(R.string.bili_download_failed) {
        if (graph.settings.settings.first().sourceEnabled(task.sourceId.removePrefix("plugin:"))) graph.downloads.retry(task)
        else showMessage(R.string.bili_disabled)
    }
    internal suspend fun commonsCopies(task: DownloadTask): List<app.semplice.player.downloads.CommonsRecording> {
        val id = onlineMediaId(task.sourceId + ":" + task.trackId) ?: return emptyList()
        if (id.providerId != "youtube" || !graph.settings.settings.first().youtubeEnabled) return emptyList()
        return graph.commonsAudio.find(id.sourceId)
    }
    internal fun downloadCommons(task: DownloadTask, copy: app.semplice.player.downloads.CommonsRecording) = runAction {
        if (graph.settings.settings.first().youtubeEnabled) graph.downloads.retry(task, copy)
    }
    fun playDownload(task: DownloadTask) = runAction(R.string.failed_playback) {
        val key = task.trackKey ?: return@runAction
        val track = library.availableByIds(listOf(key))[key]
        if (track == null) showMessage(R.string.metadata_no_track) else play(track)
    }
    internal fun downloadPlaying(song: QueueSong) = runAction(R.string.bili_download_failed) {
        val id = onlineMediaId(song.id) ?: return@runAction
        if (!graph.settings.settings.first().sourceEnabled(id.providerId)) {
            showMessage(R.string.bili_disabled)
            return@runAction
        }
        val task = requireNotNull(graph.pluginSearch.providerFor(id.providerId)).tracks(id.sourceId).firstOrNull { it.id == id } ?: error("Audio not found")
        reportSubmission(graph.downloads.enqueue(task))
    }
    fun playHistory(entry: HistoryEntry) {
        startPlayback?.cancel()
        startPlayback = runAction(R.string.failed_playback) {
            val online = onlineMediaId(entry.mediaId)
                ?: entry.videoId?.let { video -> entry.cid?.let { biliTrackId(video, it) } }
            val localId = if (online == null) entry.mediaId else
                withContext(Dispatchers.IO) { graph.downloads.published(online.sourceKey, online.downloadKey()) }
            val localItem = localId?.let { library.availableByIds(listOf(it))[it] }
            val item = when {
                localItem != null -> localItem.asMediaItem()
                online == null -> { showMessage(R.string.history_unavailable); return@runAction }
                !graph.settings.settings.first().sourceEnabled(online.providerId) -> { showMessage(R.string.bili_disabled); return@runAction }
                else -> requireNotNull(graph.pluginSearch.providerFor(online.providerId)).tracks(online.sourceId).firstOrNull { it.id == online }?.asMediaItem()
                    ?: run { showMessage(R.string.history_unavailable); return@runAction }
            }
            if (!playback.play(listOf(item), 0)) showMessage(R.string.player_connecting)
        }
    }
    internal fun checkStartupUpdate() = viewModelScope.launch {
        if (!graph.settings.settings.first().startupUpdates) return@launch
        updates.checkOnStart()
    }

    fun removeHistory(id: String) = graph.history.remove(id)
    fun clearHistory() = graph.history.clear()
    internal fun importLyrics(id: String, uri: Uri) = runAction(R.string.player_lyrics_failed) {
        if (!lyrics.import(id, uri)) showMessage(R.string.lyrics_app_only)
    }
    internal fun clearLyrics(id: String) = runAction(R.string.player_lyrics_failed) {
        lyrics.clear(id)
    }
    internal suspend fun saveLyricDraft(song: QueueSong, draft: List<LyricLine>, baseline: app.semplice.player.playback.LyricBaseline,
        writeBack: Boolean = false, notify: Boolean = true): LyricSaveResult {
        if (playback.now.value.song?.entryId != song.entryId) throw AiFailure(AiIssue.CHANGED)
        if (draft.map { it.timeMs } != baseline.lines.map { it.timeMs }) {
            languages.equivalents(song.id, song.title, baseline.lines, TextLanguage.CHINESE)
            if (playback.now.value.song?.entryId != song.entryId) throw AiFailure(AiIssue.CHANGED)
        }
        val saved = changeJournal.record(song.id, song.title, "LYRICS", "Editor") {
            lyrics.saveDraftResult(song.id, draft, baseline, localOnly = !writeBack || song.id.startsWith("plugin:"))
        }
        if (notify) showMessage(saved.messageId)
        return saved
    }

    override suspend fun findTrackLyrics(track: Track): List<LyricLine>? = findTrackLyricMatch(track)?.lines

    override suspend fun directLyricMatch(track: Track): MatchedLyrics? {
        val prefs = graph.settings.settings.first()
        if (!prefs.lyricsEnabled) return null
        val sources = app.semplice.player.plugins.LyricSource.entries.filter { it.name !in prefs.hiddenLyricSources }
        if (sources.isEmpty()) return null
        val match = lyricLookup.bestMatch(app.semplice.player.ai.lookupTitle(track), app.semplice.player.ai.lookupArtist(track),
            track.durationMs, sources) ?: return null
        val lines = match.versions.rows ?: app.semplice.player.playback.parseLyrics(match.versions.timed.ifBlank { match.versions.plain })
        return lines.takeIf { it.isNotEmpty() }?.let { MatchedLyrics(it, match.verified) }
    }

    override suspend fun findTrackLyricMatch(track: Track): MatchedLyrics? = aiTools.enabledCall {
        val prefs = graph.settings.settings.first()
        val sources = app.semplice.player.plugins.LyricSource.entries.filter { it.name !in prefs.hiddenLyricSources }
        if (!prefs.lyricsEnabled || sources.isEmpty()) return@enabledCall null
        var found = lyricLookup.bestMatch(app.semplice.player.ai.lookupTitle(track), app.semplice.player.ai.lookupArtist(track),
            track.durationMs, sources)
        var verifiedIdentity = true
        if (found == null) {
            val choices = aiTools.choices(track, app.semplice.player.ai.AiTask.METADATA, aiTools.profiles.active())
            val reliable = app.semplice.player.ai.reliableMatch(track, choices)
            val hint = (reliable ?: choices.firstOrNull())?.tags
            if (hint != null && (hint.title != track.title || hint.artist != track.artist)) {
                found = lyricLookup.bestMatch(hint.title, hint.artist, track.durationMs, sources)
                verifiedIdentity = reliable != null
            }
        }
        val result = found ?: return@enabledCall null
        val lines = result.versions.rows ?: app.semplice.player.playback.parseLyrics(result.versions.timed.ifBlank { result.versions.plain })
        lines.takeIf { it.isNotEmpty() }?.let { MatchedLyrics(it, verifiedIdentity && result.verified) }
    }

    override suspend fun saveTrackDraft(id: String, lines: List<LyricLine>, baseline: app.semplice.player.playback.LyricBaseline?,
        localOnly: Boolean): Boolean = saveReviewedLyrics(id, lines, baseline, localOnly, notify = true)

    internal suspend fun saveReviewedLyrics(id: String, lines: List<LyricLine>, baseline: app.semplice.player.playback.LyricBaseline?,
        localOnly: Boolean, notify: Boolean): Boolean =
        saveReviewedLyricsResult(id, lines, baseline, localOnly, notify).mirrored

    internal suspend fun saveReviewedLyricsResult(id: String, lines: List<LyricLine>, baseline: app.semplice.player.playback.LyricBaseline?,
        localOnly: Boolean, notify: Boolean): LyricSaveResult {
        val track = library.track(id)
        check(track?.available == true)
        val result = changeJournal.record(id, track.title, "LYRICS", "Lyrics") {
            lyrics.saveDraftResult(id, lines, baseline, localOnly)
        }
        if (notify) showMessage(result.messageId)
        return result
    }

    override suspend fun transcribeTrack(track: Track, destination: String) = aiTools.transcribe(getApplication<Application>(), track, destination)

    internal suspend fun transcribePlaying(song: QueueSong, destination: String): List<LyricLine> {
        if (playback.now.value.song?.entryId != song.entryId) throw AiFailure(AiIssue.CHANGED)
        val track = library.availableByIds(listOf(song.id))[song.id] ?: throw AiFailure(AiIssue.AUDIO)
        return aiTools.transcribe(getApplication<Application>(), track, destination)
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
        diagnostics.event("import", if (skipped == 0) "complete" else "skipped_files")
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
        checkNotNull(library.saveMetadata(id, tags))
        showMessage(if (tags == null) R.string.metadata_reset_done else R.string.metadata_local_done)
    }

    internal fun favoriteQueue(items: List<QueueSong>) = runAction {
        val online = items.mapNotNull { song ->
            val id = onlineMediaId(song.id) ?: return@mapNotNull null
            OnlineFavorite(id.providerId, id.sourceId, id.trackId, song.title, song.artist, song.album, song.artwork)
        }
        library.favoriteBatch(items.map { it.id }.filterNot { it.startsWith("plugin:") }, online)
        showMessage(R.string.queue_favorited)
    }
    internal fun removeOnlineFavorite(item: OnlineFavorite) = runAction { library.removeOnlineFavorite(item) }
    internal fun playOnlineFavorite(favorite: OnlineFavorite) {
        startPlayback?.cancel()
        startPlayback = runAction(R.string.failed_playback) {
            val id = sourceTrackId(favorite.provider, favorite.video, favorite.part) ?: return@runAction
            if (!graph.settings.settings.first().sourceEnabled(id.providerId)) {
                showMessage(R.string.bili_disabled)
                return@runAction
            }
            val item = requireNotNull(graph.pluginSearch.providerFor(id.providerId)).tracks(favorite.video).firstOrNull { it.id.trackId == favorite.part } ?: error("No audio")
            if (!playback.play(listOf(item.asMediaItem()), 0)) showMessage(R.string.player_connecting)
        }
    }

    fun toggleFavorite(id: String) = runAction { library.toggleFavorite(id) }
    internal fun savePlayingToPlaylist(song: QueueSong, id: Long?, name: String?) = runAction { library.savePlayingToPlaylist(song, id, name) }
    fun createPlaylist(name: String, addId: String? = null, onCreated: ((Long) -> Unit)? = null) = runAction {
        val created = graph.db.withTransaction {
            library.createPlaylist(name).also { if (addId != null) library.addToPlaylist(it, addId) }
        }
        onCreated?.invoke(created)
        messageBus.trySend(if (addId == null) R.string.playlist_created else R.string.playlist_added)
    }
    fun renamePlaylist(id: Long, name: String) = runAction { library.renamePlaylist(id, name) }
    fun deletePlaylist(id: Long) = managePlaylists(setOf(id), removeStarsOnly = false)
    fun setPlaylistStar(id: Long, starred: Boolean) = runAction { library.setPlaylistStar(id, starred) }
    fun managePlaylists(ids: Set<Long>, removeStarsOnly: Boolean) = runAction {
        library.managePlaylists(ids, removeStarsOnly)
        if (!removeStarsOnly) ids.forEach { id ->
            val key = "playlist-cover:$id"
            covers.editCover(key) { if (covers.hasOverride(key)) covers.clearOverride(key) }
        }
    }
    fun addToPlaylist(id: Long, track: Track) = runAction {
        library.addToPlaylist(id, track.id)
        messageBus.trySend(R.string.playlist_added)
    }
    fun removeFromPlaylist(id: Long, track: Track) = runAction { library.removeFromPlaylist(id, track.id) }

    internal fun setFontPercent(value: Int) = runAction { graph.settings.setFontPercent(value) }
    internal fun saveThemePreset(value: String) = runAction { themeImages.savePreset(value) }
    internal fun renameThemePreset(id: String, value: String) = runAction { themeImages.renamePreset(id, value) }
    internal fun updateThemePreset(id: String) = runAction { themeImages.updatePreset(id) }
    internal fun deleteThemePreset(id: String) = runAction { themeImages.deletePreset(id) }
    internal fun applyThemePreset(id: String) = runAction { themeImages.applyPreset(id) }
    fun setFollowSystem(value: Boolean, systemDark: Boolean) = runAction { graph.settings.setFollowSystem(value, systemDark) }
    fun chooseTheme(value: ThemePack, systemDark: Boolean) = runAction { graph.settings.chooseTheme(value, systemDark) }
    fun bindTheme(slot: SystemThemeSlot, value: ThemePack) = runAction { graph.settings.bindTheme(slot, value) }
    fun setAccent(value: AccentMode) = runAction { graph.settings.setAccent(value) }
    override val languages = graph.languages
    override suspend fun publishedLyrics(id: String, title: String, source: List<LyricLine>,
        track: Track?): PublishedResult {
        val prefs = graph.settings.settings.first()
        if (!prefs.lyricsEnabled) return PublishedResult(disabled = true)
        val allowed = LyricSource.entries.filter { it.name !in prefs.hiddenLyricSources }
        val local = track ?: library.track(id)
        val current = playback.now.value.takeIf { it.song?.id == id }
        val result = lyricLookup.published(local?.let { app.semplice.player.ai.lookupTitle(it) } ?: title,
            local?.let { app.semplice.player.ai.lookupArtist(it) } ?: current?.song?.artist.orEmpty(),
            local?.durationMs ?: current?.durationMs ?: 0L, source, allowed)
        val latest = graph.settings.settings.first()
        if (!latest.lyricsEnabled) return PublishedResult(disabled = true)
        return result.copy(candidates = result.candidates.filter { it.source.name !in latest.hiddenLyricSources })
    }

    override suspend fun applyPublishedTranslation(id: String, title: String, source: List<LyricLine>,
        existing: List<String>, candidate: PublishedTranslation, replace: Set<Int>): List<String> {
        val prefs = graph.settings.settings.first()
        if (!prefs.lyricsEnabled || candidate.references.values.any { it.name in prefs.hiddenLyricSources }) throw AiFailure(AiIssue.DISABLED)
        if (lyrics.load(id, library.grantedTreeDocument(id)).lines != source ||
            languages.equivalents(id, title, source, TextLanguage.CHINESE) != existing) throw AiFailure(AiIssue.CHANGED)
        val name = languages.title(id, title, app.semplice.player.playback.SongTextMode(TextLanguage.CHINESE))
        val merged = existing.mapIndexed { index, value ->
            if (index in replace || value.isBlank() && replace.isEmpty()) candidate.lines[index].ifBlank { value } else value
        }
        if (merged != existing) changeJournal.record(id, title, "LANGUAGE", candidate.references.keys.joinToString("+")) {
            languages.save(id, title, source, TextLanguage.CHINESE, listOf(name) + merged,
                origin = candidate.references.keys.joinToString("+"), replace = replace, expected = existing)
        }
        return merged
    }

    override suspend fun translateSong(id: String, title: String, target: TextLanguage, destination: String,
        includeTitle: Boolean, original: List<LyricLine>, existing: List<String>, includeLyrics: Boolean) {
        val document = library.grantedTreeDocument(id)
        val sheet = lyrics.load(id, document)
        val values = if (includeLyrics) languages.equivalents(id, title, sheet.lines, target) else emptyList()
        if (includeLyrics && (sheet.lines != original || values != existing)) throw AiFailure(AiIssue.CHANGED)
        val inputs = buildList {
            if (includeTitle && !languages.available(id, title, target) && title.isNotBlank()) add(TranslationLine(-1, title))
            if (includeLyrics) sheet.lines.forEachIndexed { i, line ->
                if (line.text.isNotBlank() && values[i].isBlank()) add(TranslationLine(i, line.text))
            }
        }
        if (inputs.isEmpty()) return
        val translated = aiTools.translateMissing(inputs, target.modelName, destination)
        if (library.track(id)?.title?.let { it != title } == true) throw AiFailure(AiIssue.CHANGED)
        if (!includeLyrics) {
            translated[-1]?.let { name ->
                changeJournal.record(id, title, "LANGUAGE", target.code) { languages.saveTitle(id, title, target, name) }
            }
            return
        }
        if (lyrics.load(id, document).lines != sheet.lines) throw AiFailure(AiIssue.CHANGED)
        val name = translated[-1] ?: languages.title(id, title, app.semplice.player.playback.SongTextMode(target))
        changeJournal.record(id, title, "LANGUAGE", target.code) {
            languages.save(id, title, sheet.lines, target, listOf(name) + values.mapIndexed { i, value -> translated[i] ?: value },
                expected = values, confirmedTitle = -1 in translated)
        }
    }

    override suspend fun exportSongLanguage(id: String, title: String, mode: app.semplice.player.playback.SongTextMode, out: Uri?): Boolean {
        val source = lyrics.load(id, library.grantedTreeDocument(id))
        val visible = languages.sheet(id, title, source, mode)
        val sourceTag = app.semplice.player.playback.sourceLyricsTag(source.lines)
        val target = TextLanguage.from(mode.options.main)
        val singleTranslation = mode.options.sub == null && !app.semplice.player.playback.isSource(target, sourceTag)
        val rows = if (singleTranslation) {
            // A standalone translated LRC must not silently contain original fallback lines.
            val local = languages.equivalents(id, title, source.lines, target)
            visible.lines.filterIndexed { index, _ -> local[index].isNotBlank() }
        } else visible.lines
        require(rows.isNotEmpty())
        val suffix = mode.options.suffix(sourceTag)
        return lyrics.exportVersion(id, rows, suffix, languages.title(id, title, mode), out)
    }

    override val lyricLookup = graph.lyricLookup
    override suspend fun applyDirectLyrics(id: String, text: String) {
        check(graph.settings.settings.first().lyricsEnabled)
        check(library.track(id)?.available == true || playback.now.value.song?.id == id)
        if (!lyrics.saveText(id, text)) showMessage(R.string.lyrics_app_only)
    }
    override fun editVisual(change: (VisualStyle) -> VisualStyle) = runAction { themeImages.editVisual(change) }
    internal fun importSprite(uris: List<Uri>) = runAction(R.string.pixel_failed) { themeImages.importSprite(uris) }
    internal fun importFont(slot: FontSlot, uri: Uri) = runAction(R.string.font_failed) { themeImages.importFont(slot, uri) }
    override fun setLyricSource(source: String, enabled: Boolean) = runAction { graph.settings.setLyricSource(source, enabled) }
    internal fun setLyricsEnabled(value: Boolean) = runAction { graph.settings.setLyricsEnabled(value) }
    internal fun setQueueNumbers(value: Boolean) = runAction { graph.settings.setQueueNumbers(value) }
    internal fun setLongPress(value: Boolean) = runAction { graph.settings.setLongPress(value) }
    internal fun setModules(order: List<DiscoverModule>, hidden: Set<DiscoverModule>) = runAction {
        graph.settings.setModules(order, hidden)
    }
    fun setAlphabet(value: Boolean) = runAction { graph.settings.setAlphabet(value) }
    fun setShareMode(value: app.semplice.player.data.ShareMode) = runAction { graph.settings.setShareMode(value) }
    internal suspend fun clearAudioCache() = graph.publicAudio.clearCache()
    internal fun exportConfig(uri: Uri, plugins: Boolean = false) = runAction {
        try {
            graph.archive.export(uri, plugins)
            showMessage(R.string.backup_ok)
        } catch (e: app.semplice.player.data.ExportCheckException) {
            showMessage(e.messageId)
        }
    }
    internal fun restoreConfig(uri: Uri, plugins: Boolean = false) = runAction { graph.archive.restore(uri, plugins); graph.launcherIcons.reconcile(); showMessage(R.string.restore_ok) }
    internal val songFiles = SongFiles(getApplication<Application>(), library)
    internal fun hideTrack(track: Track) = runAction { library.hideTrack(track) }
    private val restoringFiles = MutableStateFlow(RestoreState())
    internal val fileRestoration = restoringFiles.asStateFlow()
    internal fun restoreRemoved(ids: Set<String>) {
        if (ids.isEmpty() || restoringFiles.value.busy) return
        restoringFiles.value = restoringFiles.value.copy(busy = true)
        runAction {
            try {
                val failures = library.restoreHidden(ids)
                restoringFiles.value = restoringFiles.value.copy(failures = (restoringFiles.value.failures - ids) + failures)
                showText(getApplication<Application>().getString(R.string.files_restore_summary, ids.size - failures.size, failures.size))
            } finally {
                restoringFiles.value = restoringFiles.value.copy(busy = false)
            }
        }
    }
    internal fun renewFileAccess(id: String, uri: Uri) = runAction(R.string.failed_audio_import) {
        try {
            library.importDocument(uri, id)
            restoringFiles.value = restoringFiles.value.copy(failures = restoringFiles.value.failures - id)
            showMessage(R.string.files_reopened)
        } catch (_: app.semplice.player.library.WrongAudio) {
            showMessage(R.string.files_wrong_audio)
        } catch (_: app.semplice.player.library.ExcludedAudio) {
            showMessage(R.string.files_excluded)
        }
    }
    internal fun finishFileDeletion(track: Track, retry: Boolean) = runAction(R.string.delete_denied) {
        if (retry) check(songFiles.delete(track) == null) else library.deletedFile(track)
    }
    internal val listening get() = graph.db.listening()
    internal val sleep get() = graph.sleep
    internal fun setDownloadMetadata(cover: Boolean, enabled: Boolean) = runAction { graph.settings.setDownloadMetadata(cover, enabled) }
    fun setRecordHistory(value: Boolean) = runAction { graph.settings.setRecordHistory(value) }
    fun setStartupUpdates(value: Boolean) = runAction {
        graph.settings.setStartupUpdates(value)
        if (value) updates.checkOnStart(force = true) else updates.disableStartup()
    }
    fun setHistoryShortcut(value: Boolean) = runAction { graph.settings.setHistoryShortcut(value) }
    fun setDownloadsShortcut(value: Boolean) = runAction { graph.settings.setDownloadsShortcut(value) }
    fun replaceWallpaper(pack: ThemePack, uri: Uri, page: StylePage = StylePage.GLOBAL) = runAction(R.string.wallpaper_failed) { themeImages.replace(pack, uri, page) }
    fun removeWallpaper(pack: ThemePack, page: StylePage = StylePage.GLOBAL) = runAction(R.string.wallpaper_failed) { themeImages.remove(pack, page) }
    internal fun gradientWallpaper(pack: ThemePack, page: StylePage, key: String) =
        runAction(R.string.wallpaper_failed) { themeImages.gradient(pack, page, key) }
    internal fun tuneWallpaper(pack: ThemePack, file: String, blur: Int? = null, visibility: Int? = null,
        opacity: Int? = null, page: StylePage = StylePage.GLOBAL, speed: Int? = null) =
        runAction(R.string.wallpaper_failed) { graph.settings.tuneBackground(pack, file, blur, visibility, opacity, page, speed) }
    fun setWriteFileTags(value: Boolean) = runAction { graph.settings.setWriteFileTags(value) }
    fun setBilibiliEnabled(value: Boolean) = runAction {
        graph.settings.setBilibiliEnabled(value)
        if (!value) {
            biliBrowser.clear()
            graph.downloads.stopPluginTasks()
        }
    }
    fun setLibraryOrder(value: List<LibraryCategory>, hidden: Set<LibraryCategory> = emptySet(), default: LibraryCategory? = null) =
        runAction { graph.settings.setLibraryOrder(value, hidden, default) }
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
        covers.editCover(id) { if (uri == null) covers.clearOverride(id) else covers.setOverride(id, uri) }
    }
    override fun showMessage(message: Int) { messageBus.trySend(message) }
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
            } catch (failure: Exception) {
                diagnostics.event(getApplication<Application>().resources.getResourceEntryName(error), failure.javaClass.simpleName)
                messageBus.trySend(error)
            }
        }

    override fun onCleared() {
        if (transferSession.isInitialized()) transferSession.value.close()
        playback.close()
    }
}
