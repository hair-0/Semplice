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

private const val PAGE_ROWS = 50
private const val SHARE_ROWS = 5
private data class RankingPage(val rows: List<Group>, val shares: List<Group>, val other: Double, val more: Boolean)

internal fun timeSeries(data: Map<LocalDate, StatBucket>, first: LocalDate, today: LocalDate,
                        monthly: Boolean, trimLeading: Boolean = true): JsonArray {
    val start = if (monthly && trimLeading) data.keys.minOrNull()?.coerceAtLeast(first) ?: today else first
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
    val period = statPeriod(input, today)
    val lastDay = period.last
    val mode = input.str("mode")
    val metric = input.str("metric")
    if (listening) {
        require(mode in setOf("artist", "album", "title", "date") && metric in setOf("durationMs", "plays"))
    } else {
        require(mode in setOf("model", "task") && metric in setOf("calls", "tokens", "cost"))
    }
    val offset = input.num("offset").coerceIn(0, 1_000_000).toInt()
    val first = period.first
    val heatStart = today.minusYears(1).plusDays(1)
    val since = minOf(period.since, heatStart)
    val problems = mutableMapOf<String, Int>()
    val hours = LongArray(24)
    val daily = sortedMapOf<LocalDate, StatBucket>()
    val total = StatBucket()
    var tracks = 0L
    val groups = db.withTransaction {
        if (listening) {
            val dao = db.listening()
            val through = lastDay.toEpochDay()
            if (input.str("includeHours") == "true") {
                for (row in db.features().hours(first.toEpochDay(), through)) {
                    if (row.hour in hours.indices) hours[row.hour] += row.elapsed
                }
            }
            for (row in dao.daily(since.toEpochDay(), today.toEpochDay()).first()) {
                val date = LocalDate.ofEpochDay(row.label.toLong())
                val day = StatBucket(row.elapsed, row.plays.toLong())
                daily[date] = day
                if (date in first..lastDay) total.add(day)
            }
            tracks = dao.trackCount(first.toEpochDay(), through)
            // The trend tab uses artist shares and lists its dates separately.
            val by = if (mode == "date") "artist" else mode
            suspend fun ranked(limit: Int, start: Int) = dao.rankings(first.toEpochDay(), by, through,
                plays = metric == "plays", pageSize = limit, pageOffset = start).first().map {
                    Group(it.label, StatBucket(it.elapsed, it.plays.toLong()), it.sampleTrackId.takeIf { mode == "title" })
                }
            val page = if (mode == "date") emptyList() else ranked(PAGE_ROWS + 1, offset)
            // Shares always refer to the full period, even when looking at a later page.
            val shares = if (mode == "date" || offset != 0) ranked(SHARE_ROWS, 0) else page.take(SHARE_ROWS)
            val other = (total.value(metric) - shares.sumOf { it.bucket.value(metric) }).coerceAtLeast(0.0)
            RankingPage(page.take(PAGE_ROWS), shares, other, page.size > PAGE_ROWS)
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
                    if (date in first..lastDay) {
                        total.add(bucket)
                        row.failure?.let { name ->
                            val key = name.takeIf { it.matches(Regex("[A-Z_]{1,48}")) } ?: "OTHER"
                            problems[key] = (problems[key] ?: 0) + 1
                        }
                        val key = if (mode == "model") row.model else row.task
                        grouped.getOrPut(key, ::StatBucket).add(bucket)
                    }
                }
                if (page.size < 512) break
                cursor = page.last().at
                last = page.last().id
            }
            val sorted = grouped.map { Group(it.key, it.value) }
                .sortedWith(compareByDescending<Group> { it.bucket.value(metric) }.thenBy { it.label })
            RankingPage(sorted.drop(offset).take(PAGE_ROWS), sorted.take(SHARE_ROWS),
                sorted.asSequence().drop(SHARE_ROWS).sumOf { it.bucket.value(metric) }, offset + PAGE_ROWS < sorted.size)
        }
    }
    val timeline = timeSeries(daily, first, lastDay, period.monthly, trimLeading = period.previous == null)
    fun comparison(range: ClosedRange<LocalDate>) = buildJsonObject {
        val bucket = StatBucket()
        daily.forEach { (day, value) -> if (day in range) bucket.add(value) }
        put("from", range.start.toString()); put("to", range.endInclusive.toString())
        put("total", bucket.json())
    }
    val daysWithActivity = daily.keys.filter { it in first..lastDay }
    var streak = 0
    var longest = 0
    var prev: LocalDate? = null
    for (day in daysWithActivity) {
        streak = if (prev?.plusDays(1) == day) streak + 1 else 1
        longest = maxOf(streak, longest)
        prev = day
    }
    val rows = if (mode == "date") timeline.asReversed().drop(offset).take(PAGE_ROWS) else groups.rows.map {
        it.bucket.json(it.label, it.id)
    }
    return buildJsonObject {
        put("total", total.json())
        put("from", (if (period.previous == null) daysWithActivity.firstOrNull() ?: today else first).toString())
        put("to", lastDay.toString())
        put("today", today.toString())
        put("activeDays", daysWithActivity.size)
        put("streak", longest)
        period.previous?.let { put("previous", comparison(it)) }
        period.yearAgo?.let { put("yearAgo", comparison(it)) }
        if (input.str("includeHours") == "true") put("hours", buildJsonArray {
            hours.forEach { add(JsonPrimitive(it)) }
        })
        put("issues", buildJsonArray {
            problems.entries.sortedByDescending { it.value }.take(8).forEach { (name, count) ->
                addJsonObject { put("name", name); put("count", count) }
            }
        })
        put("tracks", tracks)
        put("timeline", timeline)
        put("calendar", timeSeries(daily, heatStart, today, false))
        put("rows", JsonArray(rows))
        put("more", if (mode == "date") offset + PAGE_ROWS < timeline.size else groups.more)
        put("shares", JsonArray(groups.shares.map { it.bucket.json(it.label) }))
        put("other", groups.other)
    }
}
