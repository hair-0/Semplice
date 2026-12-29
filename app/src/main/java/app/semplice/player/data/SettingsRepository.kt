package app.semplice.player.data

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.Json
import java.util.UUID
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.semplice.player.library.LibraryCategory
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsStore by preferencesDataStore(
    name = "semplice_settings", produceMigrations = { listOf(ZetaDefaults, LibraryCategoriesMigration) })

// A missing key on an installed device can be an intentional choice, e.g. no wallpaper.
// Populate only an empty store. A restored sparse v1–6 archive keeps the old decoder defaults.
internal object ZetaDefaults : DataMigration<Preferences> {
    private val initialized = booleanPreferencesKey("zeta_defaults_initialized")
    private val encoding = Json { encodeDefaults = true }
    override suspend fun shouldMigrate(currentData: Preferences) = currentData[initialized] != true
    override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().apply {
        if (asMap().isEmpty()) applyAppearance(this)
        this[initialized] = true
    }
    fun applyAppearance(target: androidx.datastore.preferences.core.MutablePreferences) = with(target) {
        val defaults = AppSettings()
        listOf("theme_mode", "day_theme", "night_theme", "theme_accent", "app_font", "app_corners",
            "discover_hidden").forEach { remove(stringPreferencesKey(it)) }
        listOf("glass", "dynamic_color", "songs_history_shortcut", "songs_downloads_shortcut")
            .forEach { remove(booleanPreferencesKey(it)) }
        this[intPreferencesKey("app_font_percent")] = defaults.fontPercent
        this[stringPreferencesKey("visual_style")] = encoding.encodeToString(defaults.visual)
        this[stringPreferencesKey("theme_background_light")] = requireNotNull(defaults.lightBackground).encoded()
        this[stringPreferencesKey("theme_background_dark")] = requireNotNull(defaults.darkBackground).encoded()
        this[stringPreferencesKey("library_default")] = defaults.defaultLibrary.name
        this[stringPreferencesKey("library_category_order")] = defaults.libraryOrder.joinToString(",") { it.name }
        this[stringPreferencesKey("library_hidden_categories")] = defaults.hiddenLibraryCategories.joinToString(",") { it.name }
        this[stringPreferencesKey("discover_modules")] = defaults.discoverOrder.joinToString(",") { it.name }
    }
    override suspend fun cleanUp() = Unit
}

private fun ThemeBackground.encoded() = listOf(file, blur, visibility, surfaceOpacity, speed,
    fit.name, focusX, focusY, zoom).joinToString(",")
enum class StartPage { SONGS, LIBRARY, EXPLORE, SETTINGS, LAST }
@Serializable enum class WallpaperFit { CROP, FIT, EXTEND, STRETCH, CUSTOM }


@Serializable
enum class ThemeMode {
    SYSTEM, LIGHT, DARK;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

enum class ShareMode { NAME, LINK, FILE }

enum class LauncherIconMode { LIGHT, DARK, MIKU }
@Serializable
enum class ThemePack { LIGHT, DARK }
@Serializable
enum class AccentMode { BLUE, PURPLE, TEAL, WALLPAPER }
enum class SystemThemeSlot { DAY, NIGHT }

enum class BackgroundKind { IMAGE, VIDEO, ANIMATION, GRADIENT }
internal val backgroundFile = Regex("[a-f0-9]{32}\\.(?:png|gif|webp|mp4)")
internal val gradientKeys = listOf("flow-ocean", "flow-dusk", "flow-meadow", "flow-orchid")
internal val epsilonWallpaper = ThemeBackground("flow-orchid", blur = 0, visibility = 70, surfaceOpacity = 60)

@Serializable
data class ThemeBackground(val file: String, val blur: Int = 12, val visibility: Int = 45, val surfaceOpacity: Int = 80,
    val speed: Int = 100, val fit: WallpaperFit = WallpaperFit.CROP, val focusX: Int = 5_000,
    val focusY: Int = 5_000, val zoom: Int = 100) {
    init {
        require(focusX in 0..10_000 && focusY in 0..10_000 && zoom in 100..400)
        require(file in gradientKeys || backgroundFile.matches(file))
        require(blur in 0..60 && visibility in 0..100 && surfaceOpacity in 0..100 && speed in 50..200)
    }
    val kind get() = when {
        file in gradientKeys -> BackgroundKind.GRADIENT
        file.endsWith(".mp4") -> BackgroundKind.VIDEO
        file.endsWith(".png") -> BackgroundKind.IMAGE
        else -> BackgroundKind.ANIMATION
    }
    val asset get() = file.takeUnless { kind == BackgroundKind.GRADIENT }
}

internal fun decodeBackground(raw: String?): ThemeBackground? {
    val fields = raw?.split(',') ?: return null
    if ((fields.size !in 4..5 && fields.size != 9) || (fields[0] !in gradientKeys && !backgroundFile.matches(fields[0]))) return null
    return ThemeBackground(fields[0], fields[1].toIntOrNull()?.coerceIn(0, 60) ?: 12,
        fields[2].toIntOrNull()?.coerceIn(0, 100) ?: 45, fields[3].toIntOrNull()?.coerceIn(0, 100) ?: 80,
        fields.getOrNull(4)?.toIntOrNull()?.coerceIn(50, 200) ?: 100,
        WallpaperFit.entries.find { it.name == fields.getOrNull(5) } ?: WallpaperFit.CROP,
        fields.getOrNull(6)?.toIntOrNull()?.coerceIn(0, 10_000) ?: 5_000,
        fields.getOrNull(7)?.toIntOrNull()?.coerceIn(0, 10_000) ?: 5_000,
        fields.getOrNull(8)?.toIntOrNull()?.coerceIn(100, 400) ?: 100)
}

@Serializable
enum class FontChoice { SYSTEM, SANS, SERIF }
@Serializable
enum class CornerChoice(val radius: Int) { SMALL(8), STANDARD(16), LARGE(24) }

@Serializable
data class ThemeAppearance(
    val glass: Boolean,
    val theme: ThemeMode,
    val dayTheme: ThemePack,
    val nightTheme: ThemePack,
    val accent: AccentMode,
    val lightBackground: ThemeBackground? = null,
    val darkBackground: ThemeBackground? = null,
    val font: FontChoice = FontChoice.SYSTEM,
    val fontPercent: Int = 100,
    val corners: CornerChoice = CornerChoice.STANDARD,
    val visual: VisualStyle = VisualStyle(inlineShortcuts = false, cards = CardTuning(material = SurfaceMaterial.SOLID)),
) {
    val files get() = setOfNotNull(lightBackground?.asset, darkBackground?.asset) + visual.assetFiles
}

private val VisualStyle.assetFiles get() =
    (listOf(chinese, english, numbers) + typeOverrides.values.flatMap { listOfNotNull(it.english, it.chinese) })
        .filter { it.endsWith(".font") } + wallpapers.values.mapNotNull { it.asset } + setOfNotNull(banner.custom)

@Serializable
data class ThemePreset(val id: String, val name: String, val style: ThemeAppearance)

private val epsilonVisual = VisualStyle(globalWallpaper = true, english = "crimson", chinese = "lxgw",
    cards = CardTuning(radius = 25), banner = PixelSceneOptions(visible = false))

private val zetaVisual = epsilonVisual.copy(
    material = SurfaceMaterial.LIQUID, miniHeight = 68, miniControls = 40, playerLayout = PlayerLayout.IMMERSIVE,
    coverPresentation = CoverPresentation.VINYL, vinylSpectrum = true, spectrumStyle = SpectrumStyle.BARS,
    lyricsScale = 90, seekStyle = 2, lyricEffects = setOf("SMOOTH", "FADE", "SCALE", "WAVE", "KARAOKE"))
private val zetaLibrary = listOf(LibraryCategory.ALBUMS, LibraryCategory.FAVORITES,
    LibraryCategory.ARTISTS, LibraryCategory.FOLDERS, LibraryCategory.PLAYLISTS, LibraryCategory.DOWNLOADS)
private val zetaExplore = listOf(DiscoverModule.BILIBILI, DiscoverModule.YOUTUBE, DiscoverModule.LYRICS,
    DiscoverModule.AI, DiscoverModule.BATCH, DiscoverModule.STATS, DiscoverModule.AI_STATS)

data class AppSettings(
    val glass: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dayTheme: ThemePack = ThemePack.LIGHT,
    val nightTheme: ThemePack = ThemePack.DARK,
    val accent: AccentMode = AccentMode.BLUE,
    val audioPermissionDeniedBefore: Boolean = false,
    val launcherIcon: LauncherIconMode = LauncherIconMode.LIGHT,
    val libraryOrder: List<LibraryCategory> = zetaLibrary,
    val hiddenLibraryCategories: Set<LibraryCategory> = setOf(LibraryCategory.DOWNLOADS),
    val alphabet: Boolean = true,
    val writeFileTags: Boolean = false,
    val youtubeEnabled: Boolean = false,
    val bilibiliEnabled: Boolean = false,
    val shareMode: ShareMode = ShareMode.NAME,
    val recordHistory: Boolean = true,
    val downloadAuthor: Boolean = true,
    val downloadCover: Boolean = true,
    val startupUpdates: Boolean = false,
    val showHistoryShortcut: Boolean = true,
    val showDownloadsShortcut: Boolean = true,
    val startPage: StartPage = StartPage.SONGS,
    val loaded: Boolean = false,
    val lightBackground: ThemeBackground? = epsilonWallpaper,
    val darkBackground: ThemeBackground? = epsilonWallpaper.copy(file = "flow-ocean"),
    val font: FontChoice = FontChoice.SYSTEM,
    val fontPercent: Int = 95,
    val corners: CornerChoice = CornerChoice.STANDARD,
    val visual: VisualStyle = zetaVisual,
    val themePresets: List<ThemePreset> = emptyList(),
    val hiddenLyricSources: Set<String> = setOf("QQ"),
    val lyricsEnabled: Boolean = false,
    val infoEnabled: Boolean = false,
    val infoNetwork: String = "ASK",
    val longPress: Boolean = true,
    val queueNumbers: Boolean = true,
    val defaultLibrary: LibraryCategory = LibraryCategory.ALBUMS,
    val discoverOrder: List<DiscoverModule> = zetaExplore,
    val disabledModules: Set<DiscoverModule> = emptySet(),
    val hiddenModules: Set<DiscoverModule> = emptySet(),
) {
    fun sourceEnabled(id: String) = when (id) { "bilibili" -> bilibiliEnabled; "youtube" -> youtubeEnabled; else -> app.semplice.player.script.ScriptRegistry.active(id, "network") }
    fun snapshot() = ThemeAppearance(glass, theme, dayTheme, nightTheme, accent, lightBackground, darkBackground,
        font, fontPercent, corners, visual)
    val material get() = visual.material ?: if (glass) SurfaceMaterial.LIQUID else SurfaceMaterial.SOLID
    val visibleLibraryCategories get() = libraryOrder.filterNot { it in hiddenLibraryCategories }.ifEmpty { libraryOrder.take(1) }
    fun background(pack: ThemePack, page: StylePage = StylePage.GLOBAL): ThemeBackground? =
        if (page == StylePage.PLAYER || page == StylePage.LYRICS) snapshot().resolvePage(page, pack).wallpaper
        else (if (visual.globalWallpaper || page == StylePage.GLOBAL) null else visual.wallpapers["$page/$pack"])
            ?: if (pack == ThemePack.LIGHT) lightBackground else darkBackground
    fun effectiveTheme(systemDark: Boolean) = when (theme) {
        ThemeMode.LIGHT -> ThemePack.LIGHT
        ThemeMode.DARK -> ThemePack.DARK
        ThemeMode.SYSTEM -> if (systemDark) nightTheme else dayTheme
    }
}

internal fun libraryOrder(raw: String?) =
    (raw.orEmpty().split(',').mapNotNull { name -> LibraryCategory.entries.firstOrNull { it.name == name } } +
        LibraryCategory.entries).distinct()

/** Older alpha configurations omit PLAYLISTS. Preserve custom ordering and
 * hidden categories, and do not rewrite the user's wallpaper or theme presets. */
internal object LibraryCategoriesMigration : DataMigration<Preferences> {
    private val order = stringPreferencesKey("library_category_order")
    private val hidden = stringPreferencesKey("library_hidden_categories")
    private val selected = stringPreferencesKey("library_default")

    override suspend fun shouldMigrate(currentData: Preferences) =
        currentData[order] != null && migrate(currentData) != currentData

    override suspend fun migrate(currentData: Preferences) = currentData.toMutablePreferences().apply { normalize(this) }
    override suspend fun cleanUp() = Unit

    fun normalize(prefs: androidx.datastore.preferences.core.MutablePreferences) = with(prefs) {
        val ordered = libraryOrder(this[order])
        val disabled = this[hidden].orEmpty().split(',').toSet()
        val visible = ordered.firstOrNull { it.name !in disabled } ?: LibraryCategory.ALBUMS
        this[order] = ordered.joinToString(",") { it.name }
        this[hidden] = ordered.filter { it.name in disabled && it != visible }.joinToString(",") { it.name }
        this[selected] = ordered.firstOrNull { it.name == this[selected] && it.name !in disabled }?.name ?: visible.name
        Unit
    }
}

class SettingsRepository internal constructor(private val store: androidx.datastore.core.DataStore<Preferences>) {
    constructor(context: Context) : this(context.settingsStore)
    private val glassKey = booleanPreferencesKey("glass")
    private val dynamicKey = booleanPreferencesKey("dynamic_color")
    private val themeKey = stringPreferencesKey("theme_mode")
    private val dayKey = stringPreferencesKey("day_theme")
    private val nightKey = stringPreferencesKey("night_theme")
    private val accentKey = stringPreferencesKey("theme_accent")
    private val audioDeniedKey = booleanPreferencesKey("audio_permission_denied_before")
    private val launcherIconKey = stringPreferencesKey("launcher_icon")
    private val fontKey = stringPreferencesKey("app_font")
    private val scaleKey = intPreferencesKey("app_font_percent")
    private val cornersKey = stringPreferencesKey("app_corners")
    private val presetsKey = stringPreferencesKey("theme_presets")
    private val workflowKey = stringPreferencesKey("ai_workflow_preferences")
    private fun workflowPrefs(raw: String?) = raw?.let {
        runCatching { themeJson.decodeFromString<app.semplice.player.ai.WorkflowPreferences>(it) }.getOrNull()
    } ?: app.semplice.player.ai.WorkflowPreferences()
    internal val workflowPreferences get() = store.data.map { workflowPrefs(it[workflowKey]) }
    internal suspend fun editWorkflow(change: (app.semplice.player.ai.WorkflowPreferences) -> app.semplice.player.ai.WorkflowPreferences) {
        store.edit { it[workflowKey] = themeJson.encodeToString(change(workflowPrefs(it[workflowKey]))) }
    }
    private val visualKey = stringPreferencesKey("visual_style")
    private val defaultKey = stringPreferencesKey("library_default")
    private val hiddenLyricsKey = stringPreferencesKey("hidden_lyric_sources")
    private val infoEnabledKey = booleanPreferencesKey("info_enabled")
    private val infoNetworkKey = stringPreferencesKey("info_network")
    private val restoreInfoKey = stringPreferencesKey("pending_info_restore")
    internal suspend fun pendingInfo() = store.data.first()[restoreInfoKey]
    private val lookupKey = booleanPreferencesKey("direct_lyrics")
    private val longPressKey = booleanPreferencesKey("row_long_press")
    private val queueNumbersKey = booleanPreferencesKey("queue_numbers")
    private val disabledKey = stringPreferencesKey("disabled_extensions")
    private val modulesKey = stringPreferencesKey("discover_modules")
    private val hiddenModulesKey = stringPreferencesKey("discover_hidden")
    private val themeJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val orderKey = stringPreferencesKey("library_category_order")
    private val hiddenLibraryKey = stringPreferencesKey("library_hidden_categories")
    private val alphabetKey = booleanPreferencesKey("song_alphabet")
    private val writeTagsKey = booleanPreferencesKey("write_file_tags")
    private val youtubeKey = booleanPreferencesKey("youtube_enabled")
    private val bilibiliKey = booleanPreferencesKey("bilibili_enabled")
    private val shareKey = stringPreferencesKey("share_mode")
    private val authorKey = booleanPreferencesKey("download_author")
    private val coverKey = booleanPreferencesKey("download_cover")
    private val recordHistoryKey = booleanPreferencesKey("record_history")
    private val startPageKey = stringPreferencesKey("start_page")
    private val startupUpdatesKey = booleanPreferencesKey("startup_updates")
    private val historyShortcutKey = booleanPreferencesKey("songs_history_shortcut")
    private val downloadsShortcutKey = booleanPreferencesKey("songs_downloads_shortcut")
    private val lightBackgroundKey = stringPreferencesKey("theme_background_light")
    private val darkBackgroundKey = stringPreferencesKey("theme_background_dark")
    private val savedSettings = store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map(::decode)

    val settings = kotlinx.coroutines.flow.combine(savedSettings, app.semplice.player.script.ScriptRegistry.packages) { saved, installed ->
        val enabled = installed.filter { it.readyToRun }.associate { it.manifest.id to it.permissions }
        fun allowed(id: String, perm: String) = enabled[id]?.contains(perm) == true
        saved.copy(youtubeEnabled = allowed("youtube", "network"),
            bilibiliEnabled = allowed("bilibili", "network"),
            lyricsEnabled = allowed("online-lyrics", "lyrics"),
            disabledModules = if (allowed("listening-statistics", "statistics")) saved.disabledModules - DiscoverModule.STATS else saved.disabledModules + DiscoverModule.STATS)
    }

    private val backupFlags get() = listOf(glassKey, dynamicKey, alphabetKey, writeTagsKey, youtubeKey, bilibiliKey, recordHistoryKey, startupUpdatesKey, historyShortcutKey, downloadsShortcutKey, authorKey, coverKey, infoEnabledKey, lookupKey, longPressKey, queueNumbersKey)
    private val backupStrings get() = listOf(startPageKey, themeKey, dayKey, nightKey, accentKey, launcherIconKey, fontKey, cornersKey, presetsKey, workflowKey, visualKey, defaultKey, hiddenLyricsKey, disabledKey, modulesKey, hiddenModulesKey, orderKey, hiddenLibraryKey, shareKey, lightBackgroundKey, darkBackgroundKey)
    private val backupNumber get() = listOf(scaleKey)
    private val restoreUserKey = stringPreferencesKey("pending_delta_restore")
    internal suspend fun pendingUserPreferences() = store.data.first()[restoreUserKey]
    private val pendingProfiles = stringPreferencesKey("pending_profile_restore")
    internal suspend fun pendingProfiles() = store.data.first()[pendingProfiles]
    private val restoreLocaleKey = stringPreferencesKey("pending_locale_restore")
    internal suspend fun pendingLocale() = store.data.first()[restoreLocaleKey]
    private val restoreEffectsKey = stringPreferencesKey("pending_effects_restore")
    internal suspend fun pendingEffects() = store.data.first()[restoreEffectsKey]
    internal suspend fun finishRestore() {
        store.edit { it.remove(pendingProfiles); it.remove(restoreUserKey); it.remove(restoreLocaleKey); it.remove(restoreEffectsKey); it.remove(restoreInfoKey) }
    }

    internal suspend fun exportValues(): Map<String, String> {
        val values = store.data.first()
        return buildMap {
            backupFlags.forEach { k -> values[k]?.let { put(k.name, it.toString()) } }
            backupNumber.forEach { k -> values[k]?.let { put(k.name, it.toString()) } }
            backupStrings.forEach { k -> values[k]?.let { put(k.name, it) } }
        }
    }
    private fun putBackup(values: androidx.datastore.preferences.core.MutablePreferences, data: Map<String, String>) {
        require(data.size <= 100 && data.values.sumOf(String::length) <= 2_000_000)
        require(data.keys.all { name -> (backupFlags + backupNumber + backupStrings).any { it.name == name } })
        backupFlags.forEach { k -> data[k.name]?.let { values[k] = it.toBooleanStrict() } ?: values.remove(k) }
        backupNumber.forEach { k -> data[k.name]?.let { values[k] = it.toInt() } ?: values.remove(k) }
        backupStrings.forEach { k -> data[k.name]?.let { values[k] = it } ?: values.remove(k) }
        listOf(lightBackgroundKey, darkBackgroundKey).forEach { key ->
            data[key.name]?.let { requireNotNull(decodeBackground(it)) }
        }
        data[visualKey.name]?.let { themeJson.decodeFromString<VisualStyle>(it) }
        data[presetsKey.name]?.let { themeJson.decodeFromString<List<ThemePreset>>(it) }
        data[workflowKey.name]?.let { themeJson.decodeFromString<app.semplice.player.ai.WorkflowPreferences>(it) }
        LibraryCategoriesMigration.normalize(values)
    }
    internal fun assetsFor(data: Map<String, String>): Set<String> {
        val temp = androidx.datastore.preferences.core.mutablePreferencesOf()
        putBackup(temp, data)
        val value = decode(temp)
        return value.snapshot().files + value.themePresets.flatMap { it.style.files }
    }

    // Deleting files needs a complete snapshot. The UI may show defaults on read errors
    // or skip a broken preset, either of which can hide a reference to a live asset.
    internal suspend fun storedAppearanceFiles(): Set<String> {
        val values = store.data.first()
        return buildSet {
            for (key in listOf(lightBackgroundKey, darkBackgroundKey)) {
                val raw = values[key] ?: continue
                requireNotNull(decodeBackground(raw)).asset?.let { add(it) }
            }
            values[visualKey]?.let { addAll(themeJson.decodeFromString<VisualStyle>(it).assetFiles) }
            values[presetsKey]?.let { raw ->
                themeJson.decodeFromString<List<ThemePreset>>(raw).forEach { addAll(it.style.files) }
            }
        }
    }

    internal suspend fun restoreValues(data: Map<String, String>, profiles: String, locale: String?, effects: String? = null, associations: String? = null, userPreferences: String? = null) {
        store.edit {
            putBackup(it, data); it[pendingProfiles] = profiles
            if (userPreferences == null) it.remove(restoreUserKey) else it[restoreUserKey] = userPreferences
            if (associations == null) it.remove(restoreInfoKey) else it[restoreInfoKey] = associations
            // Network grants are device-local. A restore never grants consent.
            it.remove(infoNetworkKey)
            if (locale == null) it.remove(restoreLocaleKey) else it[restoreLocaleKey] = locale
            if (effects == null) it.remove(restoreEffectsKey) else it[restoreEffectsKey] = effects
        }
    }

    private fun decode(values: androidx.datastore.preferences.core.Preferences) = AppSettings(
        loaded = true,
        startPage = StartPage.entries.find { it.name == values[startPageKey] } ?: StartPage.SONGS,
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
        youtubeEnabled = (values[youtubeKey] ?: false),
        bilibiliEnabled = (values[bilibiliKey] ?: false),
        shareMode = ShareMode.entries.firstOrNull { it.name == values[shareKey] } ?: ShareMode.NAME,
        downloadAuthor = values[authorKey] ?: true, downloadCover = values[coverKey] ?: true,
        recordHistory = values[recordHistoryKey] ?: true,
        startupUpdates = values[startupUpdatesKey] ?: false,
        showHistoryShortcut = values[historyShortcutKey] ?: true,
        showDownloadsShortcut = values[downloadsShortcutKey] ?: true,
        lightBackground = decodeBackground(values[lightBackgroundKey]),
        darkBackground = decodeBackground(values[darkBackgroundKey]),
        font = FontChoice.entries.firstOrNull { it.name == values[fontKey] } ?: FontChoice.SYSTEM,
        fontPercent = (values[scaleKey] ?: 100).coerceIn(80, 150),
        corners = CornerChoice.entries.firstOrNull { it.name == values[cornersKey] } ?: CornerChoice.STANDARD,
        themePresets = decodePresets(values[presetsKey]),
        visual = (values[visualKey]?.let { runCatching { themeJson.decodeFromString<VisualStyle>(it) }.getOrNull() } ?: epsilonVisual).normalizedCoverStyle().withPlayerDefaults().let {
            if (it.material == null && values[glassKey] == false) it.copy(material = SurfaceMaterial.SOLID) else it
        },
        hiddenLyricSources = (values[hiddenLyricsKey] ?: "QQ").split(',').filter(String::isNotEmpty).toSet(),
        lyricsEnabled = (values[lookupKey] ?: false),
        // The earlier permission covered manually opened profiles only, not visible artist photos.
        infoNetwork = when (values[infoNetworkKey]) {
            "ALLOW_IMAGES" -> "ALLOW"
            "DENY" -> "DENY"
            else -> "ASK"
        },
        longPress = values[longPressKey] ?: true,
        queueNumbers = values[queueNumbersKey] ?: true,
        defaultLibrary = LibraryCategory.entries.find { it.name == values[defaultKey] } ?: LibraryCategory.ALBUMS,
        discoverOrder = restoredOrder(values[modulesKey], DiscoverModule.entries),
        disabledModules = DiscoverModule.entries.filter { it.name in values[disabledKey].orEmpty().split(',') }.toSet(),
        hiddenModules = DiscoverModule.entries.filter { it.name in values[hiddenModulesKey].orEmpty().split(',') }.toSet(),
    )

    suspend fun setGlass(enabled: Boolean) = editVisual {
        it.copy(material = if (enabled) SurfaceMaterial.LIQUID else SurfaceMaterial.SOLID)
    }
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
    suspend fun setYoutubeEnabled(value: Boolean) { store.edit { it[youtubeKey] = value } }
    suspend fun setBilibiliEnabled(value: Boolean) { store.edit { it[bilibiliKey] = value } }
    suspend fun setShareMode(value: ShareMode) { store.edit { it[shareKey] = value.name } }
    suspend fun setDownloadMetadata(cover: Boolean, value: Boolean) { store.edit { it[if (cover) coverKey else authorKey] = value } }
    suspend fun setRecordHistory(value: Boolean) { store.edit { it[recordHistoryKey] = value } }
    suspend fun setStartPage(value: StartPage) { store.edit { it[startPageKey] = value.name } }
    suspend fun setStartupUpdates(value: Boolean) { store.edit { it[startupUpdatesKey] = value } }
    suspend fun setHistoryShortcut(value: Boolean) { store.edit { it[historyShortcutKey] = value } }
    suspend fun setDownloadsShortcut(value: Boolean) { store.edit { it[downloadsShortcutKey] = value } }
    internal suspend fun commitPage(page: StylePage, expected: PageEdit, edit: PageEdit) {
        store.edit { values ->
            val current = decode(values).snapshot()
            check(current.editPage(page) == expected) { "Page changed during editing" }
            val next = edit.applyTo(current, page)
            values[visualKey] = themeJson.encodeToString(next.visual)
            if (page == StylePage.GLOBAL) {
                next.lightBackground?.let { values[lightBackgroundKey] = it.encoded() } ?: values.remove(lightBackgroundKey)
                next.darkBackground?.let { values[darkBackgroundKey] = it.encoded() } ?: values.remove(darkBackgroundKey)
            }
        }
    }

    internal suspend fun setBackground(pack: ThemePack, value: ThemeBackground?, page: StylePage = StylePage.GLOBAL) {
        if (page != StylePage.GLOBAL) {
            editVisual { style ->
                val selected = if (page != StylePage.PLAYER) style.playerBackgrounds
                    else style.playerBackgrounds + (pack.name to PlayerBackground(
                        if (value == null) BackgroundSource.GLOBAL else BackgroundSource.CUSTOM,
                        style.playerBackgrounds[pack.name]?.color))
                style.copy(playerBackgrounds = selected, wallpapers = if (value == null) style.wallpapers - "$page/$pack"
                    else style.wallpapers + ("$page/$pack" to value))
            }
            return
        }
        store.edit {
            val key = if (pack == ThemePack.LIGHT) lightBackgroundKey else darkBackgroundKey
            if (value == null) it.remove(key)
            else it[key] = value.encoded()
        }
    }
    internal suspend fun tuneBackground(pack: ThemePack, expectedFile: String, blur: Int? = null,
        visibility: Int? = null, surfaceOpacity: Int? = null, page: StylePage = StylePage.GLOBAL, speed: Int? = null,
        framing: ThemeBackground? = null) {
        fun adjusted(old: ThemeBackground) = old.copy(blur = blur?.coerceIn(0, 60) ?: old.blur,
            visibility = visibility?.coerceIn(0, 100) ?: old.visibility,
            surfaceOpacity = surfaceOpacity?.coerceIn(0, 100) ?: old.surfaceOpacity,
            speed = speed?.coerceIn(50, 200) ?: old.speed,
            fit = framing?.fit ?: old.fit, focusX = framing?.focusX ?: old.focusX,
            focusY = framing?.focusY ?: old.focusY, zoom = framing?.zoom ?: old.zoom)
        if (page != StylePage.GLOBAL) {
            editVisual { style ->
                val key = "$page/$pack"
                val old = style.wallpapers[key]
                if (old == null || old.file != expectedFile) style else style.copy(wallpapers = style.wallpapers +
                    (key to adjusted(old)))
            }
            return
        }
        store.edit {
            val key = if (pack == ThemePack.LIGHT) lightBackgroundKey else darkBackgroundKey
            val old = decodeBackground(it[key])?.takeIf { it.file == expectedFile } ?: return@edit
            it[key] = adjusted(old).encoded()
        }
    }
    private fun decodePresets(raw: String?): List<ThemePreset> = raw?.let {
        runCatching { themeJson.parseToJsonElement(it).jsonArray }.getOrNull()
    }.orEmpty().mapNotNull { encoded ->
        runCatching {
            val row = themeJson.decodeFromJsonElement(ThemePreset.serializer(), encoded)
            val saved = encoded.jsonObject["style"]?.jsonObject?.get("visual")?.jsonObject
            val style = row.style.visual.normalizedCoverStyle().withPlayerDefaults()
            row.copy(style = row.style.copy(visual = style.copy(
                inlineShortcuts = if (saved?.containsKey("inlineShortcuts") == true) style.inlineShortcuts else false,
                cards = if (saved?.get("cards")?.jsonObject?.containsKey("material") == true) style.cards
                    else style.cards.copy(material = SurfaceMaterial.SOLID))))
        }.getOrNull()
    }.distinctBy(ThemePreset::id).map { row ->
        val style = row.style
        row.copy(style = style.copy(
            lightBackground = style.lightBackground?.let { decodeBackground(it.encoded()) },
            darkBackground = style.darkBackground?.let { decodeBackground(it.encoded()) },
            fontPercent = style.fontPercent.coerceIn(80, 150)))
    }


    internal suspend fun setFont(value: FontChoice) { store.edit { it[fontKey] = value.name } }
    internal suspend fun setFontPercent(value: Int) { store.edit { it[scaleKey] = value.coerceIn(80, 150) } }
    internal suspend fun setCorners(value: CornerChoice) { store.edit { it[cornersKey] = value.name } }
    internal suspend fun editVisual(change: (VisualStyle) -> VisualStyle) {
        store.edit {
            val style = change(decode(it).visual)
            it[visualKey] = themeJson.encodeToString(style)
            style.material?.let { mode -> it[glassKey] = mode != SurfaceMaterial.SOLID }
        }
    }
    suspend fun setLyricSource(source: String, enabled: Boolean) {
        store.edit { values ->
            val hidden = decode(values).hiddenLyricSources
            values[hiddenLyricsKey] = (if (enabled) hidden - source else hidden + source).joinToString(",")
        }
    }
    internal suspend fun setInfoNetwork(value: Boolean) { store.edit { it[infoNetworkKey] = if (value) "ALLOW_IMAGES" else "DENY" } }
    suspend fun setLyricsEnabled(value: Boolean) { store.edit { it[lookupKey] = value } }
    suspend fun setLongPress(value: Boolean) { store.edit { it[longPressKey] = value } }
    suspend fun setQueueNumbers(value: Boolean) { store.edit { it[queueNumbersKey] = value } }
    internal suspend fun resetAppearance() {
        store.edit { ZetaDefaults.applyAppearance(it) }
    }
    internal suspend fun setLocalModule(module: DiscoverModule, enabled: Boolean) {
        require(module in setOf(DiscoverModule.BATCH, DiscoverModule.STATS, DiscoverModule.AI_STATS))
        store.edit { data ->
            val disabled = decode(data).disabledModules
            data[disabledKey] = (if (enabled) disabled - module else disabled + module).joinToString(",") { it.name }
        }
    }
    suspend fun setModules(order: List<DiscoverModule>, hidden: Set<DiscoverModule>) {
        require(order.toSet() == DiscoverModule.entries.toSet())
        store.edit {
            it[modulesKey] = order.distinct().joinToString(",") { row -> row.name }
            it[hiddenModulesKey] = hidden.joinToString(",") { row -> row.name }
        }
    }

    internal suspend fun createPreset(name: String) {
        val title = name.trim().also { require(it.isNotBlank() && it.length <= 80) }
        store.edit {
            val current = decode(it)
            val added = ThemePreset(UUID.randomUUID().toString(), title, current.snapshot())
            it[presetsKey] = themeJson.encodeToString(current.themePresets + added)
        }
    }

    internal suspend fun editPreset(id: String, name: String? = null, replaceAppearance: Boolean = false, remove: Boolean = false) {
        val title = name?.trim()?.also { require(it.isNotBlank() && it.length <= 80) }
        store.edit {
            val current = decode(it)
            it[presetsKey] = themeJson.encodeToString(current.themePresets.mapNotNull { item ->
                if (item.id != id) item
                else if (remove) null
                else item.copy(name = title ?: item.name, style = if (replaceAppearance) current.snapshot() else item.style)
            })
        }
    }

    internal suspend fun applyPreset(id: String) {
        store.edit {
            val appearance = decodePresets(it[presetsKey]).firstOrNull { row -> row.id == id }?.style ?: return@edit
            it[glassKey] = appearance.glass
            it[themeKey] = appearance.theme.name
            it[dayKey] = appearance.dayTheme.name
            it[nightKey] = appearance.nightTheme.name
            it[accentKey] = appearance.accent.name
            it[fontKey] = appearance.font.name
            it[scaleKey] = appearance.fontPercent
            it[cornersKey] = appearance.corners.name
            it[visualKey] = themeJson.encodeToString(appearance.visual)
            appearance.lightBackground?.let { v -> it[lightBackgroundKey] = v.encoded() } ?: it.remove(lightBackgroundKey)
            appearance.darkBackground?.let { v -> it[darkBackgroundKey] = v.encoded() } ?: it.remove(darkBackgroundKey)
        }
    }

    suspend fun setLibraryOrder(value: List<LibraryCategory>, hidden: Set<LibraryCategory> = emptySet(),
        default: LibraryCategory? = null) {
        require(value.any { it !in hidden })
        store.edit {
            val preferred = default ?: decode(it).defaultLibrary
            it[defaultKey] = (preferred.takeIf { key -> key in value && key !in hidden } ?: value.first { key -> key !in hidden }).name
            it[orderKey] = value.distinct().joinToString(",") { item -> item.name }
            it[hiddenLibraryKey] = hidden.joinToString(",") { item -> item.name }
        }
    }
    suspend fun recordAudioPermission(granted: Boolean) { store.edit { it[audioDeniedKey] = !granted } }
    internal suspend fun setLauncherIcon(mode: LauncherIconMode) { store.edit { it[launcherIconKey] = mode.name } }
}
