package app.semplice.player.playback

import android.content.ComponentName
import android.content.Context
import app.semplice.player.sempliceGraph
import android.os.Bundle
import java.util.UUID
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@kotlinx.serialization.Serializable
data class QueueSong(val id: String, val title: String, val artist: String, val album: String, val artwork: String? = null,
    val entryId: String = id, val sourcePart: Int? = null)

data class NowPlaying(
    val connected: Boolean = false,
    val song: QueueSong? = null,
    val index: Int = 0,
    val showPause: Boolean = false,
    val buffering: Boolean = false,
    val durationMs: Long = 0,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val error: Boolean = false,
    val volume: Float = 1f,
    val speed: Float = 1f,
    val problem: PlaybackProblem? = null,
)

internal enum class PlaybackMode { ORDERED, ALL, ONE, SHUFFLE }

internal fun playbackMode(shuffle: Boolean, repeat: Int): PlaybackMode = when {
    shuffle -> PlaybackMode.SHUFFLE
    repeat == Player.REPEAT_MODE_ONE -> PlaybackMode.ONE
    repeat == Player.REPEAT_MODE_ALL -> PlaybackMode.ALL
    else -> PlaybackMode.ORDERED
}

@OptIn(UnstableApi::class)
class PlaybackClient(private val app: Context) {
    private val mutableNow = MutableStateFlow(NowPlaying())
    val now = mutableNow.asStateFlow()
    private val mutableQueue = MutableStateFlow<List<QueueSong>>(emptyList())
    val queue = mutableQueue.asStateFlow()
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var connecting: CompletableDeferred<MediaController?>? = null

    private val selectedMode = kotlinx.coroutines.flow.MutableSharedFlow<PlaybackMode>(
        extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    internal val modeChanges: kotlinx.coroutines.flow.Flow<PlaybackMode> = selectedMode

    private val clockRevision = MutableStateFlow(0L)
    internal val positionChanges = clockRevision.asStateFlow()
    internal val isAdvancing get() = controller?.isPlaying == true

    private val events = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) readQueue(player)
            readNow(player)
            clockRevision.value++
        }
    }

    fun connect() {
        if (controller?.isConnected == false) close()
        if (future != null) return
        val waiting = CompletableDeferred<MediaController?>()
        connecting = waiting
        val pending = try {
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            MediaController.Builder(app, token).setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    if (this@PlaybackClient.controller === controller) connectionFailed()
                }
            }).buildAsync()
        } catch (_: RuntimeException) {
            connectionFailed()
            return
        }
        future = pending
        pending.addListener({
            if (future !== pending) return@addListener
            val active = runCatching { pending.get() }.getOrNull()
            if (active == null || !active.isConnected) {
                connectionFailed()
            } else {
                controller = active
                active.addListener(events)
                readQueue(active)
                readNow(active)
                clockRevision.value++
                connecting = null
                waiting.complete(active)
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private fun connectionFailed() {
        close()
        mutableNow.value = mutableNow.value.copy(connected = false, buffering = false,
            showPause = false, error = true, problem = PlaybackProblem.CONNECTION)
    }

    /** A cancelled tap cannot fire when the shared service connection eventually arrives. */
    private suspend fun connectedPlayer(): MediaController? {
        currentCoroutineContext().ensureActive()
        controller?.takeIf { it.isConnected }?.let { return it }
        connect()
        controller?.takeIf { it.isConnected }?.let { return it }
        val pending = connecting ?: return null
        val active = withTimeoutOrNull(15_000) { pending.await() }
        if (active == null && connecting === pending) connectionFailed()
        currentCoroutineContext().ensureActive()
        return active?.takeIf { controller === it && it.isConnected }
    }

    fun close() {
        controller?.removeListener(events)
        controller = null
        val pending = future
        future = null
        val waiting = connecting
        connecting = null
        waiting?.complete(null)
        if (pending != null) MediaController.releaseFuture(pending)
    }

    private fun readNow(player: Player) {
        val item = player.currentMediaItem?.asQueueSong()
        mutableNow.value = NowPlaying(
            connected = true, song = item, index = player.currentMediaItemIndex.coerceAtLeast(0),
            showPause = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
            buffering = player.playbackState == Player.STATE_BUFFERING,
            durationMs = player.duration.coerceAtLeast(0), hasPrevious = player.hasPreviousMediaItem(),
            hasNext = player.hasNextMediaItem(), shuffle = player.shuffleModeEnabled, repeat = player.repeatMode,
            problem = player.playerError?.let { error ->
                val online = item?.id?.startsWith("plugin:") == true
                val hint = if (online) app.sempliceGraph.lastStreamFailure?.takeIf {
                    it.mediaId == item.id && it.timestampMs == error.timestampMs
                } else null
                hint?.problem ?: playbackProblem(error.errorCode, online)
            },
            error = player.playerError != null, volume = player.volume, speed = player.playbackParameters.speed,
        )
    }

    private fun readQueue(player: Player) {
        mutableQueue.value = List(player.mediaItemCount) { player.getMediaItemAt(it).asQueueSong() }
    }

    fun volume(value: Float) { controller?.volume = value.coerceIn(0f, 1f) }
    fun speed(value: Float) { controller?.setPlaybackSpeed(value.coerceIn(.5f, 2f)) }

    suspend fun play(items: List<MediaItem>, start: Int, shuffled: Boolean? = null): Boolean {
        if (start !in items.indices) return false
        val entries = if (items.size < 64) items.map { it.withQueueIdentity() } else withContext(Dispatchers.Default) {
            items.map {
                currentCoroutineContext().ensureActive()
                it.withQueueIdentity()
            }
        }
        val player = connectedPlayer() ?: return false
        if (shuffled != null) {
            player.shuffleModeEnabled = shuffled
            if (player.repeatMode == Player.REPEAT_MODE_ONE) player.repeatMode = Player.REPEAT_MODE_OFF
        }
        player.setMediaItems(entries, start, C.TIME_UNSET)
        player.prepare()
        player.play()
        return true
    }

    /** A local tap starts immediately. Only the original, unedited one-entry queue may be extended. */
    internal suspend fun beginSelection(item: MediaItem): String? {
        val player = connectedPlayer() ?: return null
        val entry = item.withQueueIdentity()
        player.setMediaItem(entry)
        player.prepare()
        player.play()
        return entry.queueIdentity()
    }

    internal fun completeSelection(expected: String, before: List<MediaItem>, after: List<MediaItem>): Boolean {
        val player = controller ?: return false
        if (player.mediaItemCount != 1 || player.currentMediaItem?.queueIdentity() != expected) return false
        if (after.isNotEmpty()) player.addMediaItems(after)
        if (before.isNotEmpty()) player.addMediaItems(0, before)
        return true
    }

    fun retry() {
        val player = controller ?: return connect()
        if (player.mediaItemCount == 0) return
        player.prepare()
        player.play()
    }

    fun toggle() {
        val player = controller ?: return
        if (player.mediaItemCount == 0) return
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) player.pause()
        else {
            if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    internal fun audition(entry: String, startMs: Long) {
        val player = controller ?: return
        if (player.currentMediaItem?.queueIdentity() != entry) return
        PlaybackStatus.audition = entry
        player.seekTo(startMs)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    internal fun pauseAudition(entry: String) {
        if (PlaybackStatus.audition == entry) PlaybackStatus.audition = null
        val player = controller ?: return
        if (player.currentMediaItem?.queueIdentity() == entry) player.pause()
    }

    suspend fun add(item: MediaItem, next: Boolean): Boolean {
        val player = connectedPlayer() ?: return false
        if (next && player.mediaItemCount > 0) player.addMediaItem(player.currentMediaItemIndex + 1, item.withQueueIdentity())
        else player.addMediaItem(item.withQueueIdentity())
        return true
    }

    fun holdFileForTagWrite(id: String): () -> Unit {
        val player = controller ?: return {}
        if (player.currentMediaItem?.mediaId != id || player.playbackState == Player.STATE_IDLE) return {}
        val resume = player.playWhenReady
        val position = player.currentPosition
        player.pause()
        player.stop()
        return {
            if (controller === player && player.currentMediaItem?.mediaId == id && player.playbackState == Player.STATE_IDLE) {
                player.seekTo(position)
                player.prepare()
                if (resume) player.play()
            }
        }
    }

    internal fun playQueued(entry: String) {
        val player = controller ?: return
        playQueued(queueKeys(player).indexOf(entry))
    }

    private fun queueKeys(player: Player) = List(player.mediaItemCount) { player.getMediaItemAt(it).queueIdentity() }

    internal fun moveEntries(expected: List<String>, selected: Set<String>, grabbed: String, delta: Int): Boolean {
        val player = controller ?: return false
        val current = queueKeys(player)
        if (current != expected) return false
        val target = moveQueueGroup(current, selected, grabbed, delta)
        val working = current.toMutableList()
        target.forEachIndexed { index, key ->
            if (working[index] != key) {
                val from = working.indexOf(key)
                if (from < 0) return false
                player.moveMediaItem(from, index)
                working.removeAt(from)
                working.add(index, key)
            }
        }
        return true
    }

    internal fun removeEntries(expected: List<String>, entries: Set<String>, allowCurrent: Boolean = false): Boolean {
        val player = controller ?: return false
        val current = player.currentMediaItem?.queueIdentity()
        if (!allowCurrent && current in entries || queueKeys(player) != expected) return false
        val ranges = queueRemovalRanges(expected, entries) ?: return false
        for (range in ranges) player.removeMediaItems(range.first, range.last + 1)
        return true
    }

    fun playQueued(index: Int) {
        val player = controller ?: return
        if (index !in 0 until player.mediaItemCount) return
        player.seekToDefaultPosition(index)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    fun seekTo(positionMs: Long) { controller?.seekTo(positionMs) }
    fun positionMs(): Long = controller?.currentPosition?.coerceAtLeast(0) ?: 0L
    fun previous() { controller?.seekToPrevious() }
    fun next() { controller?.seekToNextMediaItem() }
    fun shuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    fun repeat() { controller?.let { it.repeatMode = (it.repeatMode + 1) % 3 } }
    fun switchMode() {
        val player = controller ?: return
        val previous = playbackMode(player.shuffleModeEnabled, player.repeatMode)
        when {
            player.shuffleModeEnabled -> {
                player.shuffleModeEnabled = false
                player.repeatMode = Player.REPEAT_MODE_OFF
            }
            player.repeatMode == Player.REPEAT_MODE_ONE -> {
                player.repeatMode = Player.REPEAT_MODE_OFF
                player.shuffleModeEnabled = true
            }
            player.repeatMode == Player.REPEAT_MODE_ALL -> player.repeatMode = Player.REPEAT_MODE_ONE
            else -> player.repeatMode = Player.REPEAT_MODE_ALL
        }
        val current = playbackMode(player.shuffleModeEnabled, player.repeatMode)
        if (current != previous) selectedMode.tryEmit(current)
    }
    fun move(from: Int, to: Int) {
        controller?.let { if (from in 0 until it.mediaItemCount && to in 0 until it.mediaItemCount) it.moveMediaItem(from, to) }
    }
    fun remove(index: Int) {
        controller?.let { if (index in 0 until it.mediaItemCount) it.removeMediaItem(index) }
    }
}

internal fun MediaItem.asQueueSong() = QueueSong(mediaId,
    mediaMetadata.extras?.getString(ORIGINAL_QUEUE_TITLE) ?: mediaMetadata.title?.toString().orEmpty(), mediaMetadata.artist?.toString().orEmpty(),
    mediaMetadata.albumTitle?.toString().orEmpty(), mediaMetadata.artworkUri?.toString(), queueIdentity(),
    mediaMetadata.extras?.getInt("semplice.sourcePart")?.takeIf { it > 0 })

private const val ENTRY_KEY = "semplice.queueEntry"
internal fun MediaItem.queueIdentity(): String = mediaMetadata.extras?.getString(ENTRY_KEY) ?: mediaId

internal fun MediaItem.withQueueIdentity(entryId: String = UUID.randomUUID().toString()): MediaItem =
    buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(Bundle(mediaMetadata.extras ?: Bundle.EMPTY).apply {
        putString(ENTRY_KEY, entryId)
    }).build()).build()

/** Descending runs preserve the indices of earlier items and clear a full queue in one call.
 * Entry keys identify individual occurrences of a song. Reject stale or ambiguous keys. */
internal fun queueRemovalRanges(queue: List<String>, selected: Set<String>): List<IntRange>? {
    if (selected.isEmpty() || selected.size > queue.size) return null
    val remaining = selected.toMutableSet()
    val runs = mutableListOf<IntRange>()
    var end = -1
    for (i in queue.indices.reversed()) {
        val key = queue[i]
        if (key in selected) {
            if (!remaining.remove(key)) return null
            if (end == -1) end = i
        } else if (end >= 0) {
            runs.add((i + 1)..end)
            end = -1
        }
    }
    if (end >= 0) runs.add(0..end)
    return runs.takeIf { remaining.isEmpty() }
}
