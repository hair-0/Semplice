package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.*
import kotlin.math.roundToInt

@Composable
internal fun EditBackground(page: StylePage, pack: ThemePack, edit: PageEdit, choose: (String) -> Unit,
    input: String?, hex: (String?) -> Unit, change: (PageEdit) -> Unit) {
    val t = labels()
    val current = edit.image(pack)
    val player = edit.player[pack.name]
    fun update(value: ThemeBackground?) = change(edit.withImage(pack, value))
    if (player != null) {
        BackgroundSource.entries.forEach { source ->
            val title = when (source) {
                BackgroundSource.GLOBAL -> t("跟随全局", "Follow global")
                BackgroundSource.COVER -> t("当前封面", "Current cover")
                BackgroundSource.CUSTOM -> t("自定义背景", "Custom background")
                BackgroundSource.SOLID -> t("纯色", "Solid color")
            }
            OptionRow(title, player.source == source, "background-source-$source") {
                hex(null)
                change(edit.withSource(pack, source))
            }
        }
        if (player.source == BackgroundSource.SOLID) {
            SolidPicker(player.color, input, hex) { change(edit.withSource(pack, BackgroundSource.SOLID, it)) }
        }
        if (player.source != BackgroundSource.CUSTOM) return
    }
    SettingRow(stringResource(R.string.motion_images), null, Glyph.Wallpaper, "wallpaper-choose") { choose("image/*") }
    SettingRow(stringResource(R.string.motion_video), null, Glyph.Play, "wallpaper-choose-video") { choose("video/mp4") }
    var gradients by rememberSaveable { mutableStateOf(current?.kind == BackgroundKind.GRADIENT) }
    DetailRow(stringResource(R.string.motion_gradient), null, gradients) { gradients = !gradients }
    if (gradients) {
        val names = listOf(R.string.motion_ocean, R.string.motion_dusk, R.string.motion_meadow, R.string.motion_orchid)
        gradientKeys.forEachIndexed { index, key ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("wallpaper-$key")
                .selectable(key == current?.file, role = Role.RadioButton) {
                    if (key != current?.file) {
                        update(ThemeBackground(key, blur = 0, visibility = 65, surfaceOpacity = current?.surfaceOpacity ?: 80))
                    }
                }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Brush.linearGradient(flowColors(key))))
                ScriptText(stringResource(names[index]), Modifier.weight(1f))
                if (current?.file == key) GlyphIcon(Glyph.Check, size = 18.dp)
            }
        }
    }
    ScriptText(stringResource(if (current?.kind == BackgroundKind.IMAGE) R.string.wallpaper_contrast else R.string.motion_hint),
        style = MaterialTheme.typography.caption, color = supportingColor())
    if (current == null) return
    Spacer(Modifier.height(12.dp))
    PageHairline()
    if (current.kind != BackgroundKind.GRADIENT) {
        SelectionFold(stringResource(R.string.epsilon_frame), WallpaperFit.entries, current.fit,
            { stringResource(it.label) }) { update(current.copy(fit = it)) }
        if (current.fit == WallpaperFit.CUSTOM) {
            ScriptText(stringResource(R.string.epsilon_drag), style = MaterialTheme.typography.caption)
            DraftSlider(R.string.epsilon_zoom, current.zoom, 100..400, "wallpaper-zoom") { update(current.copy(zoom = it)) }
            SmallAction({ update(current.copy(focusX = 5000, focusY = 5000, zoom = 100)) }) {
                ScriptText(stringResource(R.string.epsilon_center))
            }
        }
    }
    if (current.kind != BackgroundKind.IMAGE) {
        DraftSlider(R.string.motion_speed, current.speed, 50..200, "wallpaper-speed") { update(current.copy(speed = it)) }
    }
    DraftSlider(R.string.wallpaper_blur, current.blur, 0..60, "wallpaper-blur", "") { update(current.copy(blur = it)) }
    DraftSlider(R.string.wallpaper_visibility, current.visibility, 0..100, "wallpaper-visibility") { update(current.copy(visibility = it)) }
    DraftSlider(R.string.wallpaper_surface, current.surfaceOpacity, 0..100, "wallpaper-opacity") { update(current.copy(surfaceOpacity = it)) }
    if (current.kind == BackgroundKind.IMAGE) {
        SmallAction({ update(current.copy(visibility = 100, blur = 0)) }, Modifier.testTag("wallpaper-original")) {
            ScriptText(stringResource(R.string.wallpaper_original))
        }
    }
    SmallAction({ update(null) }, Modifier.testTag("wallpaper-remove")) {
        ScriptText(when (page) {
            StylePage.GLOBAL -> stringResource(R.string.remove)
            StylePage.PLAYER -> t("移除自定义背景", "Remove custom background")
            StylePage.LYRICS -> t("跟随播放详情", "Follow player")
            else -> stringResource(R.string.use_global)
        })
    }
}

@Composable
private fun DraftSlider(title: Int, value: Int, range: IntRange, tag: String, suffix: String = "%", set: (Int) -> Unit) {
    val label = stringResource(title)
    Row(verticalAlignment = Alignment.CenterVertically) {
        ScriptText(label, Modifier.weight(1f))
        ScriptText("$value$suffix")
    }
    Slider(value.toFloat(), { set(it.roundToInt().coerceIn(range)) },
        Modifier.testTag(tag).semantics { contentDescription = label },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        colors = SliderDefaults.colors(thumbColor = LocalDecorativeAccent.current, activeTrackColor = LocalDecorativeAccent.current))
}

internal fun parseSolidColor(value: String): Int? {
    val hex = value.trim().removePrefix("#")
    if (hex.length != 6 || hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return hex.toIntOrNull(16)?.or(0xff000000.toInt())
}

@Composable
private fun SolidPicker(chosen: Int?, input: String?, setInput: (String?) -> Unit, change: (Int?) -> Unit) {
    val t = labels()
    OptionRow(t("主题底色", "Theme surface"), chosen == null, "solid-default") { setInput(null); change(null) }
    val palette = listOf(0xFF182334, 0xFF202123, 0xFF193733, 0xFF513556, 0xFF824854, 0xFFD4DDE6, 0xFFE1E9D7, 0xFFF8EDDD)
    FlowRow {
        for (value in palette) {
            val color = Color(value)
            val selected = chosen == value.toInt()
            Box(Modifier.size(48.dp).clip(CircleShape)
                .selectable(selected, role = Role.RadioButton) { setInput(null); change(value.toInt()) }
                .semantics { contentDescription = "#%06X".format(value and 0xFFFFFF) },
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp).background(color, CircleShape)
                    .border(1.dp, MaterialTheme.colors.onSurface.copy(alpha = .30f), CircleShape))
                if (selected) GlyphIcon(Glyph.Check, tint = if (color.luminance() > .179f) Color.Black else Color.White)
            }
        }
    }
    val value = input ?: chosen?.let { "#%06X".format(it and 0xffffff) }.orEmpty()
    OutlinedTextField(value, { raw ->
        if (raw.length <= 16) {
            setInput(raw)
            parseSolidColor(raw)?.let(change)
        }
    }, Modifier.fillMaxWidth().testTag("solid-hex"),
        label = { ScriptText(t("自选颜色  #RRGGBB", "Custom color  #RRGGBB")) },
        singleLine = true, isError = input != null && parseSolidColor(value) == null)
}

@Composable
internal fun EditFonts(model: MainViewModel, page: StylePage, edit: PageEdit, visual: VisualStyle,
    role: TextRole, setRole: (TextRole) -> Unit, change: (PageEdit) -> Unit, performEdit: (suspend () -> Unit) -> Unit) {
    val t = labels()
    val options = when (page) {
        StylePage.GLOBAL -> TextRole.entries
        StylePage.LYRICS -> listOf(TextRole.ALL, TextRole.LYRICS, TextRole.TRANSLATION, TextRole.PRONUNCIATION)
        else -> listOf(TextRole.ALL, TextRole.TITLE, TextRole.BODY, TextRole.CONTROLS)
    }
    SelectionFold(stringResource(R.string.delta_role), options, role, {
        when (it) {
            TextRole.ALL -> stringResource(R.string.scope_all)
            TextRole.TITLE -> stringResource(R.string.scope_title)
            TextRole.BODY -> stringResource(R.string.scope_body)
            TextRole.CONTROLS -> stringResource(R.string.scope_controls)
            TextRole.LYRICS -> t("原文歌词", "Lead lyrics")
            TextRole.TRANSLATION -> t("译文歌词", "Translated lyrics")
            TextRole.PRONUNCIATION -> t("假名与罗马音", "Kana and romanization")
        }
    }, setRole)
    val previewSettings = LocalStyleSettings.current.copy(visual = visual)
    CompositionLocalProvider(LocalStyleSettings provides previewSettings, LocalStylePage provides page,
        LocalLyricRole provides role) {
        ScriptText("Semplice · 音乐 123", Modifier.padding(vertical = 12.dp), wallpaperShadow = false,
            style = when (role) {
                TextRole.TITLE -> MaterialTheme.typography.h6
                TextRole.CONTROLS -> MaterialTheme.typography.button
                else -> MaterialTheme.typography.body1
            })
    }
    val key = "$page/$role"
    val own = edit.fonts[key]
    fun adjust(value: TextTuning?) {
        change(edit.copy(fonts = if (value == null) edit.fonts - key else edit.fonts + (key to value)))
    }
    SwitchRow(stringResource(R.string.use_global), null, own == null, true, "font-inherit") {
        adjust(if (it) null else TextTuning())
    }
    if (own == null) return
    val context = LocalContext.current
    for (latin in listOf(true, false)) {
        val configured = if (latin) visual.english else visual.chinese
        val selected = (if (latin) own.english else own.chinese) ?: configured
        val fonts = catalogFonts.filter { it.slot == if (latin) FontSlot.ENGLISH else FontSlot.CHINESE }
        val defaults = if (latin) listOf("inter" to "Inter", "crimson" to "Crimson Text", "script" to "Dancing Script")
            else listOf("lxgw" to "霞鹜文楷")
        val choices = (listOf("system" to stringResource(R.string.font_system)) + defaults +
            fonts.map { it.digest + ".font" to it.label } +
            listOf(configured, selected).filter { it.endsWith(".font") }.map { it to stringResource(R.string.local_font) })
            .distinctBy { it.first }
        var expanded by rememberSaveable(key, latin) { mutableStateOf(false) }
        DetailRow(stringResource(if (latin) R.string.english_font else R.string.chinese_font),
            choices.find { it.first == selected }?.second, expanded) { expanded = !expanded }
        if (expanded) choices.forEach { (name, label) ->
            val remote = fonts.find { it.digest + ".font" == name }
            val download = remote != null && fontFile(context, name)?.isFile != true
            OptionRow(if (download) "$label ↓" else label, selected == name, "font-option-$name") {
                expanded = false
                val tuned = if (latin) own.copy(english = name) else own.copy(chinese = name)
                if (download) performEdit { model.themeImages.prefetchFont(remote); adjust(tuned) }
                else adjust(tuned)
            }
        }
    }
    DraftSlider(R.string.english_size, own.englishSize, 70..175, "latin-scale") { adjust(own.copy(englishSize = it)) }
    DraftSlider(R.string.chinese_size, own.chineseSize, 70..175, "han-scale") { adjust(own.copy(chineseSize = it)) }
    DraftSlider(R.string.font_weight, own.weight ?: 400, 100..900, "font-weight", "") { adjust(own.copy(weight = it)) }
}
