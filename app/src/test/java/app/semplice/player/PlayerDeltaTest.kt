package app.semplice.player

import app.semplice.player.data.CoverPresentation
import app.semplice.player.data.SpectrumStyle
import app.semplice.player.data.VisualStyle
import app.semplice.player.design.stylusAngle
import app.semplice.player.playback.BAND_COUNT
import app.semplice.player.playback.LyricWindowRect
import app.semplice.player.playback.SpectrumEnvelope
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class PlayerDeltaTest {
    @Test fun legacySpectrumBecomesAnAccessoryWithoutDroppingTheTheme() {
        val migrated = Json.decodeFromString<VisualStyle>(
            """{"coverPresentation":"SPECTRUM","coverRadius":25,"roundCover":true,"lyricsScale":140}"""
        ).normalizedCoverStyle()
        assertEquals(CoverPresentation.STATIC, migrated.coverPresentation)
        assertTrue(migrated.spectrumEnabled)
        assertFalse(migrated.vinylSpectrum)
        assertEquals(18, migrated.spectrumOpacity)
        assertEquals(SpectrumStyle.DOTS, migrated.spectrumStyle)
        assertEquals(140, migrated.lyricsScale)
        assertTrue(migrated.playerCoverIsRound)
        assertEquals(25, migrated.playerRadius)
        assertEquals(migrated, migrated.normalizedCoverStyle())
        for (mode in listOf(CoverPresentation.STATIC, CoverPresentation.VINYL)) {
            assertFalse(VisualStyle(coverPresentation = mode).normalizedCoverStyle().spectrumEnabled)
        }
    }

    @Test fun independentSwitchesAndPlayerShapeSurviveSettingsRoundTrip() {
        val original = VisualStyle(roundCover = true, coverRadius = 32)
        val still = original.copy(playerRoundCover = false, playerCoverRadius = 12,
            staticSpectrum = true, spectrumStyle = SpectrumStyle.WAVE, spectrumOpacity = 29)
        val record = still.copy(coverPresentation = CoverPresentation.VINYL)
        assertFalse(record.spectrumEnabled)
        assertTrue(record.roundCover)
        assertEquals(32, record.coverRadius)
        assertEquals(still.spectrumStyle, record.spectrumStyle)
        assertEquals(still.spectrumOpacity, record.spectrumOpacity)
        val restored = Json.decodeFromString<VisualStyle>(Json.encodeToString(record))
        assertEquals(still, restored.copy(coverPresentation = CoverPresentation.STATIC))
        assertFalse(restored.playerCoverIsRound)
        assertEquals(12, restored.playerRadius)
    }

    @Test fun attackAndReleaseBehaveEquallyAt30To120Hz() {
        for (fps in listOf(30, 60, 90, 120)) {
            val envelope = SpectrumEnvelope()
            envelope.submit(FloatArray(BAND_COUNT) { 1f })
            repeat(fps / 10) { envelope.advance(1000f / fps) }
            assertEquals(.892f, envelope.sample(.5f), .002f)
            envelope.submit(null)
            repeat(fps / 10) { envelope.advance(1000f / fps) }
            assertEquals(.512f, envelope.sample(.5f), .002f)
            repeat(fps * 2) { envelope.advance(1000f / fps) }
            assertEquals(0f, envelope.sample(.5f), 0f)
            assertFalse(envelope.moving)
        }
    }

    @Test fun oneFrequencyCreatesALocalCrestWithNoOvershoot() {
        val envelope = SpectrumEnvelope()
        envelope.submit(FloatArray(BAND_COUNT) { if (it == 9) 1f else Float.NaN })
        repeat(30) { envelope.advance(16f) }
        val curve = FloatArray(94) { envelope.sample(it / 93f) }
        assertTrue(curve.all { it in 0f..1f })
        assertEquals(27, curve.indices.maxBy { curve[it] })
        assertTrue(curve[26] > curve[25] && curve[25] > curve[24])
        assertEquals(0f, curve.first(), 0f)
        assertEquals(0f, curve.last(), 0f)
    }

    @Test fun silentOrUnchangedAudioDoesNotRestartTheFrameClock() {
        val envelope = SpectrumEnvelope()
        val silence = FloatArray(BAND_COUNT)
        val note = FloatArray(BAND_COUNT) { .75f }
        repeat(10) {
            envelope.submit(silence)
            assertFalse(envelope.moving)
        }
        envelope.submit(note)
        assertTrue(envelope.moving)
        repeat(40) { envelope.advance(16f) }
        envelope.submit(note)
        assertFalse(envelope.moving)
        envelope.submit(null)
        assertTrue(envelope.moving)
        repeat(100) { envelope.advance(16f) }
        envelope.submit(silence)
        assertFalse(envelope.moving)
    }

    @Test fun stylusTravelsInwardsWithoutTouchingTheLabel() {
        fun radius(degrees: Float): Double {
            val a = Math.toRadians(degrees.toDouble())
            return hypot(.386 + .623 * cos(a), -.382 + .623 * sin(a))
        }
        assertTrue(radius(stylusAngle(0f, 0f)) > .5)
        val groove = (0..50).map { radius(stylusAngle(it / 50f, 1f)) }
        assertTrue(groove.all { it in .275..0.5 })
        assertTrue(groove.zipWithNext().all { (a, b) -> a > b })
    }

    @Test fun openingDesktopControlsPreservesPositionAndStaysInsideScreen() {
        val rect = LyricWindowRect(184, 600, 176, 64)
        assertEquals(LyricWindowRect(90, 550, 270, 114), rect.withMenu(360, 664, 270, 50))
        assertEquals(LyricWindowRect(0, 0, 240, 94), rect.withMenu(240, 94, 270, 50))
        assertEquals(LyricWindowRect(184, 600, 176, 64), rect)
    }
}
