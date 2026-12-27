package app.semplice.player.data

import kotlinx.coroutines.channels.Channel

internal data class ListeningWrite(val row: ListeningDay, val pieces: List<ListeningHour>, val generation: Long) {
    fun followedBy(next: ListeningWrite): ListeningWrite {
        // Playback writes are cumulative per round and day, hourly values are deltas.
        if (next.generation < generation) return this
        if (generation != next.generation || pieces.isEmpty()) return next
        if (next.pieces.isEmpty()) return next.copy(pieces = pieces)
        val hours = (pieces + next.pieces).groupBy { it.day to it.hour }.values.map { group ->
            group.first().copy(elapsed = group.sumOf { it.elapsed })
        }
        return next.copy(pieces = hours)
    }
}

internal data class ListeningBatch(val entries: List<ListeningWrite>, val overflow: Boolean)

/** Keep playback independent of database latency, including while a large library is being restored. */
internal class ListeningBuffer(private val capacity: Int = 512) {
    init { require(capacity > 0) }
    private val ready = Channel<Unit>(Channel.CONFLATED)
    private val pending = linkedMapOf<Pair<String, Long>, ListeningWrite>()
    private var overflow = false

    @Synchronized fun add(value: ListeningWrite) {
        val key = value.row.roundId to value.row.day
        val prior = pending[key]
        if (prior == null && pending.size >= capacity) {
            pending.remove(pending.keys.first())
            overflow = true
        }
        pending[key] = prior?.followedBy(value) ?: value
        ready.trySend(Unit)
    }

    suspend fun receive(): ListeningBatch {
        ready.receive()
        return synchronized(this) {
            val entries = pending.values.iterator()
            val rows = buildList {
                while (size < 32 && entries.hasNext()) {
                    add(entries.next())
                    entries.remove()
                }
            }
            if (pending.isNotEmpty()) ready.trySend(Unit)
            ListeningBatch(rows, overflow).also { overflow = false }
        }
    }
}
