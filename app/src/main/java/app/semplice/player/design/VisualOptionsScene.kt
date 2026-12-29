package app.semplice.player.design

import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import app.semplice.player.design.ScriptText as Text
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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import app.semplice.player.data.CardTuning
import app.semplice.player.data.FontSlot
import app.semplice.player.data.HomeCard
import app.semplice.player.data.SurfaceMaterial
import app.semplice.player.data.AppSettings
import kotlin.math.roundToInt

@Composable
internal fun VisualOptionsScene(model: MainViewModel, settings: AppSettings, bottom: Dp, section: SettingsPage) {
    if (section == SettingsPage.PAGES) return PageDirectory(model, settings, bottom)
    val style = settings.visual
    val cardOpacity = (LocalCardOpacity.current * 100).roundToInt()
    TrackedColumn(Modifier.fillMaxWidth().testTag("visual-options"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom + 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (section == SettingsPage.FONTS) {
            item {
                Column(Modifier.fillMaxWidth().glassCard().padding(16.dp)) {
                    Text("Semplice · 声音与旋律", style = MaterialTheme.typography.h5)
                    Text("Midnight Serenade  夜曲", style = MaterialTheme.typography.body1)
                    Text("01   09   10   100", style = MaterialTheme.typography.subtitle1.copy(fontFamily = LocalNumberFont.current))
                }
            }
            item { ValueSlider(stringResource(R.string.app_font_scale), settings.fontPercent, 80..150, "%", model::setFontPercent, "font-size") }
            items(FontSlot.entries) { slot -> FontOptions(model, slot, style.font(slot)) }
        }
        if (section == SettingsPage.CARDS) {
            item { AppearanceHeading(stringResource(R.string.global_cards)) }
            item { CardOptions(style.card(null, settings.corners.radius, cardOpacity)) { change ->
                model.editVisual { it.copy(cards = change(it.cards)) }
            } }
            items(HomeCard.entries) { which ->
                val own = if (which == HomeCard.HISTORY) style.history else style.downloads
                val name = stringResource(if (which == HomeCard.HISTORY) R.string.history_title else R.string.download_manager)
                fun set(change: (CardTuning?) -> CardTuning?) {
                    model.editVisual { current -> if (which == HomeCard.HISTORY) current.copy(history = change(current.history))
                        else current.copy(downloads = change(current.downloads)) }
                }
                SwitchRow(name, stringResource(R.string.card_override), own != null, true, "custom-card-" + which.name) {
                    set { _ -> if (it) CardTuning() else null }
                }
                if (own != null) CardOptions(style.card(which, settings.corners.radius, cardOpacity)) { change ->
                    set { change(it ?: CardTuning()) }
                }
            }
        }
        if (section == SettingsPage.VISUALS) {
            item { GlassControls(model, settings.visual) }
            item { SwitchRow(stringResource(R.string.page_motion), null, style.pageMotion, true, "page_motion") { enabled ->
                model.editVisual { it.copy(pageMotion = enabled) }
            } }
        }
        if (section == SettingsPage.CARDS) {
            item { SwitchRow(stringResource(R.string.inline_shortcuts), null, style.inlineShortcuts, true, "inline_shortcuts") { enabled ->
                model.editVisual { it.copy(inlineShortcuts = enabled) }
            } }
        }
        if (section == SettingsPage.VISUALS) {
            item { CoverPresentationOptions(model) }
            item { SwitchRow(stringResource(R.string.delta_divider), null, style.showHeaderDivider, true, "header-divider") { value ->
                model.editVisual { it.copy(showHeaderDivider = value) }
            } }
            item { SwitchRow(stringResource(R.string.delta_zoom), null, style.pinchSections, true, "pinch-sections") { value ->
                model.editVisual { it.copy(pinchSections = value) }
            } }
            if (style.settingsDensity != 2 || style.exploreDensity != 2) item {
                SmallAction({ model.editVisual { it.copy(settingsDensity = 2, exploreDensity = 2) } }) {
                    Text(stringResource(R.string.delta_zoom_reset))
                }
            }
            item { SwitchRow(stringResource(R.string.round_cover), null, style.roundCover, true, "round_cover") { enabled ->
                model.editVisual { it.copy(roundCover = enabled) }
            } }
            item { SwitchRow(stringResource(R.string.artwork_palette), stringResource(R.string.epsilon_palette_hint),
                style.artworkPalette, true, "artwork_palette") { enabled ->
                model.editVisual { it.copy(artworkPalette = enabled) }
            } }
            item { SwitchRow(stringResource(R.string.icon_only), null,
                style.iconOnly || style.playerLayout == app.semplice.player.data.PlayerLayout.MINIMAL,
                style.playerLayout != app.semplice.player.data.PlayerLayout.MINIMAL, "icon_only") { enabled ->
                model.editVisual { it.copy(iconOnly = enabled) }
            } }
            item { SwitchRow(stringResource(R.string.scroll_thumb), null, style.showScrollThumb, true, "scroll_thumb") { enabled ->
                model.editVisual { it.copy(showScrollThumb = enabled) }
            } }
            item { ValueSlider(stringResource(R.string.cover_radius), style.coverRadius, 0..40, " dp",
                { value -> model.editVisual { it.copy(coverRadius = value) } }, "cover_radius") }
        }
        if (section == SettingsPage.MINI) {
            item { ValueSlider(stringResource(R.string.mini_controls), style.miniControls, 40..72, "%",
                { value -> model.editVisual { it.copy(miniControls = value) } }, "mini_controls") }
        }
        if (section == SettingsPage.VISUALS) {
            item { ValueSlider(stringResource(R.string.lyrics_scale), style.lyricsScale, 70..180, "%",
                { value -> model.editVisual { it.copy(lyricsScale = value) } }, "lyrics_scale") }
            item { ValueSlider(stringResource(R.string.scroll_thickness), style.scrollThumb, 1..8, " dp",
                { value -> model.editVisual { it.copy(scrollThumb = value) } }, "scroll_thickness") }
            item { AppearanceHeading(stringResource(R.string.seek_style))
                FlowRow { listOf(R.string.seek_line, R.string.seek_capsule, R.string.seek_wave).forEachIndexed { index, label ->
                    ChoicePill(stringResource(label), style.seekStyle == index, { model.editVisual { it.copy(seekStyle = index) } })
                } }
            }
            item {
                ValueSlider(stringResource(R.string.seek_thickness), style.seekThickness, 2..12, " dp",
                    { value -> model.editVisual { it.copy(seekThicknessDp = value) } }, "seek-thickness",
                    trackPreview = true)
                if (style.seekThicknessDp != null) SmallAction({
                    model.editVisual { it.copy(seekThicknessDp = null) }
                }, Modifier.testTag("seek-thickness-reset")) { Text(stringResource(R.string.seek_thickness_reset)) }
            }
            item { AppearanceHeading(stringResource(R.string.bubble_tint))
                FlowRow { listOf(null, 0xff2674e8.toInt(), 0xffab5ac7.toInt(), 0xff169982.toInt()).forEachIndexed { index, value ->
                    val label = listOf(R.string.follow_material, R.string.tint_blue, R.string.tint_purple, R.string.tint_teal)[index]
                    ChoicePill(stringResource(label), style.pillColor == value, { model.editVisual { it.copy(pillColor = value) } })
                } }
            }
        }
        if (section == SettingsPage.MINI) {
            item { AppearanceHeading(stringResource(R.string.mini_size)) }
            item { ValueSlider(stringResource(R.string.height), style.miniHeight, 56..88, " dp",
                { value -> model.editVisual { it.copy(miniHeight = value) } }, "mini-height") }
            item { ValueSlider(stringResource(R.string.width), style.miniWidth, 70..100, "%",
                { value -> model.editVisual { it.copy(miniWidth = value) } }, "mini-width") }
        }

    }
}

@Composable
private fun FontOptions(model: MainViewModel, slot: FontSlot, selected: String) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importFont(slot, uri)
    }
    val title = when (slot) {
        FontSlot.ENGLISH -> R.string.english_font
        FontSlot.CHINESE -> R.string.chinese_font
        FontSlot.NUMBERS -> R.string.number_font
    }
    val choices = when (slot) {
        FontSlot.ENGLISH -> listOf("inter" to "Inter", "crimson" to "Crimson Text")
        FontSlot.CHINESE -> listOf("lxgw" to "霞鹜文楷")
        FontSlot.NUMBERS -> listOf("script" to "Dancing Script", "inter" to "Inter", "crimson" to "Crimson Text")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.subtitle1)
        SmallAction({ picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.import_font)) }
    }
    var expanded by rememberSaveable(slot.name) { mutableStateOf(false) }
    val label = choices.find { it.first == selected }?.second ?: app.semplice.player.data.catalogFonts.find { it.digest + ".font" == selected }?.label
        ?: stringResource(if (selected == "system") R.string.font_system else R.string.local_font)
    FoldPill(label, expanded, { expanded = !expanded })
    if (expanded) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (listOf("system" to "") + choices).forEach { (key, label) ->
            ChoicePill(if (key == "system") stringResource(R.string.font_system) else label, selected == key,
                { model.editVisual { it.withFont(slot, key) } }, Modifier.testTag("font-" + slot.name + "-" + key))
        }
        app.semplice.player.data.catalogFonts.filter { it.slot == slot || slot == FontSlot.NUMBERS && it.slot == FontSlot.ENGLISH }.forEach { font ->
            CatalogFontChoice(model, font, selected) { style, name -> style.withFont(slot, name) }
        }
        if (selected.endsWith(".font") && app.semplice.player.data.catalogFonts.none { it.digest + ".font" == selected }) { ChoicePill(stringResource(R.string.local_font), true, {}) }
    }
}

@Composable
internal fun CatalogFontChoice(model: MainViewModel, font: app.semplice.player.data.CatalogFont, selected: String?,
    apply: (app.semplice.player.data.VisualStyle, String) -> app.semplice.player.data.VisualStyle) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val name = font.digest + ".font"
    val context = androidx.compose.ui.platform.LocalContext.current
    val available = remember(name, busy) { app.semplice.player.data.fontFile(context, name)?.isFile == true }
    ChoicePill(font.label + when { busy -> " …"; available -> ""; else -> " ↓" }, selected == name, {
        if (!busy) { busy = true; scope.launch {
            try { model.themeImages.installFont(font, apply) }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: Exception) { model.showMessage(R.string.font_failed) }
            finally { busy = false }
        } }
    })
}

@Composable
internal fun MaterialChoices(selected: SurfaceMaterial, change: (SurfaceMaterial) -> Unit) {
    FlowRow(Modifier.padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SurfaceMaterial.entries.forEach { mode ->
            ChoicePill(stringResource(when (mode) {
                SurfaceMaterial.LIQUID -> R.string.material_liquid
                SurfaceMaterial.FROSTED -> R.string.material_frost
                SurfaceMaterial.SOLID -> R.string.material_solid
            }), mode == selected, { change(mode) }, Modifier.testTag("material-" + mode.name))
        }
    }
}

@Composable
private fun CardOptions(card: CardTuning, change: ((CardTuning) -> CardTuning) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MaterialChoices(requireNotNull(card.material)) { value -> change { it.copy(material = value) } }
        ValueSlider(stringResource(R.string.corner_style), requireNotNull(card.radius), 0..40, " dp",
            { value -> change { it.copy(radius = value) } }, "card-radius")
        ValueSlider(stringResource(R.string.card_opacity), requireNotNull(card.opacity), 0..100, "%",
            { value -> change { it.copy(opacity = value) } }, "card-opacity")
    }
}

@Composable
internal fun ValueSlider(label: String, value: Int, range: IntRange, suffix: String, commit: (Int) -> Unit, tag: String,
                         trackPreview: Boolean = false) {
    var draft by remember(value) { mutableFloatStateOf(value.toFloat()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Text(draft.roundToInt().toString() + suffix, color = LocalDecorativeAccent.current)
    }
    if (trackPreview) {
        val color = LocalDecorativeAccent.current
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().padding(horizontal = 8.dp).size(20.dp)) {
            drawLine(color, androidx.compose.ui.geometry.Offset(0f, center.y), androidx.compose.ui.geometry.Offset(size.width, center.y),
                draft.roundToInt().coerceIn(range).dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
    Slider(draft, { draft = it }, Modifier.testTag(tag), valueRange = range.first.toFloat()..range.last.toFloat(),
        onValueChangeFinished = { commit(draft.roundToInt()) },
        colors = androidx.compose.material.SliderDefaults.colors(thumbColor = LocalDecorativeAccent.current, activeTrackColor = LocalDecorativeAccent.current))
}

@Composable
internal fun ThemePresetsScene(model: MainViewModel, settings: AppSettings, bottom: Dp) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var updating by rememberSaveable { mutableStateOf<String?>(null) }
    ThemeAlbum(model.themeImages, settings, bottom, add = { adding = true },
        rename = { renaming = it }, update = { updating = it }, remove = { removing = it },
        apply = { model.applyThemePreset(it) })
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
