package app.semplice.player.data

import android.content.Context
import androidx.room.withTransaction
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Independently opt-in. No location, online suggestions or inference of historical hours. */
internal data class InsightOptions(val hourly: Boolean = false) {
    companion object {
        // Settings are read during application startup. Never infer consent from another type.
        fun read(saved: Map<String, *>) = InsightOptions(saved["hours"] == true)
    }
}

private data class HourWindow(val generation: Long, val from: Long, val active: Boolean)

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
    init {
        if (prefs.contains("mix") || prefs.contains("suggestions"))
            prefs.edit().remove("mix").remove("suggestions").apply()
    }
    private val state = MutableStateFlow(InsightOptions.read(prefs.all))
    val options = state.asStateFlow()
    val hasHours = db.features().hasHours()
    private val writes = ListeningBuffer()
    private val lock = Mutex()
    @Volatile private var window = HourWindow(0, System.currentTimeMillis(), state.value.hourly)

    fun record(row: ListeningDay, start: Long, end: Long, zone: ZoneId, authorized: Boolean) {
        val current = window
        val hours = if (authorized && current.active)
            listeningHours(maxOf(start, current.from), end, zone) else emptyList()
        writes.add(ListeningWrite(row, hours, current.generation))
    }

    suspend fun consume(onError: suspend () -> Unit) {
        while (true) {
            val batch = writes.receive()
            if (batch.overflow) onError()
            if (batch.entries.isEmpty()) continue
            try {
                db.withTransaction {
                    for (item in batch.entries) {
                        db.listening().save(item.row)
                        if (item.generation == window.generation)
                            item.pieces.forEach { db.features().addHour(it) }
                    }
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
                // Disabling stops future events. Only clearing invalidates already heard intervals.
                window = HourWindow(if (clear) window.generation + 1 else window.generation, System.currentTimeMillis(), next)
                state.value = state.value.copy(hourly = next)
                if (clear) withContext(NonCancellable) { db.features().clearHours() }
            }
        }
    }

}
