package app.semplice.player.playback

import app.semplice.player.plugins.BILI_ID
import app.semplice.player.plugins.NETEASE_ID
import app.semplice.player.plugins.mimeType
import app.semplice.player.plugins.onlineMediaId
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Process
import androidx.annotation.OptIn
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
import androidx.media3.session.MediaSessionService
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private var initialized = false
    private var queueIds: List<String> = emptyList()
    private var preserveLocalResume = false
    private var enabledPlugins = emptySet<String>()
    private var lastAudibleItem: String? = null
    private var lastHistoryTime = 0L

    override fun onCreate() {
        super.onCreate()
        val graph = sempliceGraph
        val http = OkHttpDataSource.Factory(graph.pluginHttp).setUserAgent("Mozilla/5.0")
        val neteaseHttp = OkHttpDataSource.Factory(graph.neteaseHttp).setUserAgent("Semplice")
        val source = DefaultDataSource.Factory(this) {
            PluginAudioSource(http.createDataSource(), { provider ->
                val settings = graph.settings.settings.first()
                when (provider) {
                    BILI_ID -> settings.bilibiliEnabled
                    NETEASE_ID -> settings.neteaseEnabled
                    else -> false
                }
            }, neteaseHttp.createDataSource()) { id ->
                checkNotNull(graph.pluginSearch.providerFor(id.providerId)).resolveAudio(id)
            }
        }
        player = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(source)).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_LOCAL)
        }
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioSessionIdChanged(eventTime: AnalyticsListener.EventTime, audioSessionId: Int) {
                graph.effects.attach(audioSessionId)
            }
        })
        graph.effects.attach(player.audioSessionId)
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (player.isPlaying && events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    player.currentMediaItem?.let { item ->
                        if (item.mediaId != lastAudibleItem && item.mediaId.isNotBlank()) {
                            lastAudibleItem = item.mediaId
                            lastHistoryTime = maxOf(System.currentTimeMillis(), lastHistoryTime + 1)
                            val online = item.localConfiguration?.uri?.let(::pluginId)
                            graph.history.record(HistoryEntry(item.mediaId, lastHistoryTime,
                                item.mediaMetadata.title?.toString().orEmpty(), item.mediaMetadata.artist?.toString().orEmpty(),
                                online?.sourceId, online?.trackId))
                        }
                    }
                }
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
                    queueIds = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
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
        session = MediaSession.Builder(this, player)
            .setSessionActivity(launch)
            .setCallback(SessionCallback())
            .build()
        scope.launch {
            graph.library.metadataChanges.collect { track ->
                // Update the authoritative player timeline with its original
                // LocalConfiguration intact, including while no UI is attached.
                for (index in 0 until player.mediaItemCount) {
                    val item = player.getMediaItemAt(index)
                    if (item.mediaId != track.id) continue
                    val tags = item.mediaMetadata.buildUpon().setTitle(track.title).setArtist(track.artist)
                        .setAlbumTitle(track.album).build()
                    player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(tags).build())
                }
            }
        }
        scope.launch {
            graph.settings.settings.map {
                buildSet { if (it.bilibiliEnabled) add(BILI_ID); if (it.neteaseEnabled) add(NETEASE_ID) }
            }.distinctUntilChanged().collect { enabled ->
                enabledPlugins = enabled
                fun disabled(id: String) = onlineMediaId(id)?.providerId?.let { it !in enabled } == true
                if (player.currentMediaItem?.mediaId?.let(::disabled) == true) player.pause()
                for (index in player.mediaItemCount - 1 downTo 0) {
                    if (disabled(player.getMediaItemAt(index).mediaId)) player.removeMediaItem(index)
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
                if (player.isPlaying) storePosition()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    private suspend fun restore() {
        val graph = sempliceGraph
        val snapshot = withContext(Dispatchers.IO) { graph.resume.load() } ?: return
        if (snapshot.ids.isEmpty()) return
        // Index against actual storage and grants before attempting to reopen earlier URIs.
        graph.library.refreshNow()
        val tracks = graph.library.availableByIds(snapshot.ids)
        val plan = restoreQueue(snapshot, tracks.keys) ?: return
        val sequence = withContext(Dispatchers.Default) { plan.ids.map { tracks.getValue(it).asMediaItem().withQueueIdentity() } }
        if (player.mediaItemCount != 0) return // A tap during restore is newer than the saved session.
        val duration = tracks.getValue(plan.ids[plan.index]).durationMs
        val position = plan.positionMs.let { if (duration > 0) it.coerceAtMost(duration) else it }
        player.setMediaItems(sequence, plan.index, position)
        player.shuffleModeEnabled = snapshot.shuffle
        player.repeatMode = snapshot.repeatMode.coerceIn(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)
        player.playWhenReady = false
        player.prepare()
    }

    private fun storePosition() {
        if (!initialized) return
        if (queueIds.size != player.mediaItemCount) {
            queueIds = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
        }
        val position = player.currentMediaItemIndex.coerceAtLeast(0)
        if (queueIds.isEmpty() && preserveLocalResume || queueIds.getOrNull(position)?.startsWith("plugin:") == true) return
        val localIds = queueIds.filterNot { it.startsWith("plugin:") }
        val localIndex = queueIds.take(position).count { !it.startsWith("plugin:") }
        sempliceGraph.resume.save(PlaybackSnapshot(
            localIds, localIndex,
            player.currentPosition.coerceAtLeast(0), player.shuffleModeEnabled, player.repeatMode,
        ))
    }

    override fun onDestroy() {
        storePosition()
        scope.cancel()
        session.release()
        sempliceGraph.effects.attach(0)
        player.release()
        super.onDestroy()
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            if (controller.uid == Process.myUid()) return super.onConnect(session, controller)
            if (!controller.isTrusted) return MediaSession.ConnectionResult.reject()
            val controls = session.player.availableCommands.buildUpon()
                .remove(Player.COMMAND_SET_MEDIA_ITEM)
                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailablePlayerCommands(controls).build()
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> {
            if (controller.uid != Process.myUid()) return Futures.immediateFuture(emptyList())
            val entries = hashSetOf<String>()
            val items = mediaItems.mapNotNull { item ->
                val uri = item.localConfiguration?.uri ?: item.requestMetadata.mediaUri
                val provider = uri?.let(::pluginId)?.takeIf { it.providerId in enabledPlugins }
                val online = provider != null
                if (uri == null || (uri.scheme != ContentResolver.SCHEME_CONTENT && !online)) null
                else {
                    val resolved = if (item.localConfiguration != null) item else item.buildUpon().setUri(uri).apply {
                        if (provider != null) setMimeType(provider.mimeType)
                        if (provider?.providerId == NETEASE_ID) setCustomCacheKey(neteaseGrantKey(
                            item.clippingConfiguration.startPositionMs, item.clippingConfiguration.endPositionMs))
                    }.build()
                    if (resolved.queueIdentity() != resolved.mediaId && entries.add(resolved.queueIdentity())) resolved
                    else resolved.withQueueIdentity().also { entries.add(it.queueIdentity()) }
                }
            }
            if (items.any { it.mediaId.startsWith("plugin:") }) storePosition()
            return Futures.immediateFuture(items)
        }
    }

    companion object { const val OPEN_PLAYER = "app.semplice.player.OPEN_PLAYER" }
}

internal fun Track.asMediaItem(): MediaItem {
    val location = Uri.parse(uri)
    return MediaItem.Builder()
        .setMediaId(id)
        .setUri(location)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(location).build())
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist)
            .setAlbumTitle(album).setIsPlayable(true).build())
        .build()
}
