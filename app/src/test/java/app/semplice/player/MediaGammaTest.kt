package app.semplice.player

import app.semplice.player.data.CoverPresentation
import app.semplice.player.data.VisualStyle
import app.semplice.player.downloads.*
import app.semplice.player.playback.*
import app.semplice.player.plugins.approvedArtwork
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class MediaGammaTest {
    @Test fun playbackVolumeIsFiniteAndWithinPlayerRange() {
        for (value in listOf(null, "0.3", Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(1f, restoredPlayerVolume(value), 0f)
        }
        assertEquals(0f, restoredPlayerVolume(-1f), 0f)
        assertEquals(0f, restoredPlayerVolume(0f), 0f)
        assertEquals(.25f, restoredPlayerVolume(.25f), 0f)
        assertEquals(1f, restoredPlayerVolume(1.5f), 0f)
    }

    private val fft = SpectrumAnalyzer()
    private fun tone(hz: Int, volume: Float = 1f) =
        FloatArray(FFT_SIZE) { volume * sin(it * 2 * PI * hz / 48000).toFloat() }

    @Test fun spectraFollowFrequencyAndLoudnessWithoutNoiseOnSilence() {
        val silent = fft.analyze(FloatArray(FFT_SIZE), 48000)
        assertEquals(32, silent.size)
        assertTrue(silent.all { it == 0f })
        val peaks = listOf(100, 1000, 8000).map { hz ->
            val full = fft.analyze(tone(hz), 48000)
            val soft = fft.analyze(tone(hz, .1f), 48000)
            assertTrue(full.all { it in 0f..1f })
            assertTrue(full.max() > soft.max() + .2f)
            full.indices.maxBy { full[it] }
        }
        assertTrue(peaks[0] < peaks[1] && peaks[1] < peaks[2])
    }

    @Test fun pcmReaderWaitsForFullWindowAndDecodesStereoAndFloat() {
        val reader = SpectrumCapture()
        val mono = tone(1000)
        val stereo = ByteBuffer.allocate(FFT_SIZE * 4).order(ByteOrder.LITTLE_ENDIAN)
        mono.forEach { sample -> repeat(2) { stereo.putShort((sample * 32767).toInt().toShort()) } }
        stereo.flip()
        stereo.limit(stereo.capacity() / 2)
        reader.read(stereo, 48000, 2, false)
        assertNull(reader.poll(fft))
        stereo.limit(stereo.capacity())
        reader.read(stereo, 48000, 2, false)
        val frames = checkNotNull(reader.poll(fft))
        assertArrayEquals(fft.analyze(mono, 48000), frames, .02f)
        assertNull(reader.poll(fft))
        val floats = ByteBuffer.allocate(FFT_SIZE * 4).order(ByteOrder.LITTLE_ENDIAN)
        mono.forEach { floats.putFloat(it) }
        floats.flip()
        reader.read(floats, 44100, 1, true)
        assertArrayEquals(fft.analyze(mono, 44100), checkNotNull(reader.poll(fft)), .001f)
    }

    @Test fun visualModeRestoresFromSettingsIncludingPreGammaData() {
        assertEquals(CoverPresentation.STATIC, Json.decodeFromString<VisualStyle>("{}").coverPresentation)
        for (mode in CoverPresentation.entries) {
            val value = Json.encodeToString(VisualStyle(coverPresentation = mode))
            assertEquals(mode, Json.decodeFromString<VisualStyle>(value).coverPresentation)
        }
    }

    @Test fun publicationSurvivesMissingUrlsAndOnlyVerifiedEmbedsCountAsSuccess() {
        val youtube = DownloadTask("plugin:youtube", "aqz-KE-bpKQ:aqz-KE-bpKQ", "Title", "Artist", "", "audio/mp4",
            "work-id", updatedAt = 1L)
        val bili = youtube.copy(sourceId = "plugin:bilibili", trackId = "BV1xx411c7mD:123",
            artwork = "http://i0.hdslb.com/a.jpg")
        for (task in listOf(youtube, bili)) {
            val pending = task.publication("local")
            assertEquals(CoverStatus.PENDING, pending.coverStatus)
            assertEquals("work-id", pending.coverToken)
            val done = task.publication("local", verified = true)
            assertEquals(CoverStatus.EMBEDDED, done.coverStatus)
            assertNull(done.coverToken)
            val off = task.copy(sourceCover = false).publication("local", verified = true)
            assertEquals(CoverStatus.DISABLED, off.coverStatus)
            assertNull(off.coverUrl)
            assertNull(off.coverToken)
        }
        assertEquals("https://i0.hdslb.com/a.jpg", bili.publication("local").coverUrl)
        assertEquals(CoverStatus.DISABLED, youtube.copy(trackId = "bad").publication("local").coverStatus)
    }

    @Test fun onlyImageCdnsCanBeContacted() {
        assertNotNull(approvedArtwork("//i2.hdslb.com/cover.jpg"))
        assertNotNull(approvedArtwork("https://i.ytimg.com/vi/aqz-KE-bpKQ/hqdefault.jpg"))
        listOf("https://i.ytimg.com.invalid/x", "https://user@i.ytimg.com/x", "https://hdslb.com.invalid/x",
            "https://i0.hdslb.com:444/x", "file:///sdcard/picture.jpg", "http://i.ytimg.com/x").forEach {
            assertNull(approvedArtwork(it))
        }
    }
}
