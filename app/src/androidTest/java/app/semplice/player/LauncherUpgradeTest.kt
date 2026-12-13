package app.semplice.player

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in on a disposable device. Recreates the package state left by delta. */
@RunWith(AndroidJUnit4::class)
class LauncherUpgradeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext
    private val pm = app.packageManager
    private fun alias(name: String) = ComponentName(app, "${app.packageName}.$name")
    private val primary = alias("MainActivity")

    @Suppress("DEPRECATION")
    private fun launchers() = pm.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName), 0,
    ).map { it.activityInfo.name }

    private fun playerResumed(): Boolean {
        var resumed = false
        instrumentation.runOnMainSync {
            resumed = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .any { it is PlayerActivity && !it.isFinishing && it.hasWindowFocus() }
        }
        return resumed
    }

    private fun launchOnce(name: String) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("legacyLauncher") == "true")
        val legacy = alias(name)
        val oldPrimary = pm.getComponentEnabledSetting(primary)
        val oldLegacy = pm.getComponentEnabledSetting(legacy)
        fun set(component: ComponentName, state: Int) =
            pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
        assertEquals(listOf(primary.className), launchers())
        try {
            set(legacy, PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
            set(primary, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
            assertEquals(listOf(legacy.className), launchers())
            app.startActivity(Intent.makeMainActivity(legacy).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
            ))
            val deadline = SystemClock.elapsedRealtime() + 120_000
            while (SystemClock.elapsedRealtime() < deadline) {
                if (launchers() == listOf(primary.className) && playerResumed()) break
                SystemClock.sleep(250)
            }
            // Disabling an alias can dismiss its task asynchronously.
            SystemClock.sleep(3_000)
            assertEquals(listOf(primary.className), launchers())
            assertTrue("Player lost focus after retiring $name", playerResumed())
        } finally {
            set(primary, oldPrimary)
            set(legacy, oldLegacy)
            instrumentation.runOnMainSync {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<PlayerActivity>().forEach { it.finishAndRemoveTask() }
            }
            instrumentation.waitForIdleSync()
        }
    }

    @Test fun darkIconStartsPlayerOnce() = launchOnce("LauncherDark")
    @Test fun mikuIconStartsPlayerOnce() = launchOnce("LauncherMiku")
}
