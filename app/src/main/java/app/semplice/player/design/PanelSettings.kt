package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.semplice.player.data.ContrastMode
import app.semplice.player.data.SurfaceMaterial
import app.semplice.player.data.VisualStyle
import kotlin.math.roundToInt

@Composable
internal fun PanelSettings(style: VisualStyle, apply: (Int, Int) -> Unit) {
    val t = labels()
    val title = t("弹出面板", "Pop-up panels")
    val opacityLabel = t("面板不透明度", "Panel opacity")
    val frostLabel = t("磨砂强度", "Blur strength")
    var editing by rememberSaveable { mutableStateOf(false) }
    val savedOpacity = style.panelOpacity.coerceIn(50, 100)
    val savedFrost = style.panelFrost.coerceIn(0, 100)
    SettingRow(title, t("不透明度 $savedOpacity% · 磨砂 $savedFrost%", "Opacity $savedOpacity% · Blur $savedFrost%"),
        Glyph.Layers, "panel-settings") { editing = true }
    if (!editing) return

    var opacity by rememberSaveable { mutableIntStateOf(savedOpacity) }
    var frost by rememberSaveable { mutableIntStateOf(savedFrost) }
    val material = LocalStyleSettings.current.material
    val supported = isGlassBlurAvailable(includeLiquid = true)
    val treatment = panelTreatment(style.copy(panelOpacity = opacity, panelFrost = frost), material, supported)
    val effective = treatment.effectiveOpacity(treatment.radiusPx > 0)
    // Keep the editor itself opaque, even if the user is correcting an unreadable setting.
    GlassAlert({ editing = false }, title = { ScriptText(title) },
        modifier = Modifier.padding(horizontal = 16.dp).testTag("panel-editor"),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        confirmButton = {
            PillAction({ apply(opacity, frost); editing = false }, Modifier.testTag("panel-apply"), primary = true) {
                ScriptText(t("应用", "Apply"))
            }
        }, dismissButton = {
            SmallAction({ editing = false }, Modifier.testTag("panel-cancel")) { ScriptText(t("取消", "Cancel")) }
        }, text = {
            // GlassAlert gives the body a finite height. Allow large type to scroll
            // past that limit without shrinking the sliders or the reset action.
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PanelPreview(treatment)
                val hint = when {
                    material == SurfaceMaterial.SOLID || style.contrastMode == ContrastMode.HIGH ->
                        t("纯色或高对比度模式下使用不透明底色，仍可保存偏好。",
                            "Solid and high contrast modes keep panels opaque. Your preferences are saved.")
                    !supported || frost == 0 ->
                        t("磨砂关闭或不可用时，不透明度至少为 96%。", "With blur off or unavailable, opacity is at least 96%.")
                    effective > opacity ->
                        t("统一衬底模式下，不透明度至少为 $effective%。", "Backed controls keep opacity at $effective% or higher.")
                    else -> t("用于更多菜单、封面显示模式等面板。", "Applies to menus and panels such as cover display.")
                }
                ScriptText(hint, style = MaterialTheme.typography.body2, color = supportingColor())
                PanelSlider(opacityLabel, opacity, 50, "panel-opacity") { opacity = it }
                PanelSlider(frostLabel, frost, 0, "panel-frost") { frost = it }
                SmallAction({
                    val defaults = VisualStyle()
                    opacity = defaults.panelOpacity
                    frost = defaults.panelFrost
                }, Modifier.testTag("panel-reset")) { ScriptText(t("恢复默认值", "Reset to defaults")) }
            }
        })
}

@Composable
private fun PanelSlider(label: String, value: Int, min: Int, tag: String, change: (Int) -> Unit) {
    val accent = LocalDecorativeAccent.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScriptText(label, Modifier.weight(1f))
            ScriptText("$value%", color = controlInk(accent))
        }
        Slider(value.toFloat(), { change(it.roundToInt().coerceIn(min, 100)) },
            Modifier.testTag(tag).semantics { contentDescription = label; stateDescription = "$value%" },
            valueRange = min.toFloat()..100f,
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent))
    }
}

@Composable
private fun PanelPreview(treatment: PanelTreatment) {
    val t = labels()
    val active = treatment.radiusPx > 0
    val radius = with(LocalDensity.current) { treatment.radiusPx.toDp() }
    // Only blur the synthetic background. No screen capture, user artwork or second player.
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colors.background)
        .testTag("panel-preview").clearAndSetSemantics {
            contentDescription = t("面板预览", "Panel preview")
        }, contentAlignment = Alignment.Center) {
        Column(Modifier.matchParentSize().then(if (active) Modifier.blur(radius) else Modifier)
            .padding(6.dp), verticalArrangement = Arrangement.SpaceEvenly) {
            repeat(3) { index ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).background(Brush.linearGradient(listOf(
                        Color(0xFF403B8A), Color(0xFFDF7193), Color(0xFFFFDA99))), RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center) { GlyphIcon(Glyph.Music, tint = Color.White, size = 20.dp) }
                    ScriptText(t("曲目 ${index + 1}    精选专辑", "Track ${index + 1}    Featured album"),
                        Modifier.padding(start = 8.dp), maxLines = 1)
                }
            }
        }
        WindowPanel(active, RoundedCornerShape(14.dp), Modifier.fillMaxWidth().padding(16.dp),
            floating = treatment) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ScriptText(t("更多", "More"), style = MaterialTheme.typography.subtitle1)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlyphIcon(Glyph.PlaylistAdd, size = 18.dp)
                    ScriptText(t("添加到歌单", "Add to playlist"), Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}
