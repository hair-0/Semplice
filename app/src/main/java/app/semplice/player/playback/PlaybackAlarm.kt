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
import androidx.core.content.edit
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.Instant
import java.time.ZoneId

internal object AlarmPlan {
    const val START = "app.semplice.player.playback.ALARM"
    private fun store(context: Context) = context.getSharedPreferences("scheduled_playback", Context.MODE_PRIVATE)
    private fun manager(context: Context) = requireNotNull(context.getSystemService(AlarmManager::class.java))

    fun canSchedule(context: Context) = Build.VERSION.SDK_INT < 31 || try {
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    } catch (_: SecurityException) { false }
    fun requestAccess(context: Context) {
        if (Build.VERSION.SDK_INT >= 31) context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            Uri.fromParts("package", context.packageName, null)))
    }

    private fun intent(context: Context, whenMs: Long) = PendingIntent.getBroadcast(
        context, 15, Intent(context, PlaybackAlarmReceiver::class.java).setAction(START).putExtra("time", whenMs),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun discardRemovedTarget(context: Context) {
        val preferences = store(context)
        val values = preferences.all
        if ("playlist" !in values) return
        if ((values["playlist"] as? Long ?: -1L) > 0L) {
            // The receiver rejects a removed target even before the first UI launch.
            runCatching { manager(context).cancel(intent(context, 0)) }
            preferences.edit { clear() }
        } else preferences.edit { remove("playlist") }
    }

    fun scheduled(context: Context) = ScheduledPlayback.read(store(context).all)

    // The receiver also consumes one-shot alarms while the player is open.
    fun observe(context: Context) = callbackFlow<PlaybackAlarm?> {
        val prefs = store(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(scheduled(context)?.plan) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(scheduled(context)?.plan)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun update(context: Context, plan: PlaybackAlarm?, afterMs: Long = 0L) {
        if (plan == null) {
            manager(context).cancel(intent(context, 0))
            // Android 10 does not notify listeners about clear() alone.
            store(context).edit {
                clear()
                putLong("at", 0L)
            }
            return
        }
        if (!canSchedule(context)) error("Alarms unavailable")
        val after = Instant.ofEpochMilli(maxOf(System.currentTimeMillis(), afterMs)).atZone(ZoneId.systemDefault())
        val time = plan.next(after).toInstant().toEpochMilli()
        manager(context).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, intent(context, time))
        store(context).edit {
            putLong("at", time)
            putInt("hour", plan.hour)
            putInt("minute", plan.minute)
            putInt("days", plan.weekdays)
            putString("track", plan.trackId)
            putString("label", plan.label)
            remove("playlist")
        }
    }
}

/** An explicit user alarm is the only broadcast that can start playback. A
 * boot or clock change may re-register an existing schedule, never play it. */
class PlaybackAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val trigger = when (intent.action) {
            AlarmPlan.START -> intent.getLongExtra("time", -1L)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> null
            else -> return
        }
        val saved = AlarmPlan.scheduled(context) ?: return
        val decision = saved.onSignal(trigger, System.currentTimeMillis()) ?: return
        runCatching { AlarmPlan.update(context, decision.next, decision.afterMs) }
        if (!decision.play) return
        val result = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                withTimeout(8_000) { startMusic(app, saved.plan) }
            } catch (_: Exception) {
                app.sempliceGraph.diagnostics.event("alarm", "playback_unavailable")
            } finally { result.finish() }
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private suspend fun startMusic(context: Context, plan: PlaybackAlarm) {
        val graph = context.sempliceGraph
        val items = withContext(Dispatchers.Default) {
            val tracks = listOfNotNull(graph.library.track(plan.trackId))
            tracks.mapNotNull { track ->
                if (track.available && !track.id.startsWith("plugin:") && track.uri.startsWith("content://"))
                    track.asMediaItem() else null
            }
        }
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
