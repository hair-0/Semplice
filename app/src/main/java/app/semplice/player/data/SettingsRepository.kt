package app.semplice.player.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.settingsStore by preferencesDataStore(name = "semplice_settings")

enum class ThemeMode {
    SYSTEM, LIGHT, DARK;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

enum class LauncherIconMode { LIGHT, DARK }

data class AppSettings(
    val glass: Boolean = true,
    val dynamicColor: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val audioPermissionDeniedBefore: Boolean = false,
    val launcherIcon: LauncherIconMode = LauncherIconMode.LIGHT,
)

class SettingsRepository(context: Context) {
    private val store = context.settingsStore
    private val glassKey = booleanPreferencesKey("glass")
    private val dynamicKey = booleanPreferencesKey("dynamic_color")
    private val themeKey = stringPreferencesKey("theme_mode")
    private val audioDeniedKey = booleanPreferencesKey("audio_permission_denied_before")
    private val launcherIconKey = stringPreferencesKey("launcher_icon")
    val settings = store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { values ->
            AppSettings(
                glass = values[glassKey] ?: true,
                dynamicColor = values[dynamicKey] ?: false,
                theme = ThemeMode.entries.firstOrNull { it.name == values[themeKey] } ?: ThemeMode.SYSTEM,
                audioPermissionDeniedBefore = values[audioDeniedKey] ?: false,
                launcherIcon = LauncherIconMode.entries.firstOrNull { it.name == values[launcherIconKey] }
                    ?: LauncherIconMode.LIGHT,
            )
        }

    suspend fun setGlass(enabled: Boolean) { store.edit { it[glassKey] = enabled } }
    suspend fun setDynamicColor(enabled: Boolean) { store.edit { it[dynamicKey] = enabled } }
    suspend fun setTheme(mode: ThemeMode) { store.edit { it[themeKey] = mode.name } }
    suspend fun recordAudioPermission(granted: Boolean) { store.edit { it[audioDeniedKey] = !granted } }
    internal suspend fun setLauncherIcon(mode: LauncherIconMode) { store.edit { it[launcherIconKey] = mode.name } }
}
