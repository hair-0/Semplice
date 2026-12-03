package app.semplice.player.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.semplice.player.library.LibraryCategory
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
enum class ThemePack { LIGHT, DARK }
enum class AccentMode { BLUE, PURPLE, TEAL, WALLPAPER }
enum class SystemThemeSlot { DAY, NIGHT }

data class ThemeBackground(val file: String, val blur: Int = 12, val visibility: Int = 45, val surfaceOpacity: Int = 80)

private val backgroundFile = Regex("[a-f0-9]{32}\\.png")
internal fun decodeBackground(raw: String?): ThemeBackground? {
    val fields = raw?.split(',') ?: return null
    if (fields.size != 4 || !backgroundFile.matches(fields[0])) return null
    return ThemeBackground(fields[0], fields[1].toIntOrNull()?.coerceIn(0, 60) ?: 12,
        fields[2].toIntOrNull()?.coerceIn(0, 100) ?: 45, fields[3].toIntOrNull()?.coerceIn(0, 100) ?: 80)
}

data class AppSettings(
    val glass: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dayTheme: ThemePack = ThemePack.LIGHT,
    val nightTheme: ThemePack = ThemePack.DARK,
    val accent: AccentMode = AccentMode.BLUE,
    val audioPermissionDeniedBefore: Boolean = false,
    val launcherIcon: LauncherIconMode = LauncherIconMode.LIGHT,
    val libraryOrder: List<LibraryCategory> = LibraryCategory.entries,
    val hiddenLibraryCategories: Set<LibraryCategory> = emptySet(),
    val alphabet: Boolean = true,
    val writeFileTags: Boolean = false,
    val bilibiliEnabled: Boolean = false,
    val showHistoryShortcut: Boolean = true,
    val showDownloadsShortcut: Boolean = true,
    val lightBackground: ThemeBackground? = null,
    val darkBackground: ThemeBackground? = null,
) {
    val visibleLibraryCategories get() = libraryOrder.filterNot { it in hiddenLibraryCategories }.ifEmpty { libraryOrder.take(1) }
    fun background(pack: ThemePack) = if (pack == ThemePack.LIGHT) lightBackground else darkBackground
    fun effectiveTheme(systemDark: Boolean) = when (theme) {
        ThemeMode.LIGHT -> ThemePack.LIGHT
        ThemeMode.DARK -> ThemePack.DARK
        ThemeMode.SYSTEM -> if (systemDark) nightTheme else dayTheme
    }
}

internal fun libraryOrder(raw: String?) =
    (raw.orEmpty().split(',').mapNotNull { name -> LibraryCategory.entries.firstOrNull { it.name == name } } +
        LibraryCategory.entries).distinct()

class SettingsRepository(context: Context) {
    private val store = context.settingsStore
    private val glassKey = booleanPreferencesKey("glass")
    private val dynamicKey = booleanPreferencesKey("dynamic_color")
    private val themeKey = stringPreferencesKey("theme_mode")
    private val dayKey = stringPreferencesKey("day_theme")
    private val nightKey = stringPreferencesKey("night_theme")
    private val accentKey = stringPreferencesKey("theme_accent")
    private val audioDeniedKey = booleanPreferencesKey("audio_permission_denied_before")
    private val launcherIconKey = stringPreferencesKey("launcher_icon")
    private val orderKey = stringPreferencesKey("library_category_order")
    private val hiddenLibraryKey = stringPreferencesKey("library_hidden_categories")
    private val alphabetKey = booleanPreferencesKey("song_alphabet")
    private val writeTagsKey = booleanPreferencesKey("write_file_tags")
    private val bilibiliKey = booleanPreferencesKey("bilibili_enabled")
    private val historyShortcutKey = booleanPreferencesKey("songs_history_shortcut")
    private val downloadsShortcutKey = booleanPreferencesKey("songs_downloads_shortcut")
    private val lightBackgroundKey = stringPreferencesKey("theme_background_light")
    private val darkBackgroundKey = stringPreferencesKey("theme_background_dark")
    val settings = store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map(::decode)

    private fun decode(values: androidx.datastore.preferences.core.Preferences) = AppSettings(
        glass = values[glassKey] ?: true,
        theme = ThemeMode.entries.firstOrNull { it.name == values[themeKey] } ?: ThemeMode.SYSTEM,
        dayTheme = ThemePack.entries.firstOrNull { it.name == values[dayKey] } ?: ThemePack.LIGHT,
        nightTheme = ThemePack.entries.firstOrNull { it.name == values[nightKey] } ?: ThemePack.DARK,
        accent = AccentMode.entries.firstOrNull { it.name == values[accentKey] }
            ?: if (values[dynamicKey] == true) AccentMode.WALLPAPER else AccentMode.BLUE,
        audioPermissionDeniedBefore = values[audioDeniedKey] ?: false,
        launcherIcon = LauncherIconMode.entries.firstOrNull { it.name == values[launcherIconKey] }
            ?: LauncherIconMode.LIGHT,
        libraryOrder = libraryOrder(values[orderKey]),
        hiddenLibraryCategories = values[hiddenLibraryKey].orEmpty().split(',').mapNotNull { raw ->
            LibraryCategory.entries.firstOrNull { it.name == raw }
        }.toSet(),
        alphabet = values[alphabetKey] ?: true,
        writeFileTags = values[writeTagsKey] ?: false,
        bilibiliEnabled = values[bilibiliKey] ?: false,
        showHistoryShortcut = values[historyShortcutKey] ?: true,
        showDownloadsShortcut = values[downloadsShortcutKey] ?: true,
        lightBackground = decodeBackground(values[lightBackgroundKey]),
        darkBackground = decodeBackground(values[darkBackgroundKey]),
    )

    suspend fun setGlass(enabled: Boolean) { store.edit { it[glassKey] = enabled } }
    suspend fun setTheme(mode: ThemeMode) { store.edit { it[themeKey] = mode.name } }
    suspend fun setFollowSystem(follow: Boolean, systemDark: Boolean) {
        store.edit { values ->
            val current = decode(values)
            if (follow && current.theme != ThemeMode.SYSTEM) {
                values[themeKey] = ThemeMode.SYSTEM.name
                values[dayKey] = ThemePack.LIGHT.name
                values[nightKey] = ThemePack.DARK.name
            } else if (!follow && current.theme == ThemeMode.SYSTEM) {
                values[themeKey] = current.effectiveTheme(systemDark).name
            }
        }
    }
    suspend fun chooseTheme(pack: ThemePack, systemDark: Boolean) {
        store.edit { values ->
            val key = if (decode(values).theme != ThemeMode.SYSTEM) themeKey else if (systemDark) nightKey else dayKey
            values[key] = pack.name
        }
    }
    suspend fun bindTheme(slot: SystemThemeSlot, pack: ThemePack) {
        store.edit { it[if (slot == SystemThemeSlot.DAY) dayKey else nightKey] = pack.name }
    }
    suspend fun setAccent(value: AccentMode) { store.edit { it[accentKey] = value.name } }
    suspend fun setAlphabet(value: Boolean) { store.edit { it[alphabetKey] = value } }
    suspend fun setWriteFileTags(value: Boolean) { store.edit { it[writeTagsKey] = value } }
    suspend fun setBilibiliEnabled(value: Boolean) { store.edit { it[bilibiliKey] = value } }
    suspend fun setHistoryShortcut(value: Boolean) { store.edit { it[historyShortcutKey] = value } }
    suspend fun setDownloadsShortcut(value: Boolean) { store.edit { it[downloadsShortcutKey] = value } }
    internal suspend fun setBackground(pack: ThemePack, value: ThemeBackground?) {
        store.edit {
            val key = if (pack == ThemePack.LIGHT) lightBackgroundKey else darkBackgroundKey
            if (value == null) it.remove(key)
            else it[key] = listOf(value.file, value.blur, value.visibility, value.surfaceOpacity).joinToString(",")
        }
    }
    internal suspend fun tuneBackground(pack: ThemePack, expectedFile: String, blur: Int? = null,
        visibility: Int? = null, surfaceOpacity: Int? = null) {
        store.edit {
            val key = if (pack == ThemePack.LIGHT) lightBackgroundKey else darkBackgroundKey
            val old = decodeBackground(it[key])?.takeIf { it.file == expectedFile } ?: return@edit
            it[key] = listOf(old.file, blur?.coerceIn(0, 60) ?: old.blur, visibility?.coerceIn(0, 100) ?: old.visibility,
                surfaceOpacity?.coerceIn(0, 100) ?: old.surfaceOpacity).joinToString(",")
        }
    }
    suspend fun setLibraryOrder(value: List<LibraryCategory>, hidden: Set<LibraryCategory> = emptySet()) {
        require(value.any { it !in hidden })
        store.edit {
            it[orderKey] = value.distinct().joinToString(",") { item -> item.name }
            it[hiddenLibraryKey] = hidden.joinToString(",") { item -> item.name }
        }
    }
    suspend fun recordAudioPermission(granted: Boolean) { store.edit { it[audioDeniedKey] = !granted } }
    internal suspend fun setLauncherIcon(mode: LauncherIconMode) { store.edit { it[launcherIconKey] = mode.name } }
}
