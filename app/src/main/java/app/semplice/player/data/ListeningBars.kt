package app.semplice.player.data

import java.time.LocalDate
import java.time.YearMonth

internal data class ListeningBar(val from: Long, val through: Long, val elapsed: Long = 0L, val plays: Long = 0L) {
    fun value(count: Boolean): Long = if (count) plays else elapsed
}

/** Calendar buckets, not elapsed 24-hour intervals. Keep silent days in the timeline. */
internal fun listeningBars(rows: List<ListeningTotal>, today: LocalDate, days: Int): List<ListeningBar> {
    require(days == 0 || days == 1 || days == 7 || days == 30)
    val end = today.toEpochDay()
    val start = if (days == 0) LocalDate.MIN.toEpochDay() else end - days + 1
    val totals = mutableMapOf<Long, ListeningBar>()
    for (record in rows) {
        val day = record.label.toLongOrNull()?.takeIf { it in start..end } ?: continue
        val date = LocalDate.ofEpochDay(day)
        val first = if (days == 0) date.withDayOfMonth(1).toEpochDay() else day
        val last = if (days == 0) minOf(end, YearMonth.from(date).atEndOfMonth().toEpochDay()) else day
        val current = totals[first] ?: ListeningBar(first, last)
        totals[first] = current.copy(elapsed = current.elapsed + record.elapsed, plays = current.plays + record.plays)
    }
    if (totals.isEmpty()) return emptyList()
    if (days > 0) return (start..end).map { totals[it] ?: ListeningBar(it, it) }
    val first = YearMonth.from(LocalDate.ofEpochDay(totals.keys.min()))
    val current = YearMonth.from(today)
    // A malformed/imported timestamp must not allocate a calendar spanning millennia.
    if (current.year.toLong() - first.year > 150L) return totals.values.sortedBy { it.from }
    return buildList {
        var month = first
        while (month <= current) {
            val from = month.atDay(1).toEpochDay()
            add(totals[from] ?: ListeningBar(from, minOf(end, month.atEndOfMonth().toEpochDay())))
            if (month == current) break
            month = month.plusMonths(1)
        }
    }
}
