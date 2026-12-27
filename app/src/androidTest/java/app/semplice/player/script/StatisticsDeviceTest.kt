package app.semplice.player.script

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class StatisticsDeviceTest {
    @Test fun completeRollupsBeyondLegacyLimitAndLocalMidnight() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.parse("2024-03-01")
        val ms = today.atStartOfDay(zone).toInstant().toEpochMilli()
        try {
            db.withTransaction {
                // Generate >5k distinct rows entirely inside a disposable in-memory database.
                val sql = db.openHelper.writableDatabase
                val sequence = "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i+1 FROM n WHERE i<5100) "
                sql.execSQL(sequence + """INSERT INTO listening_days(roundId, day, mediaId, title, artist, album, elapsed, plays)
                    SELECT 'round'||i, ?, 'track'||i, 'Same title', 'artist', 'album', 60000, 1 FROM n""",
                    arrayOf(today.toEpochDay()))
                sql.execSQL(sequence + """INSERT INTO ai_usage(id, at, task, provider, model, elapsed, failure, input, output, cached, audioMs, cost)
                    SELECT 'call'||i, ?, 'metadata', 'provider', 'model', 120, NULL, 123, 45, NULL, 0, 0.0 FROM n""",
                    arrayOf(ms))
                db.aiRecords().log(AiUsage("prior", ms - 1, "cover", "provider", "other", 80,
                    "failure", null, null, null, 0, null))
            }
            suspend fun run(kind: String, mode: String, metric: String, days: Int) = statisticsSummary(db, buildJsonObject {
                put("kind", kind); put("mode", mode); put("metric", metric); put("days", days)
            }, zone, today)
            val music = run("listening", "title", "plays", 7)
            assertEquals(5101L, music.num("tracks"))
            assertEquals(5101L, music.getValue("total").jsonObject.num("plays"))
            assertEquals(50, music.array("rows").size)
            assertEquals(5101L, music.array("calendar").last().jsonObject.num("plays"))
            assertEquals(5096.0, music["other"]!!.jsonPrimitive.double, 0.0)
            suspend fun page(offset: Int, metric: String = "plays", mode: String = "title") = statisticsSummary(db,
                buildJsonObject {
                    put("kind", "listening"); put("mode", mode); put("metric", metric)
                    put("days", 7); put("offset", offset)
                }, zone, today)
            fun ids(report: JsonObject) = report.array("rows").map { it.jsonObject.str("id") }
            val all = (0..5100).map { "track" + it }.sorted()
            assertEquals(all.take(50), ids(music))
            val next = page(50)
            assertEquals(all.subList(50, 100), ids(next))
            assertEquals(music["shares"], next["shares"])
            assertEquals(music["other"], next["other"])
            assertTrue(next.getValue("more").jsonPrimitive.boolean)
            val end = page(5100)
            assertEquals(all.takeLast(1), ids(end))
            assertFalse(end.getValue("more").jsonPrimitive.boolean)
            val dates = page(0, mode = "date")
            assertEquals(7, dates.array("rows").size)
            assertEquals(1, dates.array("shares").size)
            assertEquals(0.0, dates["other"]!!.jsonPrimitive.double, 0.0)
            // Ranking by plays must sort the complete set before the SQL page limit.
            db.listening().save(ListeningDay("round5100", today.toEpochDay(), "track5100", "New", "artist", "album", 123, 5))
            assertEquals("track5100", ids(page(0)).first())
            assertFalse(ids(page(0, "durationMs")).contains("track5100"))
            val day = run("ai", "model", "calls", 1).getValue("total").jsonObject
            assertEquals(5101L, day.num("calls"))
            assertEquals(0L, day.num("unknown"))
            val week = run("ai", "task", "tokens", 7)
            val total = week.getValue("total").jsonObject
            assertEquals(1L, total.num("unknown"))
            assertEquals(5102L, total.num("calls"))
            assertEquals(1L, total.num("failures"))
            assertEquals(5101L * 168, total.num("tokens"))
            assertEquals("2024-02-29", week.array("timeline")[5].jsonObject.str("label"))
            assertEquals(1L, week.array("timeline")[5].jsonObject.num("calls"))
        } finally { db.close() }
    }
}
