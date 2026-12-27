package app.semplice.player

import app.semplice.player.data.DailyMix
import app.semplice.player.data.InsightOptions
import app.semplice.player.data.MixPick
import app.semplice.player.data.MixReason
import app.semplice.player.data.cachedDailyMix
import app.semplice.player.data.listeningHours
import app.semplice.player.design.reportDetails
import app.semplice.player.design.validReportRange
import app.semplice.player.script.statPeriod
import app.semplice.player.script.str
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class InsightsTest {
    @Test fun invalidSettingsNeverImplyOptInOrBreakTheOtherSwitch() {
        assertEquals(InsightOptions(), InsightOptions.read(emptyMap<String, Any>()))
        for (wrong in listOf(1, 1L, "true", "1", setOf("true"))) {
            assertEquals(InsightOptions(hourly = true), InsightOptions.read(mapOf("hours" to true, "mix" to wrong)))
            assertEquals(InsightOptions(dailyMix = true), InsightOptions.read(mapOf("mix" to true, "hours" to wrong)))
        }
    }

    @Test fun malformedOrMismatchedDailyMixIsRebuiltFromLocalSongs() {
        val pick = MixPick("local", MixReason.FAVORITE)
        fun record(vararg picks: MixPick) = Json.encodeToString(DailyMix(52, false, picks.toList()))
        val saved = record(pick)
        assertEquals(listOf(pick), cachedDailyMix(saved, 52, false))
        assertNull(cachedDailyMix(saved, 53, false))
        assertNull(cachedDailyMix(saved, 52, true))
        for (invalid in listOf(null, 72, "bad", "x".repeat(262_145), record(), record(pick, pick),
                record(pick.copy(id = " ")), record(pick.copy(id = "plugin:other")),
                record(pick.copy(reason = MixReason.RETURN)))) {
            assertNull(cachedDailyMix(invalid, 52, false))
        }
    }

    @Test fun midnightAndDaylightSavingDoNotInventOrLoseMinutes() {
        fun sample(start: String, end: String, zone: String) = listeningHours(
            Instant.parse(start).toEpochMilli(), Instant.parse(end).toEpochMilli(), ZoneId.of(zone))
        val overnight = sample("2024-02-29T15:59:58Z", "2024-02-29T16:00:03Z", "Asia/Shanghai")
        assertEquals(listOf(23, 0), overnight.map { it.hour })
        assertEquals(listOf(2000L, 3000L), overnight.map { it.elapsed })
        assertEquals(1L, overnight.last().day - overnight.first().day)
        val spring = sample("2024-03-10T06:30:00Z", "2024-03-10T08:00:00Z", "America/New_York")
        assertEquals(listOf(1, 3), spring.map { it.hour })
        assertEquals(90 * 60_000L, spring.sumOf { it.elapsed })
        val fall = sample("2024-11-03T05:30:00Z", "2024-11-03T07:15:00Z", "America/New_York")
        assertEquals(listOf(1, 1, 2), fall.map { it.hour })
        assertEquals(105 * 60_000L, fall.sumOf { it.elapsed })
    }

    @Test fun halfHourTimeChangesAdvanceDirectlyToTheNextBoundary() {
        val zone = ZoneId.of("Australia/Lord_Howe")
        fun sample(start: String, end: String) = listeningHours(
            Instant.parse(start).toEpochMilli(), Instant.parse(end).toEpochMilli(), zone)
        val fall = sample("2024-04-06T14:55:00Z", "2024-04-06T15:40:00Z")
        assertEquals(listOf(1, 1, 2), fall.map { it.hour })
        assertEquals(listOf(5L, 30L, 10L), fall.map { it.elapsed / 60_000 })
        val spring = sample("2024-10-05T15:20:00Z", "2024-10-05T16:10:00Z")
        assertEquals(listOf(1, 2, 3), spring.map { it.hour })
        assertEquals(listOf(10L, 30L, 10L), spring.map { it.elapsed / 60_000 })
        assertTrue(listeningHours(Long.MIN_VALUE, Long.MAX_VALUE, zone).isEmpty())
        assertTrue(listeningHours(100L, 99L, zone).isEmpty())
    }

    @Test fun comparisonsBoundCustomRangeAndLeapDay() {
        val today = LocalDate.parse("2024-02-29")
        fun period(kind: String, from: String = "", to: String = "") = statPeriod(buildJsonObject {
            put("period", kind); put("from", from); put("to", to)
        }, today)
        assertEquals("2024-02-26", period("week").first.toString())
        assertEquals("2024-02-19", period("week").previous?.start.toString())
        assertEquals("2024-02-22", period("week").previous?.endInclusive.toString())
        assertEquals("2023-02-28", period("month").yearAgo?.endInclusive.toString())
        assertEquals("2024-01-29", period("month").previous?.endInclusive.toString())
        assertEquals("2024-02-27", period("custom", "2024-02-28", "2024-02-29").previous?.endInclusive.toString())
        assertTrue(runCatching { period("custom", "2024-02-01", "2024-03-01") }.isFailure)
        assertTrue(runCatching { period("custom", "2022-02-01", "2024-02-01") }.isFailure)
        assertTrue(runCatching { period("custom", "2024-02-02", "2024-02-01") }.isFailure)
    }

    @Test fun reportControlsRejectMalformedOrImpossibleDates() {
        fun valid(from: String, to: String, params: JsonElement = buildJsonObject {}) = buildJsonObject {
            put("today", "2024-03-03")
            put("from", from)
            put("to", to)
            put("params", params)
        }.validReportRange()
        assertTrue(valid("1970-01-01", "2024-03-03"))
        assertTrue(valid("2024-02-29", "2024-02-29"))
        assertFalse(valid("2023-02-29", "2024-01-01"))
        assertFalse(valid("1969-05-01", "2024-02-29"))
        assertFalse(valid("2024-03-01", "2024-02-29"))
        assertFalse(valid("2024-02-29", "2024-03-04"))
        assertFalse(valid("2024-02-29", "2024-03-03", JsonNull))
    }

    @Test fun monthlyBreakdownMatchesPartialMonthsAndCalendarDatesStayIndependent() {
        val page = buildJsonObject {
            putJsonObject("report") {
                put("from", "2023-11-18")
                put("to", "2024-04-09")
                put("today", "2024-05-11")
                putJsonObject("details") { put("by", "plays") }
            }
        }
        val first = requireNotNull(reportDetails(page, "2023-11"))
        assertEquals("2023-11-18", first.str("from"))
        assertEquals("2023-11-30", first.str("to"))
        assertEquals("plays", first.str("by"))
        assertEquals("2024-02-29", reportDetails(page, "2024-02")?.str("to"))
        assertEquals("2024-04-09", reportDetails(page, "2024-04")?.str("to"))
        assertNull(reportDetails(page, "2024-05"))
        assertNull(reportDetails(page, "2023-10"))
        val calendar = requireNotNull(reportDetails(page, "2024-05-10"))
        assertEquals("2024-05-10", calendar.str("from"))
        assertEquals(calendar.str("from"), calendar.str("to"))
    }

    @Test fun zoomingIntoAMonthNeverRequestsFutureDays() {
        val page = buildJsonObject {
            putJsonObject("report") {
                put("today", "2024-03-03")
                put("from", "2023-01-01")
                put("to", "2024-03-03")
                putJsonObject("details") { put("mode", "title") }
            }
        }
        assertEquals("2024-03-03", reportDetails(page, "2024-03")?.str("to"))
        assertEquals("2024-02-29", reportDetails(page, "2024-02")?.str("to"))
        assertNull(reportDetails(page, "2024-04-01"))
        assertNull(reportDetails(page, "2023-02-29"))
    }
}
