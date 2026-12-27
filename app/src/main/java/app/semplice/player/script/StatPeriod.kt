package app.semplice.player.script

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlinx.serialization.json.JsonObject

internal data class StatPeriod(
    val first: LocalDate,
    val last: LocalDate,
    val previous: ClosedRange<LocalDate>?,
    val yearAgo: ClosedRange<LocalDate>?,
) {
    val since = minOf(first, previous?.start ?: first, yearAgo?.start ?: first)
    val monthly get() = previous == null || ChronoUnit.DAYS.between(first, last) > 92
}

internal fun statPeriod(input: JsonObject, today: LocalDate): StatPeriod {
    val type = input.str("period")
    val last = if (type == "custom") LocalDate.parse(input.str("to")) else today
    val first = when (type) {
        "custom" -> LocalDate.parse(input.str("from"))
        "week" -> last.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        "month" -> last.withDayOfMonth(1)
        "year" -> last.withDayOfYear(1)
        "", "rolling" -> {
            val days = input.num("days")
            if (days == 0L) return StatPeriod(LocalDate.ofEpochDay(0), today, null, null)
            require(days in setOf(1L, 7L, 30L, 90L, 365L))
            today.minusDays(days - 1)
        }
        else -> error("Unknown time period")
    }
    val length = ChronoUnit.DAYS.between(first, last) + 1
    require(first >= LocalDate.ofEpochDay(0) && last <= today && length in 1..366)
    val previous = when (type) {
        "week" -> first.minusWeeks(1)..last.minusWeeks(1)
        "month" -> first.minusMonths(1)..last.minusMonths(1)
        "year" -> first.minusYears(1)..last.minusYears(1)
        else -> first.minusDays(length)..first.minusDays(1)
    }
    val yearAgo = first.minusYears(1)..last.minusYears(1)
    return StatPeriod(first, last, previous, yearAgo.takeUnless { it == previous })
}
