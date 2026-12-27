package app.semplice.player.playback

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.VolumeShaper
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.kyant.taglib.TagLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

internal enum class OutputRoute { SPEAKER, WIRED, BLUETOOTH }
@Serializable internal enum class GainMode { OFF, TRACK, ALBUM }
@Serializable internal enum class HeadsetAction { STANDARD, PREVIOUS, NEXT, BACK, FORWARD, PLAY_PAUSE }
@Serializable
internal data class ListeningOptions(
    val balance: Int = 0,
    val gain: GainMode = GainMode.OFF,
    val transition: Int = 0,
    val ramp: Boolean = false,
    val smartShuffle: Boolean = false,
    val autoResume: Boolean = false,
    val previous: HeadsetAction = HeadsetAction.STANDARD,
    val next: HeadsetAction = HeadsetAction.STANDARD,
    val tap: HeadsetAction = HeadsetAction.STANDARD,
)
internal data class OutputStatus(
    val route: OutputRoute = OutputRoute.SPEAKER,
    val sampleRate: Int = 0, val channels: Int = 0, val bits: Int = 0,
    val source: String? = null, val inputRate: Int = 0, val bitrate: Int = 0, val inputBits: Int = 0,
    val dsp: Boolean = false, val hasGain: Boolean = false,
)

internal object PlaybackStatus {
    val output = MutableStateFlow(OutputStatus())
    @Volatile var audition: String? = null
}

internal fun Context.tuningPreferences() = getSharedPreferences("playback_tuning", Context.MODE_PRIVATE)
internal fun Context.listeningOptions(route: OutputRoute) = with(tuningPreferences()) {
    fun action(key: String) = HeadsetAction.entries.getOrElse(getInt(key, 0)) { HeadsetAction.STANDARD }
    ListeningOptions(
        balance = getInt("balance_$route", 0).coerceIn(-100, 100),
        gain = GainMode.entries.getOrElse(getInt("gain_$route", 0)) { GainMode.OFF },
        transition = getInt("transition", 0).coerceIn(0, 12),
        ramp = getBoolean("ramp", false),
        smartShuffle = getBoolean("smart", false),
        autoResume = getBoolean("resume", false),
        previous = action("previous"), next = action("next"), tap = action("tap"),
    )
}

internal fun Context.updateListening(route: OutputRoute, value: ListeningOptions) {
    tuningPreferences().edit().putInt("balance_$route", value.balance.coerceIn(-100, 100))
        .putInt("gain_$route", value.gain.ordinal).putInt("transition", value.transition.coerceIn(0, 12))
        .putBoolean("ramp", value.ramp).putBoolean("smart", value.smartShuffle).putBoolean("resume", value.autoResume)
        .putInt("previous", value.previous.ordinal).putInt("next", value.next.ordinal)
        .putInt("tap", value.tap.ordinal).apply()
}

internal fun audioRoute(type: Int) = when (type) {
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID -> OutputRoute.BLUETOOTH
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL,
    AudioDeviceInfo.TYPE_USB_ACCESSORY -> OutputRoute.WIRED
    else -> OutputRoute.SPEAKER
}

internal fun encodingDepth(encoding: Int) = when (encoding) {
    AudioFormat.ENCODING_PCM_8BIT -> 8
    AudioFormat.ENCODING_PCM_16BIT -> 16
    AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
    AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 32
    else -> 0
}

// Keep an album gain paired with its own peak. Never infer a level from average bitrate.
internal fun replayFactor(tags: Map<String, String>, mode: GainMode): Float? {
    if (mode == GainMode.OFF) return null
    val normalized = tags.mapKeys { it.key.uppercase().filter(Char::isLetterOrDigit) }
    fun value(key: String) = normalized[key]?.trim()?.uppercase()?.removeSuffix("DB")
        ?.trimEnd()?.toFloatOrNull()?.takeIf(Float::isFinite)
    val prefix = if (mode == GainMode.ALBUM && value("REPLAYGAINALBUMGAIN") != null) "REPLAYGAINALBUM" else "REPLAYGAINTRACK"
    val db = value(prefix + "GAIN")?.coerceIn(-40f, 12f) ?: return null
    val factor = 10f.pow(db / 20f)
    val peak = value(prefix + "PEAK")?.takeIf { it > 0f } ?: return factor
    return minOf(factor, 1f / peak)
}

internal suspend fun readGainTags(context: Context, uri: Uri?): Map<String, String> = withContext(Dispatchers.IO) {
    if (uri?.scheme != "content") return@withContext emptyMap()
    try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
            TagLib.getMetadata(fd.detachFd(), false)?.propertyMap?.mapValues { it.value.firstOrNull().orEmpty() }
        }.orEmpty()
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (_: Exception) { emptyMap() }
    catch (_: LinkageError) { emptyMap() }
}

internal fun useGapless(first: String, next: String, firstGroup: String?, nextGroup: String?): Boolean =
    if (!firstGroup.isNullOrEmpty() && !nextGroup.isNullOrEmpty()) firstGroup == nextGroup
    else first.isNotBlank() && first == next

private data class ArtistBucket(val label: String, val tracks: List<Int>, val tie: Int, var used: Int = 0) {
    val remaining get() = tracks.size - used
}

// An artist is taken out of rotation for one entry where possible. Starting at
// the selected item makes the first shuffled pass include every other item.
internal fun diverseShuffle(labels: List<String>, current: Int, seed: Long): IntArray {
    if (labels.size < 2) return IntArray(labels.size) { it }
    val start = current.coerceIn(labels.indices)
    val rng = Random(seed)
    val groups = labels.indices.filter { it != start }.shuffled(rng).groupBy { labels[it] }
    val available = java.util.PriorityQueue(compareByDescending<ArtistBucket> { it.remaining }.thenBy { it.tie })
    groups.forEach { (label, tracks) -> available.add(ArtistBucket(label, tracks, rng.nextInt())) }
    val order = IntArray(labels.size)
    order[0] = start
    for (i in 1 until order.size) {
        val first = available.remove()
        val selected = if (first.label == labels[order[i - 1]] && available.isNotEmpty())
            available.remove().also { available.add(first) } else first
        order[i] = selected.tracks[selected.used++]
        if (selected.remaining > 0) available.add(selected.copy(tie = rng.nextInt()))
    }
    return order
}

/** PCM gain before the spectrum tap. An unmodified stream takes the bulk-copy path. */
@OptIn(UnstableApi::class)
internal class MixProcessor : BaseAudioProcessor() {
    @Volatile var gain = 1f
    @Volatile var balance = 0
    @Volatile var pcm = false
    @Volatile var track: AudioTrack? = null
    override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        pcm = input.encoding == C.ENCODING_PCM_16BIT || input.encoding == C.ENCODING_PCM_FLOAT
        return if (pcm) input else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun queueInput(input: ByteBuffer) {
        // Media3 polls the first processor with EMPTY_BUFFER while draining. Before
        // allocation replaceOutputBuffer(0) returns that same buffer, which cannot
        // be passed to its own put(). A drain must also leave pending output intact.
        if (!input.hasRemaining()) return
        val level = gain
        val pan = balance / 100f
        val out = replaceOutputBuffer(input.remaining()).order(ByteOrder.nativeOrder())
        if (level == 1f && pan == 0f) out.put(input) else {
            input.order(ByteOrder.nativeOrder())
            val channels = inputAudioFormat.channelCount
            val floating = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
            val left = level * (1f - pan.coerceAtLeast(0f))
            val right = level * (1f + pan.coerceAtMost(0f))
            var channel = 0
            while (input.hasRemaining()) {
                val factor = if (channels < 2) level else when (channel) { 0 -> left; 1 -> right; else -> level }
                if (floating) out.putFloat((input.float * factor).coerceIn(-1f, 1f))
                else out.putShort((input.short * factor).roundToInt().coerceIn(-32768, 32767).toShort())
                if (++channel == channels) channel = 0
            }
        }
        out.flip()
    }

    override fun onReset() {
        pcm = false
    }

    // The platform envelope never modifies user's persisted volume or competes with ducking.
    fun shape(ms: Long, fadeIn: Boolean): VolumeShaper? = runCatching {
        val values = if (fadeIn) floatArrayOf(0f, .707f, 1f) else floatArrayOf(1f, .707f, 0f)
        val config = VolumeShaper.Configuration.Builder().setDuration(ms.coerceAtLeast(1))
            .setCurve(floatArrayOf(0f, .5f, 1f), values).build()
        track?.createVolumeShaper(config)?.also { it.apply(VolumeShaper.Operation.PLAY) }
    }.getOrNull()
}
