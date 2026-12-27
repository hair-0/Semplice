package app.semplice.player.playback

import android.os.SystemClock
import androidx.media3.common.Player
import app.semplice.player.data.ListeningDay
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** Elapsed time advances only between two observations of an audible interval. */
internal class ListeningMeter(private val save: (ListeningDay, Long, Long, ZoneId) -> Unit) {
    private var round = UUID.randomUUID().toString()
    private var row: ListeningDay? = null
    private var heard = 0L
    private var qualified = false
    private var limit = 30_000L
    private var previous: Long? = null
    private var enabled = false

    fun sample(player: Player, transition: Boolean = false, record: Boolean = enabled) {
        val now = SystemClock.elapsedRealtime()
        val end = System.currentTimeMillis()
        var current = row
        val then = previous
        if (then != null && current != null) {
            var cursor = end - (now - then).coerceAtLeast(0)
            val zone = ZoneId.systemDefault()
            while (cursor < end) {
                val date = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate()
                val until = minOf(end, date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
                val elapsed = until - cursor
                val base = requireNotNull(current)
                val sameDay = base.day == date.toEpochDay()
                heard += elapsed
                val newlyPlayed = !qualified && heard >= limit
                current = base.copy(day = date.toEpochDay(), elapsed = (if (sameDay) base.elapsed else 0L) + elapsed,
                    plays = (if (sameDay) base.plays else 0) + if (newlyPlayed) 1 else 0)
                if (newlyPlayed) qualified = true
                save(current, cursor, until, zone)
                cursor = until
            }
            row = current
        }
        val item = player.currentMediaItem
        if (transition || record != enabled || item?.mediaId != row?.mediaId) {
            round = UUID.randomUUID().toString()
            heard = 0; qualified = false
            row = item?.takeIf { record }?.let {
                ListeningDay(round, java.time.LocalDate.now().toEpochDay(), it.mediaId,
                    it.mediaMetadata.extras?.getString(ORIGINAL_QUEUE_TITLE) ?: it.mediaMetadata.title?.toString().orEmpty(),
                    it.mediaMetadata.artist?.toString().orEmpty(), it.mediaMetadata.albumTitle?.toString().orEmpty(), 0, 0)
            }
        }
        if (player.duration > 0) limit = minOf(30_000L, (player.duration + 1) / 2) else limit = 30_000L
        enabled = record
        previous = now.takeIf { record && player.isPlaying && player.volume > 0f && row != null }
    }
}
