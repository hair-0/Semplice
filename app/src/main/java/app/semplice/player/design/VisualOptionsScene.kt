package app.semplice.player.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.AppSettings
import app.semplice.player.data.CornerChoice
import app.semplice.player.data.FontChoice
import kotlin.math.roundToInt

@Composable
internal fun VisualOptionsScene(model: MainViewModel, settings: AppSettings, bottom: Dp) {
    var scale by remember(settings.fontPercent) { mutableFloatStateOf(settings.fontPercent.toFloat()) }
    LazyColumn(Modifier.fillMaxWidth().testTag("visual-options"),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = bottom + 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(stringResource(R.string.font_style), style = MaterialTheme.typography.h6) }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(FontChoice.entries, key = { it.name }) {
                    val name = when (it) {
                        FontChoice.SYSTEM -> R.string.font_system
                        FontChoice.SANS -> R.string.font_sans
                        FontChoice.SERIF -> R.string.font_serif
                    }
                    ChoicePill(stringResource(name), it == settings.font, { model.setFont(it) }, Modifier.testTag("font-" + it.name))
                }
            }
        }
        item {
            Text(stringResource(R.string.font_size_percent, scale.roundToInt()), style = MaterialTheme.typography.subtitle1)
            Slider(scale, { scale = it }, Modifier.fillMaxWidth().testTag("font-size"),
                valueRange = 85f..130f, steps = 8, onValueChangeFinished = { model.setFontPercent(scale.roundToInt()) })
        }
        item { Text(stringResource(R.string.corner_style), style = MaterialTheme.typography.h6) }
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(CornerChoice.entries, key = { it.name }) {
                    val name = when (it) {
                        CornerChoice.SMALL -> R.string.corner_small
                        CornerChoice.STANDARD -> R.string.corner_default
                        CornerChoice.LARGE -> R.string.corner_large
                    }
                    ChoicePill(stringResource(name), it == settings.corners, { model.setCorners(it) },
                        Modifier.testTag("corner-" + it.name))
                }
            }
        }
        item {
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = frostedSurface()) {
                Text(stringResource(R.string.appearance_preview), Modifier.padding(20.dp), style = MaterialTheme.typography.subtitle1)
            }
        }
    }
}

@Composable
internal fun ThemePresetsScene(model: MainViewModel, settings: AppSettings, bottom: Dp) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var updating by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxWidth().testTag("theme-presets"),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = bottom + 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            TextButton({ adding = true }, Modifier.testTag("theme-preset-save")) {
                Text(stringResource(R.string.theme_preset_save))
            }
        }
        if (settings.themePresets.isEmpty()) item {
            EmptyScene(Glyph.Palette, stringResource(R.string.theme_presets), stringResource(R.string.theme_preset_empty))
        }
        items(settings.themePresets, key = { it.id }) { preset ->
            var menu by remember { mutableStateOf(false) }
            Surface(shape = MaterialTheme.shapes.large, color = frostedSurface(), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(preset.name, Modifier.weight(1f), style = MaterialTheme.typography.subtitle1)
                    TextButton({ model.applyThemePreset(preset.id) }, Modifier.testTag("theme-apply:" + preset.id)) {
                        Text(stringResource(R.string.theme_preset_apply))
                    }
                    Box {
                        GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
                        GlassMenu(menu, { menu = false }) {
                            DropdownMenuItem({ menu = false; renaming = preset.id }) { Text(stringResource(R.string.theme_preset_rename)) }
                            DropdownMenuItem({ menu = false; updating = preset.id }) { Text(stringResource(R.string.theme_preset_update)) }
                            DropdownMenuItem({ menu = false; removing = preset.id }) { Text(stringResource(R.string.theme_preset_delete)) }
                        }
                    }
                }
            }
        }
    }
    if (adding) InputDialog(stringResource(R.string.theme_preset_save), stringResource(R.string.theme_preset_name),
        stringResource(R.string.save), onClose = { adding = false }, onSubmit = { model.saveThemePreset(it); adding = false })
    renaming?.let { id ->
        InputDialog(stringResource(R.string.theme_preset_rename), stringResource(R.string.theme_preset_name),
            stringResource(R.string.save), initial = settings.themePresets.firstOrNull { it.id == id }?.name.orEmpty(),
            onClose = { renaming = null }, onSubmit = { model.renameThemePreset(id, it); renaming = null })
    }
    updating?.let { id ->
        ConfirmDialog(stringResource(R.string.theme_preset_update), settings.themePresets.firstOrNull { it.id == id }?.name.orEmpty(),
            onClose = { updating = null }, confirm = { model.updateThemePreset(id); updating = null }, confirmLabel = R.string.save)
    }
    removing?.let { id ->
        ConfirmDialog(stringResource(R.string.theme_preset_delete), stringResource(R.string.theme_preset_delete_hint),
            onClose = { removing = null }, confirm = { model.deleteThemePreset(id); removing = null })
    }
}
