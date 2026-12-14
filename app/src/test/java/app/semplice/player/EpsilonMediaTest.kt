package app.semplice.player

import app.semplice.player.plugins.*
import app.semplice.player.playback.*
import java.time.ZonedDateTime
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class EpsilonMediaTest {
    @Test fun replayGainTracksTheirOwnPeaksAndHandlesMissingFields() {
        val tags = mapOf("ReplayGain Track Gain" to "-6.02 dB", "replaygain_track_peak" to "0.74",
            "REPLAYGAIN_ALBUM_GAIN" to "+6.02dB", "REPLAYGAIN_ALBUM_PEAK" to "0.8")
        assertNull(replayFactor(tags, GainMode.OFF))
        assertEquals(.5f, replayFactor(tags, GainMode.TRACK)!!, .001f)
        assertEquals(1.25f, replayFactor(tags, GainMode.ALBUM)!!, .001f)
        assertEquals(.5f, replayFactor(tags - "REPLAYGAIN_ALBUM_GAIN", GainMode.ALBUM)!!, .001f)
        assertEquals(2f, replayFactor(mapOf("replaygain_track_gain" to "+6.02 dB"), GainMode.TRACK)!!, .001f)
        assertNull(replayFactor(mapOf("replaygain_track_gain" to "NaN"), GainMode.TRACK))
    }

    @Test fun soundBackupsPreserveEachRouteAndReadOlderProfiles() {
        val curve = Json.decodeFromString<EffectSettings>("""{"enabled":true,"bass":100,"levels":{"60000":150}}""")
        curve.validate()
        assertEquals(100, curve.speaker().bass)
        assertEquals(RouteSettings(), curve.wired)
        val all = curve.copy(listening = ListeningOptions(balance = 5, gain = GainMode.ALBUM, transition = 3),
            wired = RouteSettings(balance = -53, gain = GainMode.TRACK), bluetooth = RouteSettings(bass = 50))
        val restored = Json.decodeFromString<EffectSettings>(Json.encodeToString(all))
        restored.validate()
        assertEquals(all, restored)
        assertThrows(IllegalArgumentException::class.java) { restored.copy(wired = RouteSettings(balance = 101)).validate() }
        assertThrows(IllegalArgumentException::class.java) { restored.copy(listening = ListeningOptions(transition = -1)).validate() }
    }

    @Test fun artistSeparationRespectsTheCurrentTrackAndPlaysEveryItemOnce() {
        val labels = "AAAABBCCDD".map(Char::toString)
        repeat(100) { seed ->
            val selected = seed % labels.size
            val order = diverseShuffle(labels, selected, seed.toLong())
            assertEquals(selected, order.first())
            assertEquals(labels.indices.toList(), order.sorted())
            assertTrue(order.map { labels[it] }.zipWithNext().none { (a, b) -> a == b })
        }
        assertEquals(listOf(0,1,2), diverseShuffle(listOf("A","A","A"), 2, 42).sorted())
        assertTrue(diverseShuffle(emptyList(), 0, 42).isEmpty())
    }

    @Test fun scheduledPlayUsesLocalWallClockAndAdvancesPastDelivery() {
        val alarm = PlaybackAlarm(7, 30, 1, "local", null, "A")
        val monday = ZonedDateTime.parse("2026-12-14T07:30:00+08:00[Asia/Shanghai]")
        assertEquals(monday, alarm.next(monday.minusMinutes(1)))
        assertEquals(monday.plusDays(7), alarm.next(monday))
        assertEquals(monday.plusDays(1), alarm.copy(weekdays = 0).next(monday))
        assertEquals(monday.plusDays(6), alarm.copy(weekdays = 64).next(monday))
        val beforeGap = ZonedDateTime.parse("2026-03-08T00:30:00-05:00[America/New_York]")
        val afterGap = alarm.copy(hour = 2, weekdays = 0).next(beforeGap)
        assertEquals(3, afterGap.hour)
        assertEquals(30, afterGap.minute)
        assertThrows(IllegalArgumentException::class.java) { alarm.copy(hour = 24).next(monday) }
    }
}
