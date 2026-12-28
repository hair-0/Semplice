package app.semplice.player.design

import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun tabAmplitude(speed: Float): Int {
    val intensity = if (speed.isFinite()) abs(speed).coerceAtMost(1f) else 0f
    return 48 + (intensity * 148f).roundToInt()
}

/** One short pulse at a crossed boundary. Never use notification, media or alarm vibration. */
@Suppress("DEPRECATION")
internal fun View.tabTick(speed: Float) {
    if (!isAttachedToWindow || !isHapticFeedbackEnabled || !hasWindowFocus()) return
    val amplitude = tabAmplitude(speed)
    val played = runCatching {
        val motor = if (Build.VERSION.SDK_INT >= 31)
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else context.getSystemService(Vibrator::class.java)
        if (motor == null || !motor.hasVibrator() || !motor.hasAmplitudeControl()) return@runCatching false
        if (Build.VERSION.SDK_INT < 33 &&
            Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return
        val effect = VibrationEffect.createOneShot(8L, amplitude)
        if (Build.VERSION.SDK_INT >= 33) {
            motor.vibrate(effect, VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build())
        } else {
            motor.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        }
        true
    }.getOrDefault(false)
    if (!played) {
        val feedback = when {
            Build.VERSION.SDK_INT >= 34 && amplitude < 110 -> HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            Build.VERSION.SDK_INT >= 34 -> HapticFeedbackConstants.SEGMENT_TICK
            amplitude >= 128 -> HapticFeedbackConstants.KEYBOARD_TAP
            else -> HapticFeedbackConstants.CLOCK_TICK
        }
        performHapticFeedback(feedback)
    }
}
