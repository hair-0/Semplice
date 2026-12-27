package app.semplice.player

import app.semplice.player.playback.PlaybackAlarm
import app.semplice.player.playback.ScheduledPlayback
import java.time.Instant
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class AlarmScheduleTest {
    private val date = ZonedDateTime.parse("2026-12-28T07:00:00+08:00[Asia/Shanghai]")
    private val at = date.toInstant().toEpochMilli()
    private val once = ScheduledPlayback(PlaybackAlarm(7, 0, 0, "song", null, "Test"), at)
    private val weekly = once.copy(plan = once.plan.copy(weekdays = 1))

    @Test fun rebootOrClockChangeNeverStartsPlaybackOrMovesAnExpiredOneShotToTomorrow() {
        val before = requireNotNull(once.onSignal(null, at - 1))
        assertFalse(before.play)
        assertEquals(once.plan, before.next)
        for (now in listOf(at, at + 1, at + 120_001, at + 86_400_000)) {
            val expired = requireNotNull(once.onSignal(null, now))
            assertNull(expired.next)
            assertFalse(expired.play)
            val repeat = requireNotNull(weekly.onSignal(null, now))
            assertEquals(weekly.plan, repeat.next)
            assertFalse(repeat.play)
        }
    }

    @Test fun onlyTheMatchingAlarmCanPlayWithinTheDeliveryWindow() {
        assertNull(once.onSignal(at + 1, at))
        assertNull(once.onSignal(-1, at))
        assertNull(once.onSignal(at, at - 2001))
        for (delta in listOf(-2_000L, 0L, 120_000L)) {
            val decision = requireNotNull(once.onSignal(at, at + delta))
            assertTrue(decision.play)
            assertNull(decision.next)
        }
        val expired = requireNotNull(once.onSignal(at, at + 120_001))
        assertFalse(expired.play)
        assertNull(expired.next)
    }

    @Test fun earlyOrMissedRepeatAlwaysAdvancesBeyondTheCurrentOccurrence() {
        for (delta in listOf(-1500L, 120_001L)) {
            val decision = requireNotNull(weekly.onSignal(at, at + delta))
            assertEquals(delta < 0, decision.play)
            val after = Instant.ofEpochMilli(decision.afterMs).atZone(date.zone)
            assertEquals(date.plusWeeks(1), requireNotNull(decision.next).next(after))
        }
    }

    @Test fun corruptSchedulesCannotSelectAnUnrelatedPlaybackTarget() {
        val data = mapOf("hour" to 7, "minute" to 0, "days" to 0, "track" to "song", "at" to at, "label" to "Test")
        assertEquals(once, ScheduledPlayback.read(data))
        assertEquals(45L, ScheduledPlayback.read((data - "track") + ("playlist" to 45L))?.plan?.playlistId)
        for (invalid in listOf("hour" to 24, "minute" to 60, "days" to 128, "track" to " ",
                "playlist" to 1L, "at" to 0L, "hour" to "noon")) {
            assertNull(ScheduledPlayback.read(data + invalid))
        }
    }
}
