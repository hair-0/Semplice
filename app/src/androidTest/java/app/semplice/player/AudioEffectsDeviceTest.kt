package app.semplice.player

import android.content.Context
import android.content.ContextWrapper
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.Equalizer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.playback.EffectSettings
import app.semplice.player.playback.GainMode
import app.semplice.player.playback.ListeningOptions
import app.semplice.player.playback.OutputRoute
import app.semplice.player.playback.RouteSettings
import app.semplice.player.playback.SessionAudioEffects
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioEffectsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "qa-eq-" + UUID.randomUUID()
    private val stores = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val isolated = object : ContextWrapper(context) {
        override fun getSharedPreferences(name: String, mode: Int) =
            context.getSharedPreferences("$file-$name".also { stores.add(it) }, mode)
    }

    private fun clean() = stores.forEach { context.deleteSharedPreferences(it) }

    @Test fun changingCurrentAudioRouteDoesNotMixBackupProfiles() = runBlocking(Dispatchers.Main) {
        try {
            val effects = SessionAudioEffects(isolated)
            val settings = EffectSettings(true, 100, listening = ListeningOptions(balance = 15, transition = 5),
                wired = RouteSettings(bass = 75, gain = GainMode.ALBUM), bluetooth = RouteSettings(balance = -40))
            effects.route(OutputRoute.BLUETOOTH)
            effects.restoreSettings(settings)
            for (route in OutputRoute.entries) {
                effects.route(route)
                assertEquals(settings, effects.snapshot())
            }
        } finally { clean() }
    }

    @Test fun detachedSettingsRoundTripAndRejectInvalidGainWithoutChanges() = runBlocking(Dispatchers.Main) {
        try {
            val effects = SessionAudioEffects(isolated)
            val profile = EffectSettings(true, 250, null, mapOf(60_000 to 200, 3_600_000 to -350))
            effects.restoreSettings(profile)
            assertEquals(profile, SessionAudioEffects(isolated).snapshot())
            assertTrue(effects.state.value.bands.isEmpty())
            assertTrue(runCatching { effects.restoreSettings(profile.copy(bass = 1200)) }.isFailure)
            assertEquals(profile, effects.snapshot())
            effects.reset()
            assertEquals(EffectSettings(), effects.snapshot())
        } finally { clean() }
    }

    @Test fun attachedHardwareRestoresManualCurveOnNewSession() = runBlocking(Dispatchers.Main) {
        val effects = SessionAudioEffects(isolated)
        fun track() = AudioTrack.Builder().setAudioFormat(AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(44100)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(16384).setTransferMode(AudioTrack.MODE_STATIC).build()
        val first = track()
        try {
            effects.attach(first.audioSessionId)
            val hardware = effects.state.value
            assumeTrue("No controllable hardware equalizer on this output", hardware.canEdit && hardware.bands.isNotEmpty())
            effects.toggle(true)
            assertTrue(effects.state.value.enabled)
            hardware.presets.firstOrNull()?.let {
                effects.preset(it)
                assertEquals(it.name, effects.state.value.presetName)
            }
            val band = effects.state.value.bands.first()
            val gain = if (band.level == hardware.maximum) hardware.minimum else hardware.maximum
            effects.band(0, gain)
            val actual = effects.state.value.bands.first().level
            assertNotEquals(band.level, actual)
            assertNull(effects.state.value.presetName)
            val saved = effects.snapshot()
            val other = runCatching { Equalizer(10, first.audioSessionId) }.getOrNull()
            if (other != null) {
                try {
                    if (other.hasControl()) {
                        withTimeout(5000) { effects.state.first { !it.canEdit } }
                        other.setBandLevel(0, 0)
                        effects.band(0, 0)
                        assertEquals(saved, effects.snapshot())
                    }
                } finally { other.release() }
                withTimeout(5000) { effects.state.first { it.canEdit } }
                assertEquals(actual, effects.state.value.bands.first().level)
            }
            effects.attach(0)
            assertTrue(effects.state.value.bands.isEmpty())
            val second = track()
            try {
                effects.attach(second.audioSessionId)
                assertTrue(effects.state.value.enabled)
                assertEquals(actual, effects.state.value.bands.first().level)
                effects.reset()
                assertFalse(effects.state.value.enabled)
                assertTrue(effects.state.value.bands.all { it.level == 0 })
            } finally { effects.attach(0); second.release() }
        } finally {
            effects.attach(0)
            first.release()
            clean()
        }
    }
}
