package app.semplice.player.design

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.os.Build
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.animation.doOnEnd
import androidx.lifecycle.lifecycleScope
import app.semplice.player.MainViewModel
import app.semplice.player.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** The launcher owns the icon until the app draws. Never wait for a scan, network or playback. */
internal class LaunchIcon(private val activity: AppCompatActivity, private val model: MainViewModel) {
    private var animation: Job? = null
    private var dismissed = false

    fun attach() {
        if (Build.VERSION.SDK_INT >= 31) {
            activity.splashScreen.setOnExitAnimationListener { screen ->
                exit(screen, screen.iconView) { screen.remove() }
            }
        } else {
            val parent = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
            val panel = FrameLayout(activity)
            panel.setBackgroundColor(if (activity.resources.configuration.isNightModeActiveCompat()) 0xff191b20.toInt()
                else 0xfffcfcfb.toInt())
            val icon = ImageView(activity).apply {
                setImageResource(R.mipmap.gram_light)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val edge = (activity.resources.displayMetrics.density * 144).toInt()
            panel.addView(icon, FrameLayout.LayoutParams(edge, edge, Gravity.CENTER))
            parent.addView(panel, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            panel.post { exit(panel, icon) { parent.removeView(panel) } }
        }
    }

    fun dismiss() {
        dismissed = true
        animation?.cancel()
    }

    private fun exit(panel: View, icon: View?, remove: () -> Unit) {
        if (dismissed || icon == null || !ValueAnimator.areAnimatorsEnabled() ||
            activity.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true) {
            remove()
            return
        }
        animation = activity.lifecycleScope.launch {
            try {
                val prefs = withTimeoutOrNull(250) { model.settings.first { it.loaded } }
                if (prefs?.visual?.pageMotion != true || dismissed || !panel.isAttachedToWindow) return@launch
                val pop = ObjectAnimator.ofPropertyValuesHolder(icon,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.09f, .98f, .88f),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.09f, .98f, .88f))
                val fade = ObjectAnimator.ofFloat(panel, View.ALPHA, 1f, 1f, .67f, 0f)
                val animator = android.animation.AnimatorSet().apply {
                    playTogether(pop, fade)
                    duration = 300
                }
                suspendCancellableCoroutine { continuation ->
                    animator.doOnEnd { if (continuation.isActive) continuation.resume(Unit) }
                    continuation.invokeOnCancellation { animator.cancel() }
                    animator.start()
                }
            } finally { remove() }
        }
    }
}

private fun android.content.res.Configuration.isNightModeActiveCompat() =
    uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
