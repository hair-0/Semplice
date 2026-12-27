package app.semplice.player

import app.semplice.player.playback.restoredSleepDeadline
import org.junit.Assert.assertEquals
import org.junit.Test

class SleepTimerTest {
    private val now = 1_800_000L
    private fun restored(end: Any?, boot: Int = 3, oldBoot: Any? = 3) =
        restoredSleepDeadline(mapOf("boot" to oldBoot, "end" to end), boot, now)

    @Test fun onlyCurrentBootDeadlinesAndEndOfTrackAreRestored() {
        for (end in listOf(-1L, now + 1, now + 86_400_000)) {
            assertEquals(end, restored(end))
            assertEquals(0L, restored(end, boot = 4))
            assertEquals(0L, restored(end, boot = -1, oldBoot = -1))
        }
    }

    @Test fun oldOrMalformedTimersDoNotPauseNewPlayback() {
        for (end in listOf(null, "soon", 4, -10L, 0L, now - 1, now, now + 86_400_001, Long.MAX_VALUE)) {
            assertEquals(0L, restored(end))
        }
        assertEquals(0L, restored(now + 1, oldBoot = "3"))
    }
}
