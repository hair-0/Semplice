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
