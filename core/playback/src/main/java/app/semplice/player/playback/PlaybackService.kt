package app.semplice.player.playback

import app.semplice.player.plugins.mediaAgent
import app.semplice.player.plugins.downloadKey
import app.semplice.player.plugins.mimeType
import app.semplice.player.plugins.onlineMediaId
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Process
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import kotlinx.coroutines.Job
import app.semplice.player.PlayerActivity
import app.semplice.player.library.Track
import app.semplice.player.sempliceGraph
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun restoredPlayerVolume(saved: Any?): Float =
    (saved as? Float)?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f

@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaLibrarySession
    private val favorites by lazy { SessionFavorites(this, scope) }
    private lateinit var tuning: PlaybackEngine
    private var volumeSave: Job? = null
    private fun saveVolume() {
        getSharedPreferences("playback", MODE_PRIVATE).edit { putFloat("volume", player.volume) }
    }
    private var initialized = false
    private var queueIds: List<String> = emptyList()
    private var mixedQueue: List<QueueSong> = emptyList()
    private var preserveLocalResume = false
    // While a source is missing, progress on the visible local subset must not erase the
    // complete saved mixed queue. A deliberate queue edit supersedes that saved session.
    private var filteredQueue: List<String>? = null
    private var filteringQueue = false
    private var enabledPlugins = emptySet<String>()
    private var lastAudibleItem: String? = null
    private val meter by lazy { ListeningMeter(sempliceGraph::recordListening) }
    private var lastHistoryTime = 0L
    private var desktopLyrics: DesktopLyricsController? = null

    override fun onCreate() {
        super.onCreate()
        val graph = sempliceGraph
        val source = DefaultDataSource.Factory(this) {
            PluginAudioSource(
                httpFor = { audio -> OkHttpDataSource.Factory(graph.pluginHttp(audio, "player"))
                    .setUserAgent(audio.mediaAgent())
                    .setContentTypePredicate { mime ->
                        val type = mime?.substringBefore(';')?.trim()?.lowercase()
                        type.isNullOrEmpty() || type.startsWith("audio/") || type in setOf("video/mp4", "application/octet-stream")
                    }.createDataSource() },
                enabled = { id -> id.providerId in playableSources() },
                allowed = { graph.scripts.allowedMedia(it, "player") },
                resolve = { id -> (graph.pluginSearch.providerFor(id.providerId)
                    ?: throw app.semplice.player.plugins.PluginFailure(app.semplice.player.plugins.PluginIssue.DISABLED))
                    .resolveAudio(id) },
            )
        }
        val mixer = MixProcessor()
        player = ExoPlayer.Builder(this, SpectrumRenderers(this, mixer)).setMediaSourceFactory(DefaultMediaSourceFactory(source).setLoadErrorHandlingPolicy(PluginLoadPolicy())).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            volume = restoredPlayerVolume(getSharedPreferences("playback", MODE_PRIVATE).all["volume"])
            setWakeMode(C.WAKE_MODE_LOCAL)
        }
        app.semplice.player.widget.WidgetPlayback.attach(this, player, scope)
        tuning = PlaybackEngine(this, player, mixer, scope)
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioSessionIdChanged(eventTime: AnalyticsListener.EventTime, audioSessionId: Int) {
                graph.effects.attach(audioSessionId)
            }
        })
        graph.effects.attach(player.audioSessionId)
        observeSessionArtwork(scope, graph, player)
        desktopLyrics = DesktopLyricsController(this, player, scope)
        scope.launch {
            graph.settings.settings.map { it.recordHistory &&
                app.semplice.player.data.DiscoverModule.STATS !in it.disabledModules }.distinctUntilChanged().collect { meter.sample(player, record = it) }
        }
        scope.launch {
            graph.sleep.deadline.collectLatest { end ->
                player.pauseAtEndOfMediaItems = end == -1L
                if (end > 0) {
                    // The service may have been stopped when an old deadline passed.
                    val remaining = end - android.os.SystemClock.elapsedRealtime()
                    if (remaining > 0L) delay(remaining)
                    if (graph.sleep.deadline.value == end) {
                        if (remaining > 0L) player.pause()
                        graph.sleep.set(0)
                    }
                }
            }
        }
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && graph.sleep.deadline.value == -1L)
                    graph.sleep.set(0)
            }
            override fun onVolumeChanged(volume: Float) {
                volumeSave?.cancel()
                volumeSave = scope.launch { delay(300); saveVolume() }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val failure = streamFailure(player.currentMediaItem?.mediaId, error)
                graph.lastStreamFailure = failure
                scope.launch { graph.diagnostics.event("playback", failure?.problem?.name ?: error.errorCodeName) }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                activeTrackId = player.currentMediaItem?.mediaId
                if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) favorites.update(player.currentMediaItem)
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_IS_PLAYING_CHANGED)) SpectrumAudio.clear()
                if (events.containsAny(Player.EVENT_VOLUME_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION))
                    meter.sample(player, transition = events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION))
                if (player.isPlaying && events.containsAny(Player.EVENT_VOLUME_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    player.currentMediaItem?.let { item ->
                        if (item.mediaId != lastAudibleItem && item.mediaId.isNotBlank()) {
                            lastAudibleItem = item.mediaId
                            lastHistoryTime = maxOf(System.currentTimeMillis(), lastHistoryTime + 1)
                            val online = item.localConfiguration?.uri?.let(::pluginId)
                            graph.history.record(HistoryEntry(item.mediaId, lastHistoryTime,
                                item.mediaMetadata.extras?.getString(ORIGINAL_QUEUE_TITLE) ?: item.mediaMetadata.title?.toString().orEmpty(), item.mediaMetadata.artist?.toString().orEmpty(),
                                online?.sourceId, online?.trackId))
                        }
                    }
                }
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
                    queueIds = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
                    if (!filteringQueue && filteredQueue != null && filteredQueue != entryIds()) filteredQueue = null
                    mixedQueue = if (queueIds.any { it.startsWith("plugin:") }) List(player.mediaItemCount) { player.getMediaItemAt(it).asQueueSong() } else emptyList()
                    if (queueIds.isNotEmpty()) preserveLocalResume = queueIds.any { it.startsWith("plugin:") }
                }
                if (events.containsAny(
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                        Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        Player.EVENT_REPEAT_MODE_CHANGED,
                    )
                ) storePosition()
            }
        })
        val openPlayer = Intent(this, PlayerActivity::class.java).setAction(OPEN_PLAYER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val launch = PendingIntent.getActivity(
            this, 0, openPlayer,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaLibrarySession.Builder(this, tuning.controls, SessionCallback())
            .setBitmapLoader(sessionCoverLoader(this))
            .setSessionActivity(launch)
            .build()
        favorites.bind(session)
        scope.launch {
            graph.library.metadataChanges.collect { track ->
                // Keep playback options. A renamed SAF document can have a new URI even with a stable track ID.
                for (index in 0 until player.mediaItemCount) {
                    val item = player.getMediaItemAt(index)
                    if (item.mediaId != track.id) continue
                    val tags = item.mediaMetadata.buildUpon().setTitle(track.title).setArtist(track.artist)
                        .setAlbumTitle(track.album).build()
                    val replacement = item.buildUpon().setMediaMetadata(tags)
                    val uri = item.localConfiguration?.uri
                    if (uri?.scheme == "content" && track.uri.startsWith("content://") && uri.toString() != track.uri)
                        replacement.setUri(track.uri)
                    player.replaceMediaItem(index, replacement.build().withDisplayTitle(graph.languages, track.title))
                }
            }
        }
        scope.launch {
            graph.languages.revision.collect {
                for (index in 0 until player.mediaItemCount) {
                    val item = player.getMediaItemAt(index)
                    val updated = item.withDisplayTitle(graph.languages)
                    if (updated !== item) player.replaceMediaItem(index, updated)
                }
            }
        }
        scope.launch {
            graph.scripts.store.awaitReady()
            graph.scripts.store.installed.map { playableSources() }.distinctUntilChanged().collect { enabled ->
                enabledPlugins = enabled
                fun disabled(id: String) = onlineMediaId(id)?.providerId?.let { it !in enabled } == true
                val remove = (player.mediaItemCount - 1 downTo 0).filter { disabled(player.getMediaItemAt(it).mediaId) }
                if (remove.isNotEmpty()) {
                    storePosition()
                    filteringQueue = true
                    try {
                        if (player.currentMediaItem?.mediaId?.let(::disabled) == true) player.pause()
                        for (index in remove) player.removeMediaItem(index)
                    } finally {
                        filteredQueue = entryIds()
                        filteringQueue = false
                    }
                }
            }
        }
        scope.launch {
            try {
                restore()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A stale or unavailable saved queue must not prevent a new playback session.
            }
            initialized = true
            if (player.mediaItemCount > 0) storePosition()
            while (isActive) {
                delay(5000)
                if (player.isPlaying) { meter.sample(player); storePosition() }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session

    private fun entryIds() = List(player.mediaItemCount) { player.getMediaItemAt(it).queueIdentity() }

    private fun playableSources(): Set<String> {
        val store = sempliceGraph.scripts.store
        return store.installed.value.mapNotNullTo(mutableSetOf()) { p ->
            p.manifest.id.takeIf { "stream" in p.manifest.capabilities && "network" in p.permissions &&
                store.allowed(it, p.digest, "player") }
        }
    }

    private suspend fun restore() {
        val graph = sempliceGraph
        graph.scripts.store.awaitReady()
        val mixed = graph.resume.mixed()
        if (mixed != null && mixed.songs.isNotEmpty()) {
            if (player.mediaItemCount == 0) filteredQueue = emptyList()
            graph.library.refreshNow()
            val local = graph.library.availableByIds(mixed.songs.map { it.id })
            val enabled = playableSources()
            var unavailable = false
            val restored = mixed.songs.mapIndexedNotNull { index, song ->
                val remote = onlineMediaId(song.id)
                val track = local[song.id] ?: remote?.let { graph.downloads.published("plugin:" + it.providerId, it.downloadKey()) }?.let { graph.library.track(it) }
                if (track == null && remote != null && remote.providerId !in enabled) unavailable = true
                val item = track?.asMediaItem() ?: remote?.takeIf { it.providerId in enabled }?.let {
                    val uri = Uri.Builder().scheme(PLUGIN_SCHEME).authority(it.providerId).appendPath(it.sourceId).appendPath(it.trackId).build()
                    MediaItem.Builder().setMediaId(song.id).setMimeType(it.mimeType).setUri(uri)
                        .setMediaMetadata(MediaMetadata.Builder().setTitle(song.title).setArtist(song.artist).setAlbumTitle(song.album)
                            .setArtworkUri(song.artwork?.let(Uri::parse)).build()).build()
                } ?: return@mapIndexedNotNull null
                index to item.withQueueIdentity(song.entryId).withDisplayTitle(graph.languages)
            }
            if (restored.isNotEmpty()) {
                if (player.mediaItemCount > 0) return
                val index = restored.indexOfFirst { it.first >= mixed.index }.coerceAtLeast(0)
                filteredQueue = if (unavailable) restored.map { it.second.queueIdentity() } else null
                player.setMediaItems(restored.map { it.second }, index, if (restored[index].first == mixed.index) mixed.position else 0L)
                player.shuffleModeEnabled = mixed.shuffle; player.repeatMode = mixed.repeat.coerceIn(0, 2)
                player.playWhenReady = false; player.prepare()
                return
            }
        }
        val snapshot = withContext(Dispatchers.IO) { graph.resume.load() } ?: return
        if (snapshot.ids.isEmpty()) return
        // Index against actual storage and grants before attempting to reopen earlier URIs.
        graph.library.refreshNow()
        val tracks = graph.library.availableByIds(snapshot.ids)
        val plan = restoreQueue(snapshot, tracks.keys) ?: return
        val sequence = withContext(Dispatchers.Default) { plan.ids.map { tracks.getValue(it).asMediaItem().withQueueIdentity().withDisplayTitle(graph.languages) } }
        if (player.mediaItemCount != 0) return // A tap during restore is newer than the saved session.
        val duration = tracks.getValue(plan.ids[plan.index]).durationMs
        val position = plan.positionMs.let { if (duration > 0) it.coerceAtMost(duration) else it }
        if (filteredQueue != null) filteredQueue = sequence.map { it.queueIdentity() }
        player.setMediaItems(sequence, plan.index, position)
        player.shuffleModeEnabled = snapshot.shuffle
        player.repeatMode = snapshot.repeatMode.coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
        player.playWhenReady = false
        player.prepare()
    }

    private fun storePosition() {
        if (!initialized || filteringQueue) return
        if (queueIds.size != player.mediaItemCount) {
            queueIds = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
        }
        val position = player.currentMediaItemIndex.coerceAtLeast(0)
        if (filteredQueue == null) {
            sempliceGraph.resume.saveMixed(ResumeStore.Mixed(mixedQueue, position, player.currentPosition.coerceAtLeast(0),
                player.shuffleModeEnabled, player.repeatMode))
        }
        if (queueIds.isEmpty() && preserveLocalResume || queueIds.getOrNull(position)?.startsWith("plugin:") == true) return
        val localIds = queueIds.filterNot { it.startsWith("plugin:") }
        val localIndex = queueIds.take(position).count { !it.startsWith("plugin:") }
        sempliceGraph.resume.save(PlaybackSnapshot(
            localIds, localIndex,
            player.currentPosition.coerceAtLeast(0), player.shuffleModeEnabled, player.repeatMode,
        ))
    }

    override fun onDestroy() {
        app.semplice.player.widget.WidgetPlayback.detach(this)
        meter.sample(player, record = false)
        storePosition()
        desktopLyrics?.close()
        if (volumeSave?.isActive == true) saveVolume()
        tuning.close()
        scope.cancel()
        session.release()
        sempliceGraph.effects.attach(0)
        player.release()
        activeTrackId = null
        SpectrumAudio.clear()
        super.onDestroy()
    }

    private inner class SessionCallback : CarLibrary(this@PlaybackService, scope) {
        override fun onMediaButtonEvent(session: MediaSession, controller: MediaSession.ControllerInfo, intent: Intent): Boolean {
            if (controller.uid != Process.myUid() && !controller.isTrusted) return false
            return tuning.headset(intent) || super.onMediaButtonEvent(session, controller, intent)
        }

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (controller.uid == Process.myUid() || session.isMediaNotificationController(controller)) {
                return MediaSession.ConnectionResult.AcceptedResultBuilder()
                    .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
                    .setAvailableSessionCommands(favorites.commands).build()
            }
            if (!controller.isTrusted) return MediaSession.ConnectionResult.reject()
            val controls = session.player.availableCommands.buildUpon()
                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS)
                .setAvailablePlayerCommands(controls).build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo,
            customCommand: androidx.media3.session.SessionCommand, args: android.os.Bundle,
        ): ListenableFuture<androidx.media3.session.SessionResult> {
            if (controller.uid != Process.myUid() && !session.isMediaNotificationController(controller))
                return Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionError.ERROR_PERMISSION_DENIED))
            return favorites.handle(customCommand, player.currentMediaItem)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            if (controller.uid != Process.myUid()) return if (controller.isTrusted) resolveTrusted(mediaItems)
                else Futures.immediateFuture(emptyList())
            val entries = hashSetOf<String>()
            val items = mediaItems.mapNotNull { item ->
                val uri = item.localConfiguration?.uri ?: item.requestMetadata.mediaUri
                val provider = uri?.let(::pluginId)?.takeIf { it.providerId in enabledPlugins }
                val online = provider != null
                if (uri == null || (uri.scheme != ContentResolver.SCHEME_CONTENT && !online)) null
                else {
                    val resolved = if (item.localConfiguration != null) item else item.buildUpon().setUri(uri).apply {
                        if (provider != null) setMimeType(provider.mimeType)
                    }.build()
                    if (resolved.queueIdentity() != resolved.mediaId && entries.add(resolved.queueIdentity())) resolved
                    else resolved.withQueueIdentity().also { entries.add(it.queueIdentity()) }
                }
            }
            if (items.any { it.mediaId.startsWith("plugin:") }) storePosition()
            return Futures.immediateFuture(items.map { it.withDisplayTitle(sempliceGraph.languages) })
        }
    }

    companion object {
        const val OPEN_PLAYER = "app.semplice.player.OPEN_PLAYER"
        @Volatile internal var activeTrackId: String? = null
            private set
    }
}

internal const val ORIGINAL_QUEUE_TITLE = "semplice.originalTitle"

internal fun MediaItem.withDisplayTitle(languages: SongLanguages,
    original: String = mediaMetadata.extras?.getString(ORIGINAL_QUEUE_TITLE) ?: mediaMetadata.title?.toString().orEmpty()): MediaItem {
    val visible = languages.title(mediaId, original)
    if (mediaMetadata.title == visible && mediaMetadata.extras?.getString(ORIGINAL_QUEUE_TITLE) == original) return this
    val extras = android.os.Bundle(mediaMetadata.extras ?: android.os.Bundle.EMPTY).apply { putString(ORIGINAL_QUEUE_TITLE, original) }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setTitle(visible).setExtras(extras).build()).build()
}

internal fun Track.asMediaItem(): MediaItem {
    val location = Uri.parse(uri)
    return MediaItem.Builder()
        .setMediaId(id)
        .setMimeType(onlineMediaId(id)?.mimeType)
        .setUri(location)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(location).build())
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist)
            .setAlbumTitle(album).setIsPlayable(true).build())
        .build()
}
