package app.semplice.player.playback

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
import androidx.media3.exoplayer.ExoPlayer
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

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_LOCAL)
        }
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) {
                    queueIds = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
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
        val sequence = withContext(Dispatchers.Default) { plan.ids.map { tracks.getValue(it).asMediaItem() } }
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
        sempliceGraph.resume.save(PlaybackSnapshot(
            queueIds, player.currentMediaItemIndex.coerceAtLeast(0),
            player.currentPosition.coerceAtLeast(0), player.shuffleModeEnabled, player.repeatMode,
        ))
    }

    override fun onDestroy() {
        storePosition()
        scope.cancel()
        session.release()
        player.release()
        super.onDestroy()
    }

    private class SessionCallback : MediaSession.Callback {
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
            val items = mediaItems.mapNotNull { item ->
                val uri = item.localConfiguration?.uri ?: item.requestMetadata.mediaUri
                if (uri?.scheme != ContentResolver.SCHEME_CONTENT) null
                else if (item.localConfiguration != null) item else item.buildUpon().setUri(uri).build()
            }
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
