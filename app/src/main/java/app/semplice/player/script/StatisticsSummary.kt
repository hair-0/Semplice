package app.semplice.player.script

import androidx.room.withTransaction
import app.semplice.player.data.SempliceDatabase
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*

/** Only totals and a page of labels cross the bridge. Unknown fees are never silently counted as free. */
internal data class StatBucket(
    var durationMs: Long = 0,
    var plays: Long = 0,
    var calls: Long = 0,
    var failures: Long = 0,
    var tokens: Long = 0,
    var cost: Double = 0.0,
    var unknown: Long = 0,
) {
    fun add(other: StatBucket) {
        durationMs += other.durationMs
        plays += other.plays
        calls += other.calls
        failures += other.failures
        tokens += other.tokens
        cost += other.cost
        unknown += other.unknown
    }

    fun value(metric: String) = when (metric) {
        "plays" -> plays.toDouble()
        "durationMs" -> durationMs.toDouble()
        "tokens" -> tokens.toDouble()
        "cost" -> cost
        else -> calls.toDouble()
    }

    fun json(label: String = "", id: String? = null) = buildJsonObject {
        if (label.isNotEmpty()) put("label", label.take(320))
        id?.let { put("id", it.take(1024)) }
        put("durationMs", durationMs)
        put("plays", plays)
        put("calls", calls)
        put("failures", failures)
        put("tokens", tokens)
        put("cost", cost)
        put("unknown", unknown)
    }
}

private data class Group(val label: String, val bucket: StatBucket, val id: String? = null)

internal fun timeSeries(data: Map<LocalDate, StatBucket>, first: LocalDate, today: LocalDate,
                        monthly: Boolean): JsonArray {
    val start = if (monthly) data.keys.minOrNull()?.coerceAtLeast(first) ?: today else first
    return buildJsonArray {
        if (monthly) {
            val months = sortedMapOf<YearMonth, StatBucket>()
            data.forEach { (date, bucket) ->
                if (date in start..today) months.getOrPut(YearMonth.from(date), ::StatBucket).add(bucket)
            }
            val initial = YearMonth.from(start)
            for (n in 0..ChronoUnit.MONTHS.between(initial, YearMonth.from(today))) {
                val month = initial.plusMonths(n)
                add((months[month] ?: StatBucket()).json(month.toString()))
            }
        } else {
            for (day in first.toEpochDay()..today.toEpochDay()) {
                val date = LocalDate.ofEpochDay(day)
                add((data[date] ?: StatBucket()).json(date.toString()))
            }
        }
    }
}

internal suspend fun statisticsSummary(db: SempliceDatabase, input: JsonObject,
                                       zone: ZoneId = ZoneId.systemDefault(),
                                       today: LocalDate = LocalDate.now(zone)): JsonObject {
    val listening = input.str("kind") == "listening"
    require(listening || input.str("kind") == "ai")
    val days = input.num("days")
    require(days in setOf(0L, 1L, 7L, 30L))
    val mode = input.str("mode")
    val metric = input.str("metric")
    if (listening) {
        require(mode in setOf("artist", "album", "title", "date") && metric in setOf("durationMs", "plays"))
    } else {
        require(mode in setOf("model", "task") && metric in setOf("calls", "tokens", "cost"))
    }
    val offset = input.num("offset").coerceIn(0, 1_000_000).toInt()
    val first = if (days == 0L) LocalDate.ofEpochDay(0) else today.minusDays(days - 1)
    val heatStart = today.minusYears(1).plusDays(1)
    val since = minOf(first, heatStart)
    val daily = sortedMapOf<LocalDate, StatBucket>()
    val total = StatBucket()
    var tracks = 0L
    val groups = db.withTransaction {
        if (listening) {
            val dao = db.listening()
            val through = today.toEpochDay()
            for (row in dao.daily(since.toEpochDay(), through).first()) {
                val date = LocalDate.ofEpochDay(row.label.toLong())
                val day = StatBucket(row.elapsed, row.plays.toLong())
                daily[date] = day
                if (date >= first) total.add(day)
            }
            tracks = dao.trackCount(first.toEpochDay(), through)
            // The trend tab uses artist shares and lists its dates separately.
            val by = if (mode == "date") "artist" else mode
            dao.rankings(first.toEpochDay(), by, through).first().map {
                Group(it.label, StatBucket(it.elapsed, it.plays.toLong()), it.sampleTrackId.takeIf { mode == "title" })
            }
        } else {
            val start = since.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            var cursor = start - 1
            var last = ""
            val grouped = mutableMapOf<String, StatBucket>()
            while (true) {
                currentCoroutineContext().ensureActive()
                val page = db.aiRecords().usageWindow(start, end, cursor, last)
                for (row in page) {
                    val date = java.time.Instant.ofEpochMilli(row.at).atZone(zone).toLocalDate()
                    val price = row.cost?.takeIf { it.isFinite() && it >= 0 }
                    val bucket = StatBucket(durationMs = row.elapsed, calls = 1,
                        failures = if (row.failure != null) 1 else 0,
                        tokens = (row.input ?: 0) + (row.output ?: 0),
                        cost = price ?: 0.0, unknown = if (price == null) 1 else 0)
                    daily.getOrPut(date, ::StatBucket).add(bucket)
                    if (date >= first) {
                        total.add(bucket)
                        val key = if (mode == "model") row.model else row.task
                        grouped.getOrPut(key, ::StatBucket).add(bucket)
                    }
                }
                if (page.size < 512) break
                cursor = page.last().at
                last = page.last().id
            }
            grouped.map { Group(it.key, it.value) }
        }
    }.sortedWith(compareByDescending<Group> { it.bucket.value(metric) }.thenBy { it.label })
    val timeline = timeSeries(daily, first, today, days == 0L)
    val rows = if (mode == "date") timeline.reversed() else groups.drop(offset).take(50).map {
        it.bucket.json(it.label, it.id)
    }
    return buildJsonObject {
        put("total", total.json())
        put("tracks", tracks)
        put("timeline", timeline)
        put("calendar", timeSeries(daily, heatStart, today, false))
        put("rows", JsonArray(if (mode == "date") rows.drop(offset).take(50) else rows))
        put("more", offset + 50 < if (mode == "date") timeline.size else groups.size)
        put("shares", JsonArray(groups.take(5).map { it.bucket.json(it.label) }))
        put("other", groups.asSequence().drop(5).sumOf { it.bucket.value(metric) })
    }
}
