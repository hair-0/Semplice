package app.semplice.player.playback

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val MAX_SLEEP_MINUTES = 1440

/** Elapsed realtime is only meaningful during one known boot. */
internal fun restoredSleepDeadline(saved: Map<String, *>, boot: Int, now: Long): Long {
    if (boot < 0 || saved["boot"] != boot) return 0L
    val end = saved["end"] as? Long ?: return 0L
    return when {
        end == -1L -> end
        end > now && end - now in 1..MAX_SLEEP_MINUTES * 60_000L -> end
        else -> 0L
    }
}

internal class SleepTimer(context: Context) {
    private val prefs = context.getSharedPreferences("sleep_timer", Context.MODE_PRIVATE)
    private val boot = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: SecurityException) { -1 }
    private val mutable = MutableStateFlow(restoredSleepDeadline(prefs.all, boot, SystemClock.elapsedRealtime()))
    val deadline = mutable.asStateFlow()

    fun set(minutes: Int) {
        val end = when {
            minutes < 0 -> -1L
            minutes == 0 -> 0L
            else -> SystemClock.elapsedRealtime() + minutes.coerceAtMost(MAX_SLEEP_MINUTES) * 60_000L
        }
        prefs.edit {
            putLong("end", end)
            putInt("boot", boot)
        }
        mutable.value = end
    }
}
