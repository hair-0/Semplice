package app.semplice.player.playback

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class SleepTimer(context: Context) {
    private val prefs = context.getSharedPreferences("sleep_timer", Context.MODE_PRIVATE)
    private val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    private val mutable = MutableStateFlow(if (prefs.getInt("boot", -2) == boot) prefs.getLong("end", 0) else 0)
    val deadline = mutable.asStateFlow()
    fun set(minutes: Int) {
        val end = when { minutes < 0 -> -1L; minutes == 0 -> 0L
            else -> SystemClock.elapsedRealtime() + minutes.coerceIn(1, 1440) * 60_000L }
        prefs.edit().putLong("end", end).putInt("boot", boot).apply()
        mutable.value = end
    }
}
