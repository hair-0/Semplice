package app.semplice.player.design

import android.os.Build
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.RadioButton
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.RadioButtonDefaults
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.BuildConfig
import app.semplice.player.MainViewModel
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.size
import app.semplice.player.R
import app.semplice.player.data.AppSettings
import app.semplice.player.data.AccentMode
import app.semplice.player.data.LauncherIconMode
import app.semplice.player.data.SystemThemeSlot
import app.semplice.player.data.ThemeMode
import app.semplice.player.data.ThemePack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class SettingsPage(
    @StringRes val title: Int,
    @StringRes val summary: Int,
    val icon: Glyph,
) {
    PERMISSIONS(R.string.permissions, R.string.permissions_detail, Glyph.Permission),
    BACKUP(R.string.backup_settings, R.string.backup_hint, Glyph.Archive),
    STORAGE(R.string.storage_title, R.string.storage_cache, Glyph.Storage),
    BASIC(R.string.settings_basic, R.string.settings_basic_summary, Glyph.Preferences),
    THEME(R.string.appearance, R.string.settings_theme_summary, Glyph.Palette),
    PLUGINS(R.string.plugin_management, R.string.settings_plugins_summary, Glyph.Puzzle),
    AI(R.string.ai_tools, R.string.ai_settings_hint, Glyph.AudioAI),
    ABOUT(R.string.about, R.string.version_name, Glyph.Info),
    UPDATE(R.string.update_title, R.string.update_entry_detail, Glyph.Update),
    LOGS(R.string.local_log, R.string.local_log_hint, Glyph.Log),
    LICENSES(R.string.settings_licenses, R.string.settings_licenses_summary, Glyph.Book),
    LIST_DENSITY(R.string.song_layout_title, R.string.song_layout_title, Glyph.Density),
    LYRICS_STYLE(R.string.lyrics_personal, R.string.lyrics_personal, Glyph.LyricStyle),
    PIXEL(R.string.pixel_title, R.string.pixel_summary, Glyph.Pixel),
    DESKTOP(R.string.desktop_title, R.string.desktop_title, Glyph.Overlay),
    FOLDERS(R.string.folder_settings, R.string.folder_settings_hint, Glyph.Folder),
    BACKGROUND(R.string.wallpaper_title, R.string.wallpaper_hint, Glyph.Wallpaper),
    FONTS(R.string.font_settings, R.string.english_font, Glyph.Font),
    PAGES(R.string.page_appearance, R.string.page_scope, Glyph.Pages),
    CARDS(R.string.global_cards, R.string.card_opacity, Glyph.Cards),
    MINI(R.string.mini_settings, R.string.mini_size, Glyph.Mini),
    VISUALS(R.string.general_appearance, R.string.appearance_preview, Glyph.Controls),
    PRESETS(R.string.theme_presets, R.string.theme_preset_empty, Glyph.Layers),
}

internal val visualPages = listOf(SettingsPage.FONTS, SettingsPage.CARDS, SettingsPage.MINI, SettingsPage.PAGES, SettingsPage.VISUALS)

private val rootSections = listOf(SettingsPage.BASIC, SettingsPage.THEME, SettingsPage.PERMISSIONS, SettingsPage.PLUGINS, SettingsPage.BACKUP, SettingsPage.STORAGE, SettingsPage.ABOUT)

@Composable
internal fun SettingsScene(
    page: SettingsPage?, model: MainViewModel, settings: AppSettings, bottom: Dp,
    onOpen: (SettingsPage) -> Unit, onBack: () -> Unit, onPermissions: () -> Unit, onImport: () -> Unit,
) {
    var choosingSlot by rememberSaveable { mutableStateOf<SystemThemeSlot?>(null) }
    var choosingAccent by rememberSaveable { mutableStateOf(false) }
    var choosingLanguage by rememberSaveable { mutableStateOf(false) }
    var choosingText by rememberSaveable { mutableStateOf(false) }
    if (choosingText) SongLanguageDialog(model, null) { choosingText = false }
    var choosingIcon by rememberSaveable { mutableStateOf(false) }
    val language = AppLanguage.current()
    val uriHandler = LocalUriHandler.current
    val colors = MaterialTheme.colors
    val aiEnabled by model.aiEnabled.collectAsStateWithLifecycle()

    TopLine(stringResource(page?.title ?: R.string.settings), if (page == null) null else onBack)
    if (page == SettingsPage.PIXEL || page == SettingsPage.LIST_DENSITY || page == SettingsPage.LYRICS_STYLE || page == SettingsPage.DESKTOP) {
        TrackedColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, bottom + 12.dp)) {
            item { Column {
                when (page) {
                    SettingsPage.PIXEL -> PixelSettings(model, settings.visual.banner)
                    SettingsPage.LIST_DENSITY -> LibraryDisplayOptions(model)
                    SettingsPage.LYRICS_STYLE -> LyricDisplayOptions(model)
                    else -> DesktopLyricsOptions(model)
                }
            } }
        }
        return
    }
    if (page != null && page in visualPages) {
        VisualOptionsScene(model, settings, bottom, page)
        return
    }
    if (page == SettingsPage.PRESETS) {
        ThemePresetsScene(model, settings, bottom)
        return
    }
    if (page == SettingsPage.BACKUP || page == SettingsPage.STORAGE) { BackupAndStorage(model, bottom, page == SettingsPage.BACKUP); return }
    if (page == SettingsPage.AI) {
        AiSettingsScene(model, bottom)
        return
    }
    if (page == SettingsPage.UPDATE) {
        UpdateScene(model.updates, bottom)
        return
    }
    if (page == SettingsPage.LOGS) { LogScene(model, bottom); return }
    if (page == SettingsPage.LICENSES) {
        LicensesScene(bottom)
        return
    }
    if (page == SettingsPage.FOLDERS) {
        FolderSettings(model, bottom, onPermissions)
        return
    }
    if (page == SettingsPage.BACKGROUND) {
        ThemeBackgroundScene(model, settings, bottom)
        return
    }
    TrackedColumn(contentPadding = PaddingValues(top = 8.dp, bottom = bottom + 8.dp),
        modifier = Modifier.testTag("settings-" + (page?.name ?: "root"))) {
        when (page) {
            null -> items(rootSections.size) { index ->
                val section = rootSections[index]
                SettingRow(
                    stringResource(section.title),
                    if (section == SettingsPage.ABOUT) stringResource(R.string.version_name, BuildConfig.VERSION_NAME)
                        else stringResource(section.summary),
                    section.icon,
                    "settings-open-" + section.name,
                ) { onOpen(section) }
            }
            SettingsPage.PERMISSIONS -> item {
                val hasPermission by model.library.hasPermission.collectAsStateWithLifecycle()
                SettingRow(
                    stringResource(R.string.settings_audio_permission),
                    stringResource(if (hasPermission) R.string.audio_permission_granted else R.string.audio_permission_optional),
                    Glyph.MediaAccess, "setting-audio-permission", onClick = onPermissions,
                )
                SettingRow(stringResource(R.string.folder_settings), stringResource(R.string.folder_settings_hint),
                    Glyph.Folder, "settings-open-FOLDERS") { onOpen(SettingsPage.FOLDERS) }
                val context = androidx.compose.ui.platform.LocalContext.current
                SettingRow(stringResource(R.string.installer_permission), null, Glyph.Install, "allow-updates") {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:" + context.packageName)))
                }
            }
            SettingsPage.BASIC -> item {
                SettingRow(stringResource(R.string.settings_language), stringResource(language.title),
                    Glyph.Language, "setting-language") { choosingLanguage = true }
                SettingRow(stringResource(R.string.import_audio), stringResource(R.string.settings_import_summary),
                    Glyph.Import, "setting-import", onClick = onImport)
                SettingRow(stringResource(R.string.song_language), stringResource(R.string.independent_language_hint), Glyph.SongLanguage, "song-languages") { choosingText = true }
                SettingsGroup(R.string.sharing_playback) {
                AppearanceHeading(stringResource(R.string.share_default))
                Row { app.semplice.player.data.ShareMode.entries.forEach { mode ->
                    ChoicePill(stringResource(mode.shareLabel), settings.shareMode == mode, { model.setShareMode(mode) })
                } }
                SwitchRow(stringResource(R.string.record_history), null, settings.recordHistory, true,
                    "setting-record-history", model::setRecordHistory)
                SwitchRow(stringResource(R.string.row_long_press), stringResource(R.string.row_long_press_hint),
                    settings.longPress, true, "setting-long-press", model::setLongPress)
                SwitchRow(stringResource(R.string.write_file_tags), stringResource(R.string.write_file_tags_hint),
                    settings.writeFileTags, true, "setting-write-file-tags", model::setWriteFileTags)
                }
            }
            SettingsPage.THEME -> {
                item {
                    ThemeCards(model, settings) { pack, dark -> model.chooseTheme(pack, dark) }
                }
                item {
                    val systemDark = isSystemInDarkTheme()
                    val follow = settings.theme == ThemeMode.SYSTEM
                    AppearanceHeading(stringResource(R.string.theme_mode_section))
                    SwitchRow(stringResource(R.string.follow_system), stringResource(R.string.theme_follow_hint),
                        follow, true, "setting-theme-follow") { model.setFollowSystem(it, systemDark) }
                    if (follow) {
                        SettingRow(stringResource(R.string.theme_day), stringResource(settings.dayTheme.label),
                            Glyph.Brightness, "setting-theme-day") { choosingSlot = SystemThemeSlot.DAY }
                        SettingRow(stringResource(R.string.theme_night), stringResource(settings.nightTheme.label),
                            Glyph.Moon, "setting-theme-night") { choosingSlot = SystemThemeSlot.NIGHT }
                    }
                }
                item {
                    val accent = settings.accent.takeUnless { it == AccentMode.WALLPAPER && Build.VERSION.SDK_INT < 31 } ?: AccentMode.BLUE
                    SettingRow(stringResource(R.string.theme_accent), stringResource(accent.label),
                        Glyph.Drop, "setting-accent") { choosingAccent = true }
                }
                item {
                    SettingsGroup(R.string.glass) {
                    MaterialChoices(settings.material) { mode -> model.editVisual { it.copy(material = mode) } }
                    SwitchRow(stringResource(R.string.queue_numbers), null, settings.queueNumbers, true,
                        "setting-queue-numbers", model::setQueueNumbers)
                    SwitchRow(stringResource(R.string.alphabet_title), stringResource(R.string.alphabet_hint),
                        settings.alphabet, true, "setting-alphabet", model::setAlphabet)
                    }
                }
                item {
                    SettingRow(stringResource(R.string.launcher_icon_title), stringResource(settings.launcherIcon.label),
                        Glyph.Launcher, "setting-launcher-icon") { choosingIcon = true }
                }
                items(visualPages) { section ->
                    SettingRow(stringResource(section.title), null, section.icon, "settings-open-" + section.name) { onOpen(section) }
                }
                item {
                    SettingRow(stringResource(R.string.theme_presets), null, Glyph.Layers, "settings-open-PRESETS") { onOpen(SettingsPage.PRESETS) }
                    SettingRow(stringResource(R.string.wallpaper_title), stringResource(R.string.wallpaper_hint),
                        Glyph.Wallpaper, "settings-open-BACKGROUND") { onOpen(SettingsPage.BACKGROUND) }
                }
                items(listOf(SettingsPage.LIST_DENSITY, SettingsPage.PIXEL, SettingsPage.LYRICS_STYLE, SettingsPage.DESKTOP)) { entry ->
                    SettingRow(stringResource(entry.title), null, entry.icon, "settings-open-" + entry.name) { onOpen(entry) }
                }
                item {
                    SettingsGroup(R.string.songs_home_shortcuts) {
                    SwitchRow(stringResource(R.string.history_title), stringResource(R.string.history_shortcut_hint),
                        settings.showHistoryShortcut, true, "setting-history-shortcut", model::setHistoryShortcut)
                    SwitchRow(stringResource(R.string.download_manager), stringResource(R.string.download_shortcut_hint),
                        settings.showDownloadsShortcut, true, "setting-download-shortcut", model::setDownloadsShortcut)
                    }
                }
            }
            SettingsPage.PLUGINS -> item {
                InfoPluginSettings(model)
                SwitchRow(stringResource(R.string.source_artist), null, settings.downloadAuthor, true, "download-author") { model.setDownloadMetadata(false, it) }
                SwitchRow(stringResource(R.string.source_art), null, settings.downloadCover, true, "download-art") { model.setDownloadMetadata(true, it) }
                SwitchRow(stringResource(R.string.youtube_name), stringResource(R.string.youtube_enable), settings.youtubeEnabled, true, "plugin-youtube", model::setYoutubeEnabled)
                SwitchRow(stringResource(R.string.bili_name), stringResource(R.string.bili_description),
                    settings.bilibiliEnabled, true, "setting-bilibili", model::setBilibiliEnabled)
                SwitchRow(stringResource(R.string.online_lyrics), stringResource(R.string.online_lyrics_hint),
                    settings.lyricsEnabled, true, "setting-online-lyrics", model::setLyricsEnabled)
                SwitchRow(stringResource(R.string.ai_enabled), null, aiEnabled, true, "setting-ai-tools", model::setAiEnabled)
                SettingRow(stringResource(R.string.ai_tools), stringResource(R.string.ai_entry_hint),
                    Glyph.AudioAI, "settings-open-AI") { onOpen(SettingsPage.AI) }
            }
            SettingsPage.ABOUT -> item {
                SettingRow(stringResource(R.string.version_name, BuildConfig.VERSION_NAME),
                    null, Glyph.Tag, "setting-version", onClick = null)
                SettingRow(stringResource(R.string.local_log), stringResource(R.string.local_log_hint), Glyph.Log, "local-log") { onOpen(SettingsPage.LOGS) }
                SwitchRow(stringResource(R.string.startup_updates), null, settings.startupUpdates, true,
                    "startup-updates", model::setStartupUpdates)
                SettingRow(stringResource(R.string.update_title), stringResource(R.string.update_entry_detail),
                    Glyph.Update, "settings-open-UPDATE") { onOpen(SettingsPage.UPDATE) }
                SettingRow(stringResource(R.string.settings_licenses), stringResource(R.string.settings_licenses_summary),
                    Glyph.Book, "setting-licenses") { onOpen(SettingsPage.LICENSES) }
                SettingRow(stringResource(R.string.settings_project), "GitHub", Glyph.GitHub, "setting-project") {
                    runCatching { uriHandler.openUri("https://github.com/hair-0/Semplice") }
                        .onFailure { model.showMessage(R.string.action_failed) }
                }
            }
            SettingsPage.PIXEL, SettingsPage.DESKTOP, SettingsPage.LIST_DENSITY, SettingsPage.LYRICS_STYLE, SettingsPage.BACKUP, SettingsPage.STORAGE, SettingsPage.FONTS, SettingsPage.CARDS, SettingsPage.MINI, SettingsPage.PAGES, SettingsPage.LOGS, SettingsPage.UPDATE, SettingsPage.LICENSES, SettingsPage.FOLDERS, SettingsPage.BACKGROUND, SettingsPage.AI, SettingsPage.VISUALS, SettingsPage.PRESETS -> Unit
        }
    }

    choosingSlot?.let { slot ->
        val day = slot == SystemThemeSlot.DAY
        ChoiceDialog(
            if (day) R.string.theme_day else R.string.theme_night, ThemePack.entries,
            if (day) settings.dayTheme else settings.nightTheme, { it.label }, { "theme-slot-" + it.name },
            onClose = { choosingSlot = null }, onChoose = { model.bindTheme(slot, it); choosingSlot = null },
        )
    }
    if (choosingAccent) ChoiceDialog(
        R.string.theme_accent, AccentMode.entries.filter { it != AccentMode.WALLPAPER || Build.VERSION.SDK_INT >= 31 },
        settings.accent, { it.label }, { "accent-" + it.name },
        onClose = { choosingAccent = false }, onChoose = { model.setAccent(it); choosingAccent = false },
    )
    if (choosingLanguage) ChoiceDialog(
        R.string.settings_language, AppLanguage.entries, language, { it.title }, { "language-" + it.name },
        onClose = { choosingLanguage = false },
        onChoose = {
            choosingLanguage = false
            if (it != language) AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(it.tag))
        },
    )
    if (choosingIcon) LauncherIconDialog(settings.launcherIcon, onClose = { choosingIcon = false }) {
        choosingIcon = false
        if (it != settings.launcherIcon) model.setLauncherIcon(it)
    }
}

@Composable
private fun LauncherIconDialog(selected: LauncherIconMode, onClose: () -> Unit, onChoose: (LauncherIconMode) -> Unit) {
    GlassAlert(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.launcher_icon_title)) },
        text = {
            Column(Modifier.selectableGroup()) {
                LauncherIconMode.entries.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 60.dp)
                            .selectable(option == selected, role = Role.RadioButton) { onChoose(option) }
                            .testTag("launcher-icon-" + option.name),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(option == selected, onClick = null, modifier = Modifier.width(34.dp))
                        val context = androidx.compose.ui.platform.LocalContext.current
                        val resources = androidx.compose.ui.platform.LocalResources.current
                        val configuration = androidx.compose.ui.platform.LocalConfiguration.current
                        val preview = androidx.compose.runtime.remember(option, configuration, resources) {
                            val id = when (option) { LauncherIconMode.LIGHT -> R.mipmap.gram_light
                                LauncherIconMode.DARK -> R.mipmap.gram_dark; LauncherIconMode.MIKU -> R.mipmap.miku }
                            resources.getDrawable(id, context.theme).toBitmap(96, 96).asImageBitmap()
                        }
                        androidx.compose.foundation.Image(preview, null, Modifier.size(42.dp))
                        Text(stringResource(option.label), Modifier.padding(start = 12.dp))
                    }
                }
                Text(
                    stringResource(R.string.launcher_icon_hint), Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.body2, color = supportingColor(),
                )
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

private val LauncherIconMode.label: Int get() = when (this) {
    LauncherIconMode.LIGHT -> R.string.theme_light
    LauncherIconMode.DARK -> R.string.theme_dark
    LauncherIconMode.MIKU -> R.string.miku_icon
}

@Composable
internal fun SettingRow(
    title: String, detail: String?, icon: Glyph, tag: String, enabled: Boolean = true, onClick: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = ((if (detail == null) 56.dp else 68.dp) * LocalSectionScale.current).coerceAtLeast(48.dp))
            .then(if (onClick == null) Modifier else Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick))
            .testTag(tag).padding(horizontal = 16.dp, vertical = 8.dp * LocalSectionScale.current),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(icon, tint = if (enabled) MaterialTheme.colors.onSurface else supportingColor(), size = 22.dp * LocalSectionScale.current)
        Column(Modifier.weight(1f).padding(start = 16.dp, end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.body1)
            if (detail != null) Text(detail, color = supportingColor(), style = MaterialTheme.typography.body2)
        }
        if (onClick != null) GlyphIcon(Glyph.Forward, tint = supportingColor(), size = 18.dp)
    }
    SettingsDivider()
}

@Composable
internal fun SwitchRow(title: String, detail: String?, checked: Boolean, enabled: Boolean, tag: String, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = ((if (detail == null) 56.dp else 68.dp) * LocalSectionScale.current).coerceAtLeast(48.dp))
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change)
            .testTag(tag).padding(horizontal = 16.dp, vertical = 8.dp * LocalSectionScale.current),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.body1)
            detail?.let { Text(it, color = supportingColor(), style = MaterialTheme.typography.body2) }
        }
        val accent = LocalDecorativeAccent.current
        Switch(checked = checked, onCheckedChange = null, enabled = enabled, colors = SwitchDefaults.colors(
            checkedThumbColor = accent, checkedTrackColor = accent, checkedTrackAlpha = .5f,
            uncheckedThumbColor = MaterialTheme.colors.onSurface.copy(alpha = .75f),
            uncheckedTrackColor = MaterialTheme.colors.onSurface,
        ))
    }
    SettingsDivider()
}

@Composable
private fun SettingsGroup(title: Int, content: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(true) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.heightIn(min = 48.dp)
            .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(title), Modifier.weight(1f), color = MaterialTheme.colors.primary, style = MaterialTheme.typography.subtitle2)
            GlyphIcon(if (open) Glyph.Up else Glyph.Down, stringResource(if (open) R.string.collapse_section else R.string.expand_section), size = 18.dp)
        }
        if (open) content() else SettingsDivider()
    }
}

@Composable
private fun SettingsDivider() {
    Divider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colors.onSurface.copy(alpha = .095f))
}

@Composable
private fun <T> ChoiceDialog(
    @StringRes heading: Int, options: List<T>, selected: T, label: (T) -> Int,
    tag: (T) -> String, onClose: () -> Unit, onChoose: (T) -> Unit,
) {
    GlassAlert(
        onDismissRequest = onClose,
        title = { Text(stringResource(heading)) },
        text = {
            Column(Modifier.selectableGroup()) {
                options.forEach { option ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = option == selected, role = Role.RadioButton) { onChoose(option) }
                            .testTag(tag(option)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(option == selected, onClick = null, modifier = Modifier.width(32.dp),
                            colors = RadioButtonDefaults.colors(selectedColor = LocalDecorativeAccent.current))
                        Text(stringResource(label(option)), Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun LicensesScene(bottom: Dp) {
    val assets = LocalContext.current.applicationContext.assets
    val contents by produceState<List<String>?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            listOf("licenses/NOTICE.txt", "licenses/Apache-2.0.txt", "licenses/TagLib.txt",
                "licenses/OFL-Dancing-Script.txt", "licenses/OFL-Noto-CJK.txt", "licenses/OFL-inter.txt",
                "licenses/OFL-crimsontext.txt", "licenses/Lucide.txt", "licenses/googlevideo.txt", "licenses/Buf.txt", "licenses/XZ.txt").flatMap { file ->
                runCatching { assets.open(file).bufferedReader().use { it.readLines() } }.getOrDefault(emptyList())
                    .chunked(10).map { it.joinToString("\n") }
            }
        }
    }
    TrackedColumn(Modifier.fillMaxWidth().testTag("licenses-list"),
        contentPadding = PaddingValues(start = 20.dp, top = 16.dp, end = 20.dp, bottom = bottom + 16.dp)) {
        if (contents == null) item { androidx.compose.material.LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (contents?.isEmpty() == true) item { Text(stringResource(R.string.action_failed)) }
        items(contents.orEmpty()) { paragraph ->
            Text(paragraph, Modifier.fillMaxWidth(), style = MaterialTheme.typography.body2)
        }
    }
}

private enum class AppLanguage(val tag: String, @StringRes val title: Int) {
    SYSTEM("", R.string.follow_system),
    ENGLISH("en", R.string.language_english),
    CHINESE("zh-CN", R.string.language_chinese);

    companion object {
        fun current(): AppLanguage = when (AppCompatDelegate.getApplicationLocales()[0]?.language) {
            "en" -> ENGLISH
            "zh" -> CHINESE
            else -> SYSTEM
        }
    }
}
