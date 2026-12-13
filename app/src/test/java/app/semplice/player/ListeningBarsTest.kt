package app.semplice.player

import app.semplice.player.data.ListeningTotal
import app.semplice.player.data.listeningBars
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ListeningBarsTest {
    private val today = LocalDate.of(2024, 3, 2)
    private fun at(date: String, ms: Long, count: Int) =
        ListeningTotal(LocalDate.parse(date).toEpochDay().toString(), ms, count)

    @Test fun dailyIncludesEmptyDatesAndHonorsWindowBoundaries() {
        val entries = listOf(at("2024-02-24", 2000, 2), at("2024-02-25", 3000, 1), at("2024-03-02", 500, 3),
            at("2024-03-03", 1000, 1))
        val week = listeningBars(entries, today, 7)
        assertEquals(7, week.size)
        assertEquals(3000L, week.first().value(false))
        assertEquals(3L, week.last().value(true))
        assertEquals(0L, week[4].elapsed)
        assertEquals(3500L, week.sumOf { it.elapsed })
        assertEquals(30, listeningBars(entries, today, 30).size)
        assertEquals(500L, listeningBars(entries, today, 1).single().elapsed)
        assertTrue(listeningBars(emptyList(), today, 30).isEmpty())
    }

    @Test fun allHistoryUsesCalendarMonthsWithLeapDayAndCurrentPartialMonth() {
        val bars = listeningBars(listOf(at("2023-12-12", 15, 1), at("2024-02-01", 50, 1),
            at("2024-02-29", 55, 2), at("2024-03-01", 20, 1)), today, 0)
        assertEquals(4, bars.size)
        assertEquals(0L, bars[1].elapsed)
        assertEquals(105L, bars[2].elapsed)
        assertEquals(3L, bars[2].plays)
        assertEquals(LocalDate.of(2024, 2, 29).toEpochDay(), bars[2].through)
        assertEquals(today.toEpochDay(), bars.last().through)
    }
}
