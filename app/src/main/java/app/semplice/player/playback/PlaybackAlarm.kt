package app.semplice.player.playback

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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

internal object AlarmPlan {
    const val START = "app.semplice.player.playback.ALARM"
    private fun store(context: Context) = context.getSharedPreferences("scheduled_playback", Context.MODE_PRIVATE)
    private fun manager(context: Context) = requireNotNull(context.getSystemService(AlarmManager::class.java))

    fun canSchedule(context: Context) = Build.VERSION.SDK_INT < 31 || manager(context).canScheduleExactAlarms()
    fun requestAccess(context: Context) {
        if (Build.VERSION.SDK_INT >= 31) context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            Uri.fromParts("package", context.packageName, null)))
    }

    private fun intent(context: Context, whenMs: Long) = PendingIntent.getBroadcast(
        context, 15, Intent(context, PlaybackAlarmReceiver::class.java).setAction(START).putExtra("time", whenMs),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun current(context: Context): PlaybackAlarm? = with(store(context)) {
        if (getLong("at", 0) <= 0L) return null
        PlaybackAlarm(getInt("hour", 0), getInt("minute", 0), getInt("days", 0),
            getString("track", null), getLong("playlist", -1).takeIf { it > 0 }, getString("label", "").orEmpty())
    }

    // The receiver also consumes one-shot alarms while the player is open.
    fun observe(context: Context) = callbackFlow<PlaybackAlarm?> {
        val prefs = store(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(current(context)) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(current(context))
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun matches(context: Context, time: Long): Boolean =
        time > 0 && store(context).getLong("at", 0) == time

    fun update(context: Context, plan: PlaybackAlarm?) {
        if (plan == null) {
            manager(context).cancel(intent(context, 0))
            // Android 10 does not notify listeners about clear() alone.
            store(context).edit().clear().putLong("at", 0L).apply()
            return
        }
        if (Build.VERSION.SDK_INT >= 31 && !manager(context).canScheduleExactAlarms()) error("Alarms unavailable")
        val time = plan.next(ZonedDateTime.now()).toInstant().toEpochMilli()
        manager(context).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, intent(context, time))
        store(context).edit().putLong("at", time).putInt("hour", plan.hour).putInt("minute", plan.minute)
            .putString("track", plan.trackId).putString("label", plan.label).putInt("days", plan.weekdays)
            .putLong("playlist", plan.playlistId ?: -1L).apply()
    }
}

/** An explicit user alarm is the only broadcast that can start playback. A
 * boot or clock change may re-register an existing schedule, never play it. */
class PlaybackAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val plan = AlarmPlan.current(context) ?: return
        val start = intent.action == AlarmPlan.START
        val requested = intent.getLongExtra("time", -1)
        val lateMs = System.currentTimeMillis() - requested
        if (start && (!AlarmPlan.matches(context, requested) || lateMs < -2000)) return
        if (!start && intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)) return
        runCatching { AlarmPlan.update(context, if (start && plan.weekdays == 0) null else plan) }
        // Expired alarms do not interrupt the user. Still advance a repeated schedule.
        if (!start || lateMs > 120_000L) return
        val result = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                withTimeout(8_000) { startMusic(app, plan) }
            } catch (_: Exception) {
                app.sempliceGraph.diagnostics.event("alarm", "playback_unavailable")
            } finally { result.finish() }
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private suspend fun startMusic(context: Context, plan: PlaybackAlarm) {
        val graph = context.sempliceGraph
        val ids = plan.playlistId?.let { playlist -> graph.db.library().playlistTracksForQueue(playlist).map { it.id } }
            ?: listOfNotNull(plan.trackId)
        val tracks = graph.library.availableByIds(ids)
        val items = ids.mapNotNull { tracks[it]?.takeIf { track -> track.uri.startsWith("content://") }?.asMediaItem() }
        check(items.isNotEmpty())
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val pending = MediaController.Builder(context, token).buildAsync()
        try {
            val controller = suspendCancellableCoroutine { task ->
                pending.addListener({ if (task.isActive) task.resumeWith(runCatching { pending.get() }) },
                    ContextCompat.getMainExecutor(context))
            }
            if (controller.playWhenReady && controller.playbackState != androidx.media3.common.Player.STATE_ENDED) return
            graph.sleep.set(0)
            controller.setMediaItems(items)
            controller.prepare()
            controller.play()
            while (!controller.isPlaying && controller.playerError == null) delay(100)
            check(controller.isPlaying)
        } finally { MediaController.releaseFuture(pending) }
    }
}
