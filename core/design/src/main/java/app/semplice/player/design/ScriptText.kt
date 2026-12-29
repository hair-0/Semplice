package app.semplice.player.design

import androidx.compose.material.LocalTextStyle
import androidx.compose.material.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shadow
import app.semplice.player.data.BackgroundKind
import app.semplice.player.data.ThemePack
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import app.semplice.player.data.StylePage
import app.semplice.player.data.TextRole
import app.semplice.player.R
import app.semplice.player.data.fontFile

// Only the full player and its illustration opt in, and only for high-variance photos.
internal val LocalPlayerPhotoHalo = androidx.compose.runtime.compositionLocalOf { false }
internal val LocalLyricRole = androidx.compose.runtime.compositionLocalOf { TextRole.LYRICS }
internal val LocalChineseFont = staticCompositionLocalOf<FontFamily?> { null }
internal val LocalWenKai = androidx.compose.runtime.compositionLocalOf<FontFamily> { FontFamily.Default }
internal val LocalWenKaiRequest = androidx.compose.runtime.compositionLocalOf<androidx.compose.runtime.MutableState<Boolean>?> { null }

@Composable private fun RequestWenKai() {
    val request = LocalWenKaiRequest.current ?: return
    androidx.compose.runtime.SideEffect { request.value = true }
}

internal val LocalNumberFont = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

@Composable
internal fun typeface(key: String, fallback: FontFamily): FontFamily {
    val context = LocalContext.current
    if (key == "notoSans" || key == "notoSerif") {
        // Legacy presets keep their identifier. A user can prepare Noto from Storage.
        val label = if (key == "notoSans") "Noto Sans SC" else "Noto Serif SC"
        val name = app.semplice.player.data.catalogFonts.first { it.label == label }.digest + ".font"
        return typeface(name, if (key == "notoSans") FontFamily.SansSerif else FontFamily.Serif)
    }
    if (key == "lxgw") {
        return androidx.compose.runtime.produceState(fallback, key, fallback) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try { bundledChineseFont(context, key) } catch (_: Exception) { fallback }
            }
        }.value
    }
    return remember(key, fallback) {
        val resource = when (key) {
            "inter" -> R.font.inter
            "crimson" -> R.font.crimsontext
            "script" -> R.font.dancing_script
            else -> null
        }
        when {
            resource != null -> FontFamily(Font(resource))
            else -> fontFile(context, key)?.takeIf { it.isFile }?.let {
                runCatching { FontFamily(Font(it)) }.getOrNull()
            } ?: fallback
        }
    }
}

private fun cjk(code: Int) = code >= 0x80 && (Character.UnicodeScript.of(code) in cjkScripts ||
    code in 0x3000..0x303F || code in 0xFF01..0xFF60)
private val cjkScripts = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.BOPOMOFO)

internal fun styledScripts(text: String, chinese: FontFamily, size: TextUnit = TextUnit.Unspecified): AnnotatedString = buildAnnotatedString {
    append(text)
    var from = -1
    var index = 0
    while (index < text.length) {
        val code = text.codePointAt(index)
        if (cjk(code)) {
            if (from < 0) from = index
        } else if (from >= 0) {
            addStyle(SpanStyle(fontFamily = chinese, fontSize = size), from, index)
            from = -1
        }
        index += Character.charCount(code)
    }
    if (from >= 0) addStyle(SpanStyle(fontFamily = chinese, fontSize = size), from, text.length)
}

@Composable
internal fun ScriptText(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified, fontWeight: FontWeight? = null, textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified, overflow: TextOverflow = TextOverflow.Clip, maxLines: Int = Int.MAX_VALUE,
    style: TextStyle = LocalTextStyle.current, wallpaperShadow: Boolean = true,
    onTextLayout: (androidx.compose.ui.text.TextLayoutResult) -> Unit = {}) {
    val page = LocalStylePage.current
    val typography = androidx.compose.material.MaterialTheme.typography
    val role = when {
        page == StylePage.LYRICS -> LocalLyricRole.current
        style == typography.button -> TextRole.CONTROLS
        style == typography.h5 || style == typography.h6 || style == typography.subtitle1 -> TextRole.TITLE
        else -> TextRole.BODY
    }
    val visual = LocalStyleSettings.current.visual
    val opts = visual.typeOverrides
    val layers = if (opts.isEmpty()) emptyList() else remember(opts, page, role) {
        val layer = role == TextRole.TRANSLATION || role == TextRole.PRONUNCIATION
        listOfNotNull(opts["$page/$role"], if (layer) opts["$page/LYRICS"] else null, opts["$page/ALL"],
            opts["GLOBAL/$role"], if (layer) opts["GLOBAL/LYRICS"] else null, opts["GLOBAL/ALL"])
    }
    val choice = layers.firstOrNull()
    val chineseKey = layers.firstNotNullOfOrNull { it.chinese }
    val useWenKai = (chineseKey ?: visual.chinese) == "lxgw"
    val chinese = if (useWenKai) LocalWenKai.current
        else chineseKey?.let { typeface(it, FontFamily.Default) } ?: LocalChineseFont.current
    val english = layers.firstNotNullOfOrNull { it.english }?.let { typeface(it, FontFamily.Default) }
    val baseSize = if (fontSize.isSp) fontSize else style.fontSize
    val hanSize = if (choice != null && baseSize.isSp) baseSize * (choice.chineseSize / 100f) else TextUnit.Unspecified
    val annotated = remember(text, chinese, hanSize) {
        if (chinese == null && !hanSize.isSp) AnnotatedString(text) else styledScripts(text, chinese ?: FontFamily.Default, hanSize)
    }
    if (useWenKai && annotated.spanStyles.isNotEmpty()) RequestWenKai()
    val settings = LocalStyleSettings.current
    val pack = if (androidx.compose.material.MaterialTheme.colors.isLight) ThemePack.LIGHT else ThemePack.DARK
    val background = if (wallpaperShadow && page != StylePage.PLAYER && page != StylePage.LYRICS)
        settings.background(pack, page) else null
    val resolved = if (english == null) style else style.copy(fontFamily = english)
    val playerHalo = wallpaperShadow && (page == StylePage.PLAYER || page == StylePage.LYRICS) && LocalPlayerPhotoHalo.current
    val readable = if (resolved.shadow == null && (playerHalo || background?.kind == BackgroundKind.IMAGE && background.visibility > 0)) {
        val ink = if (color != Color.Unspecified) color else androidx.compose.material.LocalContentColor.current
        val halo = if (ink.luminance() > .179f) Color.Black else Color.White
        resolved.copy(shadow = Shadow(halo.copy(alpha = if (playerHalo) .74f else .92f), blurRadius = with(androidx.compose.ui.platform.LocalDensity.current) { 2f * density }))
    } else resolved
    MaterialText(annotated, modifier, color = color, onTextLayout = onTextLayout,
        fontSize = if (choice != null && baseSize.isSp) baseSize * (choice.englishSize / 100f) else fontSize,
        fontWeight = layers.firstNotNullOfOrNull { it.weight }?.let { FontWeight(it.coerceIn(1, 1000)) } ?: fontWeight,
        textAlign = textAlign, lineHeight = lineHeight, overflow = overflow, maxLines = maxLines,
        style = readable)
}

@Composable
internal fun scriptInput(): androidx.compose.ui.text.input.VisualTransformation {
    val chinese = LocalChineseFont.current
    if (LocalStyleSettings.current.visual.chinese == "lxgw") RequestWenKai()
    return remember(chinese) {
        if (chinese == null) androidx.compose.ui.text.input.VisualTransformation.None else
            androidx.compose.ui.text.input.VisualTransformation { original ->
                val spans = styledScripts(original.text, chinese).spanStyles
                val styled = buildAnnotatedString {
                    append(original)
                    spans.forEach { addStyle(it.item, it.start, it.end) }
                }
                androidx.compose.ui.text.input.TransformedText(styled, androidx.compose.ui.text.input.OffsetMapping.Identity)
            }
    }
}
