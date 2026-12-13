package app.semplice.player.design

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.playback.DesktopLineMode
import app.semplice.player.sempliceGraph

@Composable
internal fun DesktopLyricsOptions(model: MainViewModel) {
    val context = LocalContext.current
    val prefs = context.sempliceGraph.desktopLyrics
    val style by prefs.style.collectAsStateWithLifecycle()
    var permissionPrompt by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val granted = Settings.canDrawOverlays(context)
        prefs.edit { it.copy(enabled = granted) }
        if (!granted) model.showMessage(R.string.desktop_denied)
    }
    LifecycleResumeEffect(context) {
        if (!Settings.canDrawOverlays(context) && prefs.style.value.enabled) prefs.edit { it.copy(enabled = false) }
        onPauseOrDispose { }
    }
    if (permissionPrompt) GlassAlert({ permissionPrompt = false },
        title = { ScriptText(stringResource(R.string.desktop_lyrics)) },
        text = { ScriptText(stringResource(R.string.desktop_grant)) },
        confirmButton = { PillAction({
            permissionPrompt = false
            runCatching {
                launcher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + context.packageName)))
            }.onFailure { model.showMessage(R.string.desktop_denied) }
        }) { ScriptText(stringResource(R.string.desktop_allow)) } },
        dismissButton = { androidx.compose.material.TextButton({ permissionPrompt = false }) {
            ScriptText(stringResource(R.string.cancel))
        } })
    Column(Modifier.fillMaxWidth()) {
        SwitchRow(stringResource(R.string.desktop_lyrics), stringResource(R.string.desktop_hint), style.enabled,
            true, "desktop-lyrics") { enabled ->
            if (enabled && !Settings.canDrawOverlays(context)) permissionPrompt = true
            else prefs.edit { it.copy(enabled = enabled) }
        }
        if (!style.enabled) return@Column
        SwitchRow(stringResource(R.string.desktop_lock), stringResource(R.string.desktop_lock_hint),
            style.locked, true, "desktop-lock") { locked -> prefs.edit { it.copy(locked = locked) } }
        if (!style.locked) ScriptText(stringResource(R.string.desktop_resize_hint), color = supportingColor(),
            style = MaterialTheme.typography.body2)
        PillAction({ prefs.resetGeometry() }) { ScriptText(stringResource(R.string.desktop_reset_size)) }
        SwitchRow(stringResource(R.string.desktop_highlight), stringResource(R.string.desktop_highlight_hint),
            style.highlight, true, "desktop-highlight") { checked -> prefs.edit { it.copy(highlight = checked) } }
        SwitchRow(stringResource(R.string.desktop_pause), null, style.hidePaused, true, "desktop-hide-paused") { hide ->
            prefs.edit { it.copy(hidePaused = hide) }
        }
        SwitchRow(stringResource(R.string.desktop_hide), null, style.hideInApp, true, "desktop-hide-in-app") { hide ->
            prefs.edit { it.copy(hideInApp = hide) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopLineMode.entries.forEach { mode ->
                ChoicePill(stringResource(when (mode) {
                    DesktopLineMode.ONE -> R.string.desktop_one
                    DesktopLineMode.TWO -> R.string.desktop_two
                    DesktopLineMode.BILINGUAL -> R.string.bilingual_lyrics
                }), mode == style.lines, { prefs.edit { it.copy(lines = mode) } })
            }
        }
        if (style.lines == DesktopLineMode.BILINGUAL) ScriptText(stringResource(R.string.desktop_bilingual_hint),
            Modifier.padding(top = 6.dp), color = supportingColor(), style = MaterialTheme.typography.caption)
        val fonts = listOf("sans-serif" to R.string.desktop_sans, "serif" to R.string.desktop_serif,
            "monospace" to R.string.desktop_mono, "sans-serif-rounded" to R.string.desktop_round)
        Row(Modifier.padding(vertical = 8.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            fonts.forEach { (name, label) -> ChoicePill(stringResource(label), style.font == name,
                { prefs.edit { it.copy(font = name) } }) }
        }
        androidx.compose.material.Text(stringResource(R.string.desktop_lyrics), Modifier.fillMaxWidth()
            .background(Color(style.background).copy(alpha = style.backgroundOpacity / 100f), RoundedCornerShape(18.dp))
            .padding(10.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            color = Color(if (style.highlight) style.highlightColor else style.color).copy(alpha = style.opacity / 100f), fontSize = style.textSize.sp,
            fontFamily = when (style.font) { "serif" -> FontFamily.Serif; "monospace" -> FontFamily.Monospace; else -> FontFamily.SansSerif })
        ValueSlider(stringResource(R.string.desktop_size), style.textSize, 12..42, " sp",
            { size -> prefs.edit { it.copy(textSize = size) } }, "desktop-size")
        ValueSlider(stringResource(R.string.desktop_outline), style.outline, 0..5, " dp",
            { width -> prefs.edit { it.copy(outline = width) } }, "desktop-outline")
        DesktopColors(stringResource(R.string.desktop_text_color), style.color) { color -> prefs.edit { it.copy(color = color) } }
        if (style.highlight) DesktopColors(stringResource(R.string.desktop_highlight_color), style.highlightColor) {
            color -> prefs.edit { it.copy(highlightColor = color) }
        }
        ValueSlider(stringResource(R.string.desktop_opacity), style.opacity, 20..100, "%",
            { opacity -> prefs.edit { it.copy(opacity = opacity) } }, "desktop-opacity")
        DesktopColors(stringResource(R.string.desktop_bg), style.background) { color -> prefs.edit { it.copy(background = color) } }
        ValueSlider(stringResource(R.string.desktop_bg_opacity), style.backgroundOpacity, 0..100, "%",
            { opacity -> prefs.edit { it.copy(backgroundOpacity = opacity) } }, "desktop-background-opacity")
    }
}

@Composable
private fun DesktopColors(title: String, selected: Int, onSelect: (Int) -> Unit) {
    ScriptText(title)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        listOf(Color.White, Color(0xff101116), Color(0xff70f0c4), Color(0xff89c2ff), Color(0xffffcf68),
            Color(0xffffa0c9), LocalDecorativeAccent.current).distinct().forEach { color ->
            val label = title + " #" + (color.toArgb() and 0xffffff).toString(16).padStart(6, '0')
            Box(Modifier.size(48.dp).semantics { contentDescription = label }
                .selectable(selected == color.toArgb(), role = Role.RadioButton) { onSelect(color.toArgb()) },
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(32.dp).border(if (selected == color.toArgb()) 3.dp else 1.dp,
                    if (selected == color.toArgb()) MaterialTheme.colors.primary else supportingColor(), CircleShape)
                    .padding(4.dp).background(color, CircleShape))
            }
        }
    }
}
