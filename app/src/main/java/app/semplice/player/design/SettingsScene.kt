package app.semplice.player.design

import android.os.Build
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.BuildConfig
import app.semplice.player.MainViewModel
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
    BASIC(R.string.settings_basic, R.string.settings_basic_summary, Glyph.Settings),
    THEME(R.string.appearance, R.string.settings_theme_summary, Glyph.Palette),
    PLUGINS(R.string.plugin_management, R.string.settings_plugins_summary, Glyph.Puzzle),
    AI(R.string.ai_tools, R.string.ai_settings_hint, Glyph.Lightbulb),
    ABOUT(R.string.about, R.string.version_name, Glyph.Info),
    UPDATE(R.string.update_title, R.string.update_entry_detail, Glyph.Download),
    LICENSES(R.string.settings_licenses, R.string.settings_licenses_summary, Glyph.Library),
    FOLDERS(R.string.folder_settings, R.string.folder_settings_hint, Glyph.Import),
    BACKGROUND(R.string.wallpaper_title, R.string.wallpaper_hint, Glyph.Palette),
    VISUALS(R.string.visual_options, R.string.appearance_preview, Glyph.Palette),
    PRESETS(R.string.theme_presets, R.string.theme_preset_empty, Glyph.Palette),
}

private val rootSections = listOf(SettingsPage.BASIC, SettingsPage.THEME, SettingsPage.PLUGINS, SettingsPage.ABOUT)

@Composable
internal fun SettingsScene(
    page: SettingsPage?, model: MainViewModel, settings: AppSettings, bottom: Dp,
    onOpen: (SettingsPage) -> Unit, onBack: () -> Unit, onPermissions: () -> Unit, onImport: () -> Unit,
) {
    var choosingSlot by rememberSaveable { mutableStateOf<SystemThemeSlot?>(null) }
    var choosingAccent by rememberSaveable { mutableStateOf(false) }
    var choosingLanguage by rememberSaveable { mutableStateOf(false) }
    var choosingIcon by rememberSaveable { mutableStateOf(false) }
    val language = AppLanguage.current()
    val uriHandler = LocalUriHandler.current
    val colors = MaterialTheme.colors
    val aiEnabled by model.aiEnabled.collectAsStateWithLifecycle()

    TopLine(stringResource(page?.title ?: R.string.settings), if (page == null) null else onBack)
    if (page == SettingsPage.VISUALS) {
        VisualOptionsScene(model, settings, bottom)
        return
    }
    if (page == SettingsPage.PRESETS) {
        ThemePresetsScene(model, settings, bottom)
        return
    }
    if (page == SettingsPage.AI) {
        AiSettingsScene(model, bottom)
        return
    }
    if (page == SettingsPage.UPDATE) {
        UpdateScene(model.updates, bottom)
        return
    }
    if (page == SettingsPage.LICENSES) {
        LicensesScene(bottom)
        return
    }
    if (page == SettingsPage.FOLDERS) {
        FolderSettings(model, bottom)
        return
    }
    if (page == SettingsPage.BACKGROUND) {
        ThemeBackgroundScene(model, settings, bottom)
        return
    }
    LazyColumn(contentPadding = PaddingValues(top = 8.dp, bottom = bottom + 8.dp),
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
            SettingsPage.BASIC -> item {
                val hasPermission by model.library.hasPermission.collectAsStateWithLifecycle()
                SettingRow(stringResource(R.string.settings_language), stringResource(language.title),
                    Glyph.Language, "setting-language") { choosingLanguage = true }
                SettingRow(
                    stringResource(R.string.settings_audio_permission),
                    stringResource(if (hasPermission) R.string.audio_permission_granted else R.string.audio_permission_optional),
                    Glyph.Music, "setting-audio-permission", onClick = onPermissions,
                )
                SettingRow(stringResource(R.string.import_audio), stringResource(R.string.settings_import_summary),
                    Glyph.Import, "setting-import", onClick = onImport)
                SettingRow(stringResource(R.string.folder_settings), stringResource(R.string.folder_settings_hint),
                    Glyph.Import, "settings-open-FOLDERS") { onOpen(SettingsPage.FOLDERS) }
                SwitchRow(stringResource(R.string.row_long_press), stringResource(R.string.row_long_press_hint),
                    settings.longPress, true, "setting-long-press", model::setLongPress)
                SwitchRow(stringResource(R.string.write_file_tags), stringResource(R.string.write_file_tags_hint),
                    settings.writeFileTags, true, "setting-write-file-tags", model::setWriteFileTags)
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
                        Glyph.Brightness, "setting-accent") { choosingAccent = true }
                    SettingRow(stringResource(R.string.visual_options), null, Glyph.Palette, "settings-open-VISUALS") {
                        onOpen(SettingsPage.VISUALS)
                    }
                    SettingRow(stringResource(R.string.theme_presets), null, Glyph.Palette, "settings-open-PRESETS") {
                        onOpen(SettingsPage.PRESETS)
                    }
                    SettingRow(stringResource(R.string.wallpaper_title), stringResource(R.string.wallpaper_hint),
                        Glyph.Brightness, "settings-open-BACKGROUND") { onOpen(SettingsPage.BACKGROUND) }
                    SettingRow(stringResource(R.string.launcher_icon_title), stringResource(settings.launcherIcon.label),
                        Glyph.Brightness, "setting-launcher-icon") { choosingIcon = true }
                    AppearanceHeading(stringResource(R.string.glass))
                    MaterialChoices(settings.material) { mode -> model.editVisual { it.copy(material = mode) } }
                    SwitchRow(stringResource(R.string.queue_numbers), null, settings.queueNumbers, true,
                        "setting-queue-numbers", model::setQueueNumbers)
                    SwitchRow(stringResource(R.string.alphabet_title), stringResource(R.string.alphabet_hint),
                        settings.alphabet, true, "setting-alphabet", model::setAlphabet)
                    AppearanceHeading(stringResource(R.string.songs_home_shortcuts))
                    SwitchRow(stringResource(R.string.history_title), stringResource(R.string.history_shortcut_hint),
                        settings.showHistoryShortcut, true, "setting-history-shortcut", model::setHistoryShortcut)
                    SwitchRow(stringResource(R.string.download_manager), stringResource(R.string.download_shortcut_hint),
                        settings.showDownloadsShortcut, true, "setting-download-shortcut", model::setDownloadsShortcut)
                }
            }
            SettingsPage.PLUGINS -> item {
                SwitchRow(stringResource(R.string.bili_name), stringResource(R.string.bili_description),
                    settings.bilibiliEnabled, true, "setting-bilibili", model::setBilibiliEnabled)
                SwitchRow(stringResource(R.string.online_lyrics), stringResource(R.string.online_lyrics_hint),
                    settings.lyricsEnabled, true, "setting-online-lyrics", model::setLyricsEnabled)
                SwitchRow(stringResource(R.string.ai_enabled), null, aiEnabled, true, "setting-ai-tools", model::setAiEnabled)
                SettingRow(stringResource(R.string.ai_tools), stringResource(R.string.ai_entry_hint),
                    Glyph.Lightbulb, "settings-open-AI") { onOpen(SettingsPage.AI) }
            }
            SettingsPage.ABOUT -> item {
                SettingRow(stringResource(R.string.version_name, BuildConfig.VERSION_NAME),
                    null, Glyph.Info, "setting-version", onClick = null)
                SettingRow(stringResource(R.string.update_title), stringResource(R.string.update_entry_detail),
                    Glyph.Download, "settings-open-UPDATE") { onOpen(SettingsPage.UPDATE) }
                SettingRow(stringResource(R.string.settings_licenses), stringResource(R.string.settings_licenses_summary),
                    Glyph.Library, "setting-licenses") { onOpen(SettingsPage.LICENSES) }
                SettingRow(stringResource(R.string.settings_project), "GitHub", Glyph.Forward, "setting-project") {
                    runCatching { uriHandler.openUri("https://github.com/hair-0/Semplice") }
                        .onFailure { model.showMessage(R.string.action_failed) }
                }
            }
            SettingsPage.UPDATE, SettingsPage.LICENSES, SettingsPage.FOLDERS, SettingsPage.BACKGROUND, SettingsPage.AI, SettingsPage.VISUALS, SettingsPage.PRESETS -> Unit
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
                    val dark = option == LauncherIconMode.DARK
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 60.dp)
                            .selectable(option == selected, role = Role.RadioButton) { onChoose(option) }
                            .testTag("launcher-icon-" + option.name),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(option == selected, onClick = null, modifier = Modifier.width(34.dp))
                        Image(
                            painterResource(if (dark) R.drawable.aria_foreground_dark else R.drawable.aria_foreground),
                            contentDescription = null,
                            modifier = Modifier.padding(start = 8.dp).size(44.dp).clip(RoundedCornerShape(10.dp))
                                .background(colorResource(if (dark) R.color.aria_icon_background_dark else R.color.aria_icon_background)),
                        )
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

private val LauncherIconMode.label: Int get() = if (this == LauncherIconMode.DARK) R.string.theme_dark else R.string.theme_light

@Composable
internal fun SettingRow(
    title: String, detail: String?, icon: Glyph, tag: String, enabled: Boolean = true, onClick: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().then(secondaryRow()).heightIn(min = if (detail == null) 56.dp else 68.dp)
            .then(if (onClick == null) Modifier else Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick))
            .testTag(tag).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(icon, tint = MaterialTheme.colors.onSurface)
        Column(Modifier.weight(1f).padding(start = 32.dp, end = 12.dp)) {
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
        Modifier.fillMaxWidth().then(secondaryRow()).heightIn(min = 68.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change)
            .testTag(tag).padding(horizontal = 16.dp, vertical = 8.dp),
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
private fun SettingsDivider() {
    Divider(Modifier.padding(start = 16.dp), color = MaterialTheme.colors.onSurface.copy(alpha = .12f))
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
                "licenses/OFL-crimsontext.txt", "licenses/Lucide.txt").flatMap { file ->
                runCatching { assets.open(file).bufferedReader().use { it.readLines() } }.getOrDefault(emptyList())
                    .chunked(10).map { it.joinToString("\n") }
            }
        }
    }
    LazyColumn(Modifier.fillMaxWidth().testTag("licenses-list"),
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
