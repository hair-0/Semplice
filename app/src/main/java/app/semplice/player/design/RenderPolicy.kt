package app.semplice.player.design

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import app.semplice.player.data.GlassQuality

@Immutable
internal data class RenderPolicy(
    val quality: GlassQuality = GlassQuality.BALANCED,
    val animations: Boolean = true,
    val interactive: Boolean = true,
) {
    val efficient get() = quality == GlassQuality.ECO
    val detailed get() = quality == GlassQuality.HIGH
}

internal val LocalRenderPolicy = compositionLocalOf { RenderPolicy() }

internal fun effectiveGlass(requested: GlassQuality, sdk: Int, powerSave: Boolean): GlassQuality = when {
    powerSave || sdk < 31 -> GlassQuality.ECO
    sdk < 33 && requested == GlassQuality.HIGH -> GlassQuality.BALANCED
    else -> requested
}

/** One platform observer for the whole theme, including dialogs, lyrics and live wallpapers. */
@Composable
internal fun rememberRenderPolicy(preference: GlassQuality): RenderPolicy {
    val app = LocalContext.current.applicationContext
    val power = remember(app) { app.getSystemService(PowerManager::class.java) }
    val keys = remember(app) { app.getSystemService(KeyguardManager::class.java) }
    fun policy(): RenderPolicy {
        val saving = power?.isPowerSaveMode == true
        return RenderPolicy(effectiveGlass(preference, Build.VERSION.SDK_INT, saving),
            ValueAnimator.areAnimatorsEnabled() && !saving,
            power?.isInteractive != false && keys?.isKeyguardLocked != true)
    }
    var current by remember(app, preference) { mutableStateOf(policy()) }
    DisposableEffect(app, preference) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { current = policy() }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { current = policy() }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val observing = runCatching {
            app.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        }.isSuccess
        val listening = runCatching {
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        current = policy()
        onDispose {
            if (observing) app.contentResolver.unregisterContentObserver(observer)
            if (listening) app.unregisterReceiver(receiver)
        }
    }
    return current
}

@Composable
internal fun miniMarqueeEnabled(): Boolean = LocalRenderPolicy.current.animations

@Composable
internal fun allowWallpaperMotion(): Boolean = with(LocalRenderPolicy.current) { animations && interactive }
