package app.semplice.player.script

import app.semplice.player.design.chartPoints
import java.time.LocalDate
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class StatisticsSummaryTest {
    @Test fun monthlyAndDailyBucketsCoverLeapDaysAndSilentDays() {
        val today = LocalDate.parse("2024-03-01")
        val leap = today.minusDays(1)
        val data = mapOf(leap to StatBucket(plays = 1), today to StatBucket(plays = 2),
            LocalDate.parse("2023-12-31") to StatBucket(plays = 4))
        val daily = timeSeries(data, today.minusYears(1).plusDays(1), today, false)
        assertEquals(366, daily.size)
        assertEquals(listOf(0L, 1L, 2L), daily.takeLast(3).map { it.jsonObject.num("plays") })
        val monthly = timeSeries(data, LocalDate.ofEpochDay(0), today, true)
        assertEquals(listOf(4L, 0L, 1L, 2L), monthly.map { it.jsonObject.num("plays") })
    }

    @Test fun chartInputCannotAllocateUnboundedPointsOrNonFiniteGeometry() {
        fun chart(kind: String, value: String, count: Int) = buildJsonObject {
            put("kind", kind)
            putJsonArray("points") {
                repeat(count) { addJsonObject { put("label", "2024-02-29"); put("value", value) } }
            }
        }
        assertEquals(7, chartPoints(chart("bar", "1", 7)).size)
        for (v in listOf("-4", "nan", "Infinity", "123e44"))
            assertTrue(chartPoints(chart("line", v, 1)).isEmpty())
        assertTrue(chartPoints(chart("ring", "2", 9)).isEmpty())
        assertTrue(chartPoints(chart("calendar", "2", 2)).isEmpty())
        assertTrue(chartPoints(chart("calendar", "2", 367)).isEmpty())
        val farFuture = chart("calendar", "2", 2).toString().replace("2024-02-29", "+999999999-12-31")
        assertTrue(chartPoints(Json.parseToJsonElement(farFuture).jsonObject).isEmpty())
        assertTrue(chartPoints(chart("script", "2", 1)).isEmpty())
    }
}
