package app.semplice.player.design

import android.os.Build
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.AlertDialog
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.RadioButton
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TopAppBar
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
import app.semplice.player.data.LauncherIconMode
import app.semplice.player.data.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class SettingsPage(
    @StringRes val title: Int,
    @StringRes val summary: Int,
    val icon: Glyph,
) {
    BASIC(R.string.settings_basic, R.string.settings_basic_summary, Glyph.Settings),
    THEME(R.string.appearance, R.string.settings_theme_summary, Glyph.Brightness),
    PLUGINS(R.string.plugin_management, R.string.settings_plugins_summary, Glyph.Source),
    ABOUT(R.string.about, R.string.version_name, Glyph.Info),
    UPDATE(R.string.update_title, R.string.update_entry_detail, Glyph.Download),
}

private val rootSections = listOf(SettingsPage.BASIC, SettingsPage.THEME, SettingsPage.PLUGINS, SettingsPage.ABOUT)

@Composable
internal fun SettingsScene(
    page: SettingsPage?, model: MainViewModel, settings: AppSettings, bottom: Dp,
    onOpen: (SettingsPage) -> Unit, onBack: () -> Unit, onPermissions: () -> Unit, onImport: () -> Unit,
) {
    var choosingTheme by rememberSaveable { mutableStateOf(false) }
    var choosingLanguage by rememberSaveable { mutableStateOf(false) }
    var choosingIcon by rememberSaveable { mutableStateOf(false) }
    var showingLicenses by rememberSaveable { mutableStateOf(false) }
    val language = AppLanguage.current()
    val uriHandler = LocalUriHandler.current
    val colors = MaterialTheme.colors

    TopAppBar(
        title = { Text(stringResource(page?.title ?: R.string.settings)) },
        navigationIcon = if (page == null) null else {
            { GlyphButton(Glyph.Back, stringResource(R.string.back), onBack) }
        },
        backgroundColor = colors.surface,
        contentColor = colors.onSurface,
        elevation = 4.dp,
    )
    if (page == SettingsPage.UPDATE) {
        UpdateScene(model.updates, bottom)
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
                val scan by model.library.scanState.collectAsStateWithLifecycle()
                SettingRow(stringResource(R.string.settings_language), stringResource(language.title),
                    Glyph.Language, "setting-language") { choosingLanguage = true }
                SettingRow(
                    stringResource(R.string.settings_audio_permission),
                    stringResource(if (hasPermission) R.string.audio_permission_granted else R.string.audio_permission_optional),
                    Glyph.Music, "setting-audio-permission", onClick = onPermissions,
                )
                SettingRow(stringResource(R.string.import_audio), stringResource(R.string.settings_import_summary),
                    Glyph.Import, "setting-import", onClick = onImport)
                SettingRow(stringResource(R.string.refresh),
                    stringResource(when {
                        scan.running -> R.string.library_scanning
                        scan.failed -> R.string.library_scan_incomplete
                        else -> R.string.settings_scan_summary
                    }),
                    Glyph.Reload, "setting-scan", enabled = !scan.running, onClick = model.library::requestScan)
            }
            SettingsPage.THEME -> item {
                SettingRow(stringResource(R.string.settings_theme_mode), stringResource(settings.theme.label),
                    Glyph.Brightness, "setting-theme-mode") { choosingTheme = true }
                SettingRow(stringResource(R.string.launcher_icon_title), stringResource(settings.launcherIcon.label),
                    Glyph.Brightness, "setting-launcher-icon") { choosingIcon = true }
                val supportsGlass = Build.VERSION.SDK_INT >= 33
                SwitchRow(stringResource(R.string.glass),
                    stringResource(if (supportsGlass) R.string.glass_description else R.string.glass_unsupported),
                    supportsGlass && settings.glass, supportsGlass, "setting-glass", model::setGlass)
                val supportsDynamic = Build.VERSION.SDK_INT >= 31
                SwitchRow(stringResource(R.string.dynamic_color),
                    stringResource(if (supportsDynamic) R.string.dynamic_color_description else R.string.dynamic_unavailable),
                    supportsDynamic && settings.dynamicColor, supportsDynamic, "setting-dynamic", model::setDynamicColor)
            }
            SettingsPage.PLUGINS -> item {
                Column(Modifier.fillMaxWidth().testTag("plugin-placeholder").padding(start = 24.dp, end = 24.dp, top = 20.dp)) {
                    GlyphIcon(Glyph.Source, size = 30.dp)
                    Text(stringResource(R.string.no_plugins),
                        Modifier.padding(top = 14.dp, bottom = 6.dp), style = MaterialTheme.typography.h6)
                    Text(stringResource(R.string.plugin_placeholder), color = supportingColor(), style = MaterialTheme.typography.body2)
                }
            }
            SettingsPage.ABOUT -> item {
                SettingRow(stringResource(R.string.version_name, BuildConfig.VERSION_NAME),
                    null, Glyph.Info, "setting-version", onClick = null)
                SettingRow(stringResource(R.string.update_title), stringResource(R.string.update_entry_detail),
                    Glyph.Download, "settings-open-UPDATE") { onOpen(SettingsPage.UPDATE) }
                SettingRow(stringResource(R.string.settings_licenses), stringResource(R.string.settings_licenses_summary),
                    Glyph.Library, "setting-licenses") { showingLicenses = true }
                SettingRow(stringResource(R.string.settings_project), "GitHub", Glyph.Forward, "setting-project") {
                    runCatching { uriHandler.openUri("https://github.com/hair-0/Semplice") }
                        .onFailure { model.showMessage(R.string.action_failed) }
                }
            }
            SettingsPage.UPDATE -> Unit
        }
    }

    if (choosingTheme) ChoiceDialog(
        R.string.settings_theme_mode, ThemeMode.entries, settings.theme, { it.label }, { "theme-" + it.name },
        onClose = { choosingTheme = false },
        onChoose = { choosingTheme = false; model.setTheme(it) },
    )
    if (choosingLanguage) ChoiceDialog(
        R.string.settings_language, AppLanguage.entries, language, { it.title }, { "language-" + it.name },
        onClose = { choosingLanguage = false },
        onChoose = {
            choosingLanguage = false
            if (it != language) AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(it.tag))
        },
    )
    if (showingLicenses) LicensesDialog { showingLicenses = false }
    if (choosingIcon) LauncherIconDialog(settings.launcherIcon, onClose = { choosingIcon = false }) {
        choosingIcon = false
        if (it != settings.launcherIcon) model.setLauncherIcon(it)
    }
}

@Composable
private fun LauncherIconDialog(selected: LauncherIconMode, onClose: () -> Unit, onChoose: (LauncherIconMode) -> Unit) {
    AlertDialog(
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
private fun SettingRow(
    title: String, detail: String?, icon: Glyph, tag: String, enabled: Boolean = true, onClick: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (detail == null) 56.dp else 68.dp)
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
private fun SwitchRow(title: String, detail: String, checked: Boolean, enabled: Boolean, tag: String, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change)
            .testTag(tag).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.body1)
            Text(detail, color = supportingColor(), style = MaterialTheme.typography.body2)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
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
    AlertDialog(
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
                        RadioButton(option == selected, onClick = null, modifier = Modifier.width(32.dp))
                        Text(stringResource(label(option)), Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun LicensesDialog(onClose: () -> Unit) {
    val assets = LocalContext.current.applicationContext.assets
    val contents by produceState<String?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            listOf("licenses/NOTICE.txt", "licenses/Apache-2.0.txt").mapNotNull { file ->
                runCatching { assets.open(file).bufferedReader().use { it.readText() } }.getOrNull()
            }.joinToString("\n\n")
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.settings_licenses)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                item { Text(contents.orEmpty(), style = MaterialTheme.typography.body2) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.done)) } },
    )
}

private val ThemeMode.label: Int get() = when (this) {
    ThemeMode.SYSTEM -> R.string.follow_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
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
