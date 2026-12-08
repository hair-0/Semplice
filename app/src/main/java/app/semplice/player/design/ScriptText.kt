package app.semplice.player.design

import androidx.compose.material.LocalTextStyle
import androidx.compose.material.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import app.semplice.player.R
import app.semplice.player.data.fontFile

internal val LocalChineseFont = staticCompositionLocalOf<FontFamily?> { null }
internal val LocalNumberFont = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

@Composable
internal fun typeface(key: String, fallback: FontFamily): FontFamily {
    val context = LocalContext.current
    return remember(key, fallback) {
        val resource = when (key) {
            "inter" -> R.font.inter
            "crimson" -> R.font.crimsontext
            "notoSans" -> R.font.noto_sans_sc
            "notoSerif" -> R.font.noto_serif_sc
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

private fun cjk(code: Int) = Character.UnicodeScript.of(code) in cjkScripts ||
    code in 0x3000..0x303F || code in 0xFF01..0xFF60
private val cjkScripts = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.BOPOMOFO)

internal fun styledScripts(text: String, chinese: FontFamily): AnnotatedString = buildAnnotatedString {
    append(text)
    var from = -1
    var index = 0
    while (index < text.length) {
        val code = text.codePointAt(index)
        if (cjk(code)) {
            if (from < 0) from = index
        } else if (from >= 0) {
            addStyle(SpanStyle(fontFamily = chinese), from, index)
            from = -1
        }
        index += Character.charCount(code)
    }
    if (from >= 0) addStyle(SpanStyle(fontFamily = chinese), from, text.length)
}

@Composable
internal fun ScriptText(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified, fontWeight: FontWeight? = null, textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified, overflow: TextOverflow = TextOverflow.Clip, maxLines: Int = Int.MAX_VALUE,
    style: TextStyle = LocalTextStyle.current) {
    val chinese = LocalChineseFont.current
    val annotated = remember(text, chinese) { if (chinese == null) AnnotatedString(text) else styledScripts(text, chinese) }
    MaterialText(annotated, modifier, color = color, fontSize = fontSize, fontWeight = fontWeight,
        textAlign = textAlign, lineHeight = lineHeight, overflow = overflow, maxLines = maxLines, style = style)
}

@Composable
internal fun scriptInput(): androidx.compose.ui.text.input.VisualTransformation {
    val chinese = LocalChineseFont.current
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
