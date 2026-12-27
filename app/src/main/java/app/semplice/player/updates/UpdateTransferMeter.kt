package app.semplice.player.updates

import kotlin.math.ceil
import kotlin.math.roundToLong

private const val SAMPLE_MS = 1_000L
private const val STALE_MS = 5_000L

internal data class TransferEstimate(
    val bytesPerSecond: Long,
    val secondsLeft: Long,
    val sampledAt: Long,
) {
    fun visibleFor(now: Long): Long =
        if (now < sampledAt) 0L else (STALE_MS - (now - sampledAt)).coerceAtLeast(0L)
}

/** One meter per transfer. The first progress event is the actual HTTP range offset. */
internal class UpdateTransferMeter(private val size: Long) {
    private var startAt = 0L
    private var startBytes = 0L
    private var lastAt = 0L
    private var lastBytes = -1L
    private var estimate: TransferEstimate? = null

    fun sample(received: Long, now: Long): TransferEstimate? {
        if (lastBytes < 0L || received < lastBytes || received >= size ||
            now < lastAt || now - lastAt >= STALE_MS
        ) {
            startBytes = received
            startAt = now
            estimate = null
        } else if (received == lastBytes) {
            return estimate?.takeIf { it.visibleFor(now) > 0 }
        } else if (now - startAt >= SAMPLE_MS) {
            val rate = (received - startBytes) * 1000.0 / (now - startAt)
            val smoothed = estimate?.let { (it.bytesPerSecond + rate) / 2 } ?: rate
            estimate = TransferEstimate(
                smoothed.roundToLong().coerceAtLeast(1L),
                ceil((size - received) / smoothed).toLong(),
                now,
            )
            startBytes = received
            startAt = now
        }
        lastAt = now
        lastBytes = received
        return estimate
    }
}
