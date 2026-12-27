package app.semplice.player.data

import android.content.Context
import androidx.room.withTransaction
import java.time.Instant
import java.time.ZoneId
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Independently opt-in. No location, online suggestions or inference of historical hours. */
internal data class InsightOptions(val hourly: Boolean = false, val dailyMix: Boolean = false)
private data class HourWindow(val generation: Long, val from: Long)
private data class ListeningWrite(val row: ListeningDay, val pieces: List<ListeningHour>, val generation: Long)

/** Meter intervals are split by local date before they arrive here. A DST change can occur mid-hour. */
internal fun listeningHours(start: Long, end: Long, zone: ZoneId): List<ListeningHour> = buildList {
    if (end <= start || end - start !in 1..48 * 3_600_000L) return@buildList
    var next = start
    val rules = zone.rules
    while (next < end) {
        val instant = Instant.ofEpochMilli(next)
        val local = instant.atZone(zone)
        // Advance by wall-clock distance or the next offset change, whichever comes first.
        // Rounding back to :00 can resolve to the previous offset on a 30-minute rollback.
        val left = (60 - local.minute) * 60_000L - local.second * 1000L - local.nano / 1_000_000
        val until = next + minOf(left, end - next)
        val transition = rules.nextTransition(instant)?.instant
        val boundary = if (transition != null && transition > instant && transition < Instant.ofEpochMilli(until))
            transition.toEpochMilli() else until
        add(ListeningHour(local.toLocalDate().toEpochDay(), local.hour, boundary - next))
        next = boundary
    }
}

internal class LocalInsights(context: Context, private val db: SempliceDatabase) {
    private val prefs = context.getSharedPreferences("local-insights", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(InsightOptions(prefs.getBoolean("hours", false), prefs.getBoolean("mix", false)))
    val options = state.asStateFlow()
    val hasHours = db.features().hasHours()
    private val writes = Channel<ListeningWrite>(Channel.UNLIMITED)
    private val lock = Mutex()
    @Volatile private var window = HourWindow(0, System.currentTimeMillis())

    fun record(row: ListeningDay, start: Long, end: Long, zone: ZoneId, authorized: Boolean) {
        val current = window
        val hours = if (authorized && state.value.hourly)
            listeningHours(maxOf(start, current.from), end, zone) else emptyList()
        writes.trySend(ListeningWrite(row, hours, current.generation))
    }

    suspend fun consume(onError: suspend () -> Unit) {
        for (item in writes) {
            try {
                db.withTransaction {
                    db.listening().save(item.row)
                    if (item.generation == window.generation && state.value.hourly)
                        item.pieces.forEach { db.features().addHour(it) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { onError() }
        }
    }

    suspend fun hourly(value: Boolean, clear: Boolean = false) = withContext(Dispatchers.IO) {
        lock.withLock {
            val next = value && !clear
            if (clear || state.value.hourly != next) {
                check(prefs.edit().putBoolean("hours", next).commit())
                window = HourWindow(window.generation + 1, System.currentTimeMillis())
                state.value = state.value.copy(hourly = next)
                if (clear) db.features().clearHours()
            }
        }
    }

    suspend fun suggestions(history: Boolean, date: LocalDate = LocalDate.now()): List<MixPick> =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (!state.value.dailyMix) return@withLock emptyList()
                val day = date.toEpochDay()
                val stored = prefs.getString("suggestions", null)?.let { serialized ->
                    runCatching { Json.decodeFromString<DailyMix>(serialized) }.getOrNull()
                }
                if (stored?.day == day && stored.history == history && stored.picks.isNotEmpty()) {
                    val live = db.library().availableTracks(stored.picks.map { it.id }).mapTo(hashSetOf()) { it.id }
                    val kept = stored.picks.filter { it.id in live }
                    if (kept.isNotEmpty()) return@withLock kept
                }
                val next = DailyMix(day, history, dailyPicks(db.features().mixPool(day, history), day))
                check(prefs.edit().putString("suggestions", Json.encodeToString(next)).commit())
                next.picks
            }
        }

    suspend fun dailyMix(value: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(prefs.edit().putBoolean("mix", value).remove("suggestions").commit())
            state.value = state.value.copy(dailyMix = value)
        }
    }
}
