package app.semplice.player.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.semplice.player.data.LauncherIconMode
import app.semplice.player.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class LauncherIcons(context: Context, private val settings: SettingsRepository) {
    private val pm = context.packageManager
    private val gate = Mutex()
    private val aliases = mapOf(
        LauncherIconMode.LIGHT to ComponentName(context, "app.semplice.player.MainActivity"),
        LauncherIconMode.DARK to ComponentName(context, "app.semplice.player.LauncherDark"),
    )

    suspend fun reconcile() = withContext(Dispatchers.IO) {
        gate.withLock { enableOnly(settings.settings.first().launcherIcon) }
    }

    suspend fun choose(mode: LauncherIconMode) = withContext(Dispatchers.IO) {
        gate.withLock {
            val previous = settings.settings.first().launcherIcon
            // Keep the PackageManager and persisted choices together if the Activity is recreated.
            withContext(NonCancellable) {
                try {
                    enableOnly(mode)
                    settings.setLauncherIcon(mode)
                } catch (failure: Exception) {
                    runCatching { enableOnly(previous) }
                    throw failure
                }
            }
        }
    }

    private fun enabled(mode: LauncherIconMode): Boolean = when (pm.getComponentEnabledSetting(aliases.getValue(mode))) {
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> mode == LauncherIconMode.LIGHT
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        else -> false
    }

    private fun enableOnly(selected: LauncherIconMode) {
        val other = LauncherIconMode.entries.single { it != selected }
        if (enabled(selected) && !enabled(other)) return
        val newAlias = aliases.getValue(selected)
        val oldAlias = aliases.getValue(other)
        val flags = PackageManager.DONT_KILL_APP
        val on = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        val off = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        if (Build.VERSION.SDK_INT >= 33) {
            pm.setComponentEnabledSettings(listOf(
                PackageManager.ComponentEnabledSetting(newAlias, on, flags),
                PackageManager.ComponentEnabledSetting(oldAlias, off, flags),
            ))
        } else {
            // Never leave the launcher without an entry, even if the second change fails.
            pm.setComponentEnabledSetting(newAlias, on, flags)
            pm.setComponentEnabledSetting(oldAlias, off, flags)
        }
        check(enabled(selected) && !enabled(other))
    }
}
