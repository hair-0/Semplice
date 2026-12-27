package app.semplice.player.playback

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.VolumeShaper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.*
import kotlin.random.Random

@OptIn(UnstableApi::class)
internal class PlaybackEngine(
    private val context: Context,
    private val main: ExoPlayer,
    private val mix: MixProcessor,
    private val scope: CoroutineScope,
) : Player.Listener {
    private val audio = requireNotNull(context.getSystemService(AudioManager::class.java))
    private val effects = context.sempliceGraph.effects
    private val timer = context.sempliceGraph.sleep
    private val preferences = context.tuningPreferences()
    private var route = OutputRoute.SPEAKER
    private var options = context.listeningOptions(route)
    private var tags = emptyMap<String, String>()
    private var tagsJob: Job? = null
    private data class PairKey(val current: String, val next: String, val uri: android.net.Uri,
        val currentAlbum: String, val nextAlbum: String, val mode: GainMode, val checkAlbum: Boolean)
    private data class Prepared(val key: PairKey, val gapless: Boolean, val tags: Map<String, String>)
    private var preparing: PairKey? = null
    private var prepared: Prepared? = null
    private var prefetch: Job? = null
    private var shuffleJob: Job? = null
    private var shuffled: List<String>? = null
    private var pauseJob: Job? = null
    private var ramp: VolumeShaper? = null
    private var disconnectedAt = 0L
    private var disconnectedTrack: String? = null
    private var incoming: ExoPlayer? = null
    private var incomingId: String? = null
    private var overlap: VolumeShaper? = null
    private var overlapFailedFor: String? = null
    private var monitor: Job? = null
    private var transfer: Job? = null
    private var closed = false

    private fun updateOptions() {
        val previous = options
        options = context.listeningOptions(route)
        mix.balance = options.balance
        mix.gain = replayFactor(tags, options.gain) ?: 1f
        if (options.gain != previous.gain) loadTags()
        if (previous.smartShuffle != options.smartShuffle) updateOrder()
        if (options != previous) {
            endOverlap()
            prepareNext()
        }
    }

    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> if (!closed) updateOptions() }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            if (closed || !options.autoResume || disconnectedTrack == null ||
                added.none { it.isSink && audioRoute(it.type) != OutputRoute.SPEAKER }) return
            scope.launch {
                delay(600)
                val key = disconnectedTrack ?: return@launch
                disconnectedTrack = null
                if (!options.autoResume || SystemClock.elapsedRealtime() - disconnectedAt > 120_000 ||
                    main.currentMediaItem?.queueIdentity() != key || main.playWhenReady || timer.deadline.value != 0L) return@launch
                val active = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                if (added.any { item -> active.any { it.id == item.id && audioRoute(it.type) != OutputRoute.SPEAKER } })
                    controls.play()
            }
        }
    }

    // Envelopes run in Android's AudioTrack. ExoPlayer.volume stays the user's volume.
    val controls: Player = object : ForwardingPlayer(main) {
        override fun play() = changePlayback(true)
        override fun pause() = changePlayback(false)
        override fun setPlayWhenReady(playWhenReady: Boolean) = changePlayback(playWhenReady)
    }

    init {
        updateOptions()
        effects.route(route)
        preferences.registerOnSharedPreferenceChangeListener(changed)
        audio.registerAudioDeviceCallback(devices, null)
        main.addListener(this)
        if (main.isPlaying) startMonitor()
    }

    private fun startMonitor() {
        if (monitor?.isActive == true) return
        monitor = scope.launch {
            var nextRefresh = 0L
            while (isActive && !closed && main.isPlaying) {
                val now = SystemClock.elapsedRealtime()
                if (now >= nextRefresh) {
                    refreshOutput()
                    nextRefresh = now + 800L
                }
                if (options.transition > 0) checkTransition()
                delay(when {
                    incoming != null -> 40L
                    options.transition > 0 -> 350L
                    else -> 800L
                })
            }
        }
    }

    private fun releaseRamp() {
        runCatching { ramp?.close() }
        ramp = null
    }

    private fun changePlayback(play: Boolean) {
        disconnectedTrack = null
        pauseJob?.cancel()
        releaseRamp()
        if (play == main.playWhenReady) return
        val smooth = options.ramp && PlaybackStatus.audition == null && incoming == null
        if (smooth && (play || main.isPlaying)) ramp = mix.shape(180L, play)
        if (play) main.play()
        if (ramp == null) {
            if (!play) main.pause()
            return
        }
        pauseJob = scope.launch {
            delay(185)
            if (!play) main.pause()
            releaseRamp()
        }
    }

    @Suppress("DEPRECATION")
    fun headset(intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_MEDIA_BUTTON) return false
        val event = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
        val action = when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT -> options.next
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> options.previous
            KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> options.tap
            else -> return false
        }
        if (action == HeadsetAction.STANDARD) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) when (action) {
            HeadsetAction.NEXT -> main.seekToNextMediaItem()
            HeadsetAction.PREVIOUS -> main.seekToPreviousMediaItem()
            HeadsetAction.BACK -> main.seekTo((main.currentPosition - 10_000).coerceAtLeast(0))
            HeadsetAction.FORWARD -> main.seekTo((main.currentPosition + 10_000).coerceAtMost(main.duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
            HeadsetAction.PLAY_PAUSE -> changePlayback(!main.playWhenReady)
            HeadsetAction.STANDARD -> Unit
        }
        return true
    }

    private fun refreshOutput() {
        val track = mix.track
        val device = runCatching { track?.routedDevice }.getOrNull()
        if (device != null) {
            val active = audioRoute(device.type)
            if (active != route) {
                route = active
                effects.route(active)
                updateOptions()
            }
        }
        val format = main.audioFormat
        val bits = encodingDepth(runCatching { track?.audioFormat }.getOrNull() ?: 0)
        PlaybackStatus.output.value = OutputStatus(
            route, runCatching { track?.sampleRate }.getOrNull() ?: 0,
            runCatching { track?.channelCount }.getOrNull() ?: 0, bits, format?.sampleMimeType,
            format?.sampleRate ?: 0, format?.bitrate ?: 0, encodingDepth(format?.pcmEncoding ?: 0),
            mix.pcm && bits > 0, replayFactor(tags, options.gain) != null,
        )
    }

    private fun loadTags() {
        tagsJob?.cancel()
        val item = main.currentMediaItem
        val uri = item?.localConfiguration?.uri
        val entry = item?.queueIdentity()
        val cached = prepared?.takeIf { it.key.next == entry && it.key.uri == uri && it.key.mode == options.gain }
        tags = cached?.tags.orEmpty()
        mix.gain = replayFactor(tags, options.gain) ?: 1f
        if (uri?.scheme != "content" || options.gain == GainMode.OFF || cached != null) return
        tagsJob = scope.launch {
            val result = readGainTags(context, uri)
            ensureActive()
            if (closed || entry != main.currentMediaItem?.queueIdentity()) return@launch
            tags = result
            mix.gain = replayFactor(tags, options.gain) ?: 1f
        }
    }

    private fun album(item: MediaItem) = app.semplice.player.library.albumKey(
        item.mediaMetadata.albumTitle?.toString()?.trim().orEmpty(),
        item.mediaMetadata.artist?.toString()?.trim().orEmpty())

    private fun prepareNext() {
        val item = main.currentMediaItem
        val index = main.nextMediaItemIndex
        val next = if (index in 0 until main.mediaItemCount) main.getMediaItemAt(index) else null
        val uri = next?.localConfiguration?.uri
        if (closed || item == null || next == null || uri?.scheme != "content" || !main.playWhenReady ||
            main.repeatMode == Player.REPEAT_MODE_ONE || (options.transition == 0 && options.gain == GainMode.OFF)) {
            prefetch?.cancel()
            preparing = null
            prepared = null
            return
        }
        val key = PairKey(item.queueIdentity(), next.queueIdentity(), uri, album(item), album(next), options.gain,
            options.transition > 0)
        if (key == preparing || key == prepared?.key) return
        prefetch?.cancel()
        preparing = key
        prepared = null
        if (transfer == null && incomingId != null && incomingId != key.next) endOverlap()
        prefetch = scope.launch {
            try {
                // Coalesce rapid skips and the initial expansion of a large queue.
                delay(180)
                val links = if (!key.checkAlbum) emptyMap() else try {
                    context.sempliceGraph.db.info().links("ALBUM", listOf(item.mediaId, next.mediaId))
                        .associate { it.trackId to it.uid }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { emptyMap() }
                val together = useGapless(key.currentAlbum, key.nextAlbum, links[item.mediaId], links[next.mediaId])
                val gain = if (key.mode == GainMode.OFF) emptyMap() else readGainTags(context, key.uri)
                ensureActive()
                if (!closed && preparing == key) prepared = Prepared(key, together, gain)
            } finally {
                if (preparing == key) preparing = null
            }
        }
    }

    internal fun restoreOrder(items: List<MediaItem>, order: IntArray) {
        require(order.size == main.mediaItemCount && items.size == order.size)
        shuffleJob?.cancel()
        shuffled = if (options.smartShuffle) items.map { it.queueIdentity() } else null
        main.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order, Random.nextLong()))
    }

    private fun updateOrder() {
        if (!options.smartShuffle || !main.shuffleModeEnabled || main.mediaItemCount < 2) {
            shuffleJob?.cancel()
            if (shuffled != null) {
                shuffled = null
                main.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(main.mediaItemCount))
            }
            return
        }
        val items = List(main.mediaItemCount, main::getMediaItemAt)
        val ids = items.map { it.queueIdentity() }
        if (ids == shuffled) return
        shuffled = ids
        shuffleJob?.cancel()
        val start = main.currentMediaItemIndex
        shuffleJob = scope.launch {
            val seed = Random.nextLong()
            val order = withContext(Dispatchers.Default) {
                diverseShuffle(items.map { it.mediaMetadata.artist?.toString()?.trim()?.lowercase().orEmpty().ifBlank { it.mediaId } }, start, seed)
            }
            if (ids == shuffled && main.mediaItemCount == ids.size) main.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order, seed))
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_TIMELINE_CHANGED)) updateOrder()
        if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_TIMELINE_CHANGED)) prepareNext()
        if (events.containsAny(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED) && transfer == null) endOverlap()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY && options.autoResume) {
            disconnectedAt = SystemClock.elapsedRealtime()
            disconnectedTrack = main.currentMediaItem?.queueIdentity()
        } else disconnectedTrack = null
        if (!playWhenReady) {
            endOverlap()
            if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                pauseJob?.cancel()
                releaseRamp()
            }
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        PlaybackStatus.audition = null
        overlapFailedFor = null
        loadTags()
        if (mediaItem == null) {
            PlaybackStatus.output.value = OutputStatus(route)
            endOverlap()
            return
        }
        val next = incoming ?: return
        if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || incomingId != mediaItem.queueIdentity() || !next.isPlaying) {
            endOverlap()
            return
        }
        // Only one player owns the queue. Transfer the already-heard head of
        // the new item instead of replaying it and counting two plays.
        transfer = scope.launch(start = CoroutineStart.LAZY) {
            try {
                main.seekTo(next.currentPosition)
                withTimeoutOrNull(1200) {
                    while (!main.isPlaying && main.playWhenReady) delay(20)
                }
            } finally {
                if (next === incoming) endOverlap()
            }
        }
        transfer?.start()
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            val handoff = transfer != null && incomingId == newPosition.mediaItem?.queueIdentity() &&
                kotlin.math.abs((incoming?.currentPosition ?: -1000L) - newPosition.positionMs) < 180L
            if (!handoff) endOverlap()
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) startMonitor() else {
            monitor?.cancel()
            if (transfer == null) endOverlap()
        }
    }

    override fun onVolumeChanged(volume: Float) {
        if (overlap != null && transfer == null) checkTransition()
        else if (transfer != null) incoming?.volume = volume
    }

    private fun checkTransition() {
        if (transfer != null) return
        val current = main.currentMediaItem ?: return endOverlap()
        val index = main.nextMediaItemIndex
        if (index == C.INDEX_UNSET || main.repeatMode == Player.REPEAT_MODE_ONE ||
            main.playbackParameters.speed != 1f || timer.deadline.value != 0L || PlaybackStatus.audition != null ||
            main.duration <= 3_000 || current.localConfiguration?.uri?.scheme != "content" ||
            current.queueIdentity() == overlapFailedFor || pauseJob?.isActive == true) return endOverlap()
        val next = main.getMediaItemAt(index)
        val prediction = prepared
        // Never start a fade until the next entry and its ReplayGain have been checked.
        if (prediction == null || prediction.key.current != current.queueIdentity() ||
            prediction.key.next != next.queueIdentity() || prediction.gapless ||
            next.localConfiguration?.uri?.scheme != "content" || current.mediaId == next.mediaId ||
            incoming != null && incomingId != next.queueIdentity()) return endOverlap()
        val remaining = main.duration - main.currentPosition
        val ms = minOf(main.duration / 2, options.transition * 1000L)
        if (remaining > ms + 2000L) return endOverlap()
        if (incoming == null && remaining > 500) {
            try {
                val otherMix = MixProcessor().apply {
                    balance = mix.balance
                    gain = replayFactor(prediction.tags, options.gain) ?: 1f
                }
                val temp = ExoPlayer.Builder(context, SpectrumRenderers(context, otherMix, false)).build()
                incoming = temp
                incomingId = next.queueIdentity()
                temp.setAudioAttributes(AudioAttributes.DEFAULT, false)
                temp.setHandleAudioBecomingNoisy(true)
                temp.volume = 0f
                if (main.audioSessionId > 0) temp.audioSessionId = main.audioSessionId
                temp.setMediaItem(next)
                temp.prepare()
            } catch (_: RuntimeException) {
                overlapFailedFor = current.queueIdentity()
                endOverlap()
            }
        }
        val temp = incoming ?: return
        if (temp.playerError != null || temp.playbackState == Player.STATE_ENDED) {
            overlapFailedFor = current.queueIdentity()
            return endOverlap()
        }
        if (remaining > minOf(ms, temp.duration / 2) || temp.playbackState != Player.STATE_READY) return
        if (overlap == null && remaining >= 250) {
            overlap = mix.shape(remaining, false)
            if (overlap == null) {
                overlapFailedFor = current.queueIdentity()
                return endOverlap()
            }
            temp.play()
        }
        if (overlap != null) {
            val progress = (1f - remaining.toFloat() / minOf(ms, temp.duration / 2).coerceAtLeast(1)).coerceIn(0f, 1f)
            temp.volume = main.volume * kotlin.math.sin(progress * Math.PI / 2).toFloat()
        }
    }

    private fun endOverlap() {
        val extra = incoming
        incoming = null
        incomingId = null
        val previous = transfer
        transfer = null
        previous?.cancel()
        extra?.release()
        runCatching { overlap?.close() }
        overlap = null
    }

    fun close() {
        closed = true
        prefetch?.cancel()
        tagsJob?.cancel()
        shuffleJob?.cancel()
        pauseJob?.cancel()
        monitor?.cancel()
        main.removeListener(this)
        preferences.unregisterOnSharedPreferenceChangeListener(changed)
        audio.unregisterAudioDeviceCallback(devices)
        endOverlap()
        releaseRamp()
        mix.track = null
        PlaybackStatus.output.value = OutputStatus()
        PlaybackStatus.audition = null
    }
}
