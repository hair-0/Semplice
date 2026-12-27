package app.semplice.player.playback

import java.time.ZonedDateTime

internal data class PlaybackAlarm(
    val hour: Int, val minute: Int, val weekdays: Int,
    val trackId: String?, val playlistId: Long?, val label: String,
) {
    fun next(now: ZonedDateTime): ZonedDateTime {
        require(hour in 0..23 && minute in 0..59 && weekdays in 0..127)
        for (offset in 0L..7L) {
            val day = now.toLocalDate().plusDays(offset)
            if (weekdays != 0 && (weekdays and (1 shl (day.dayOfWeek.value - 1))) == 0) continue
            val candidate = day.atTime(hour, minute).atZone(now.zone)
            if (candidate.isAfter(now)) return candidate
        }
        error("Missing alarm day")
    }
}

internal data class ScheduledPlayback(val plan: PlaybackAlarm, val timeMs: Long) {
    /**
     * A null trigger represents boot, a clock change or restored access. These events can
     * re-register a future alarm, but must not replay a missed one-shot on another day.
     */
    fun onSignal(triggerMs: Long?, nowMs: Long): AlarmDecision? {
        if (triggerMs != null && (triggerMs != timeMs || nowMs < timeMs - 2_000L)) return null
        val consumed = triggerMs != null || nowMs >= timeMs
        return AlarmDecision(
            next = plan.takeIf { !consumed || it.weekdays != 0 },
            // An early delivery must advance strictly beyond the alarm that just fired.
            afterMs = if (triggerMs != null) maxOf(nowMs, timeMs) else nowMs,
            play = triggerMs != null && nowMs - timeMs <= 120_000L,
        )
    }

    companion object {
        fun read(values: Map<String, *>): ScheduledPlayback? {
            val time = (values["at"] as? Long)?.takeIf { it > 0L } ?: return null
            val hour = (values["hour"] as? Int)?.takeIf { it in 0..23 } ?: return null
            val minute = (values["minute"] as? Int)?.takeIf { it in 0..59 } ?: return null
            val days = (values["days"] as? Int)?.takeIf { it in 0..127 } ?: return null
            val track = (values["track"] as? String)?.takeIf { it.isNotBlank() }
            val playlist = (values["playlist"] as? Long)?.takeIf { it > 0 }
            if ((track == null) == (playlist == null)) return null
            val label = (values["label"] as? String).orEmpty()
            return ScheduledPlayback(PlaybackAlarm(hour, minute, days, track, playlist, label), time)
        }
    }
}

internal data class AlarmDecision(val next: PlaybackAlarm?, val afterMs: Long, val play: Boolean)
