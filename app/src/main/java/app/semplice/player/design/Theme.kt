package app.semplice.player.design

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.LocalContentAlpha
import androidx.compose.material.LocalContentColor
import androidx.compose.material.Shapes
import androidx.compose.material.Typography
import androidx.compose.material.darkColors
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.Dp
import app.semplice.player.data.FontChoice
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.semplice.player.data.AccentMode
import app.semplice.player.data.AppSettings
import app.semplice.player.data.ThemePack

private val ariaLight = lightColors(
    primary = Color.Black, secondary = Color.Black,
    background = Color(0xFFFAFAF8), surface = Color(0xFFFFFFFF),
    onPrimary = Color.White, onSecondary = Color.White,
    onBackground = Color.Black, onSurface = Color.Black,
    error = Color(0xFFAE271F), onError = Color.White,
)
private val ariaDark = darkColors(
    primary = Color.White, secondary = Color.White,
    background = Color(0xFF191B20), surface = Color(0xFF24272F),
    onPrimary = Color.Black, onSecondary = Color.Black,
    onBackground = Color.White, onSurface = Color.White,
)
private val ariaTypography = Typography(
    h4 = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Light, lineHeight = 40.sp),
    h5 = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Normal, lineHeight = 30.sp),
    h6 = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium, lineHeight = 26.sp),
    subtitle1 = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp),
    body1 = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    body2 = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    caption = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    overline = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.5.sp, lineHeight = 17.sp),
    button = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
)

@Composable
internal fun SempliceTheme(settings: AppSettings, normalSystemBars: Boolean, staticPreview: Boolean = false,
    content: @Composable () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val dark = settings.effectiveTheme(isSystemInDarkTheme()) == ThemePack.DARK
    val base = themePalette(dark)
    // Neutral ink remains independent of accent. Opt specific controls into the accent.
    val accent = if (settings.accent == AccentMode.WALLPAPER && Build.VERSION.SDK_INT >= 31) {
        val id = if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600
        Color(resources.getColor(id, context.theme))
    } else fixedAccent(settings.accent, dark)
    SideEffect {
        if (normalSystemBars) updateSystemBars(context, !dark)
    }
    val fallback = when (settings.font) {
        FontChoice.SYSTEM -> FontFamily.Default
        FontChoice.SANS -> FontFamily.SansSerif
        FontChoice.SERIF -> FontFamily.Serif
    }
    val english = typeface(settings.visual.english, fallback)
    // A Latin-only library does not need to allocate the full CJK font. One demand
    // flag per theme serves both global and per-page text. Catalog files are untouched.
    val usesWenKai = settings.visual.chinese == "lxgw" ||
        settings.visual.typeOverrides.values.any { it.chinese == "lxgw" }
    val requestWenKai = remember(usesWenKai) { androidx.compose.runtime.mutableStateOf(false) }
    val wenKai = if (usesWenKai && requestWenKai.value) typeface("lxgw", fallback) else fallback
    val chinese = if (settings.visual.chinese == "lxgw") wenKai else typeface(settings.visual.chinese, fallback)
    val numbers = typeface(settings.visual.numbers, fallback)
    val type = remember(english, settings.fontPercent) { themedTypography(english, settings.fontPercent) }
    val card = settings.visual.card(null, settings.corners.radius, 100)
    val radius = requireNotNull(card.radius).dp
    CompositionLocalProvider(LocalWallpaperMotion provides (if (staticPreview) LocalWallpaperMotion.current else remember { WallpaperMotion() }),
        // A gallery may show many static samples. The host already observes power and display changes.
        LocalRenderPolicy provides (if (staticPreview) LocalRenderPolicy.current else rememberRenderPolicy(settings.visual.glassQuality)),
        LocalDecorativeAccent provides accent, LocalGlassEnabled provides (settings.material != app.semplice.player.data.SurfaceMaterial.SOLID),
        LocalStyleSettings provides settings, LocalNumberFont provides numbers,
        LocalWenKai provides wenKai,
        LocalWenKaiRequest provides requestWenKai.takeIf { usesWenKai && !it.value },
        LocalChineseFont provides chinese.takeIf { settings.visual.chinese != "system" || settings.visual.english != "system" },
        LocalCornerRadius provides radius) {
        MaterialTheme(
            colors = base,
            shapes = Shapes(RoundedCornerShape(radius / 4), RoundedCornerShape(radius / 2), RoundedCornerShape(radius)),
            typography = type,
        ) {
            CompositionLocalProvider(LocalContentColor provides base.onSurface, LocalContentAlpha provides 1f, content = content)
        }
    }
}

internal fun fixedAccent(mode: AccentMode, dark: Boolean): Color = when (mode) {
    AccentMode.PURPLE -> if (dark) Color(0xFFD6B8FF) else Color(0xFF6439A2)
    AccentMode.TEAL -> if (dark) Color(0xFF83E5CD) else Color(0xFF006758)
    else -> if (dark) Color(0xFFA4C5FF) else Color(0xFF174FAD)
}

private fun themedTypography(family: FontFamily, percent: Int): Typography {
    val scale = percent / 100f
    fun TextStyle.custom() = copy(fontFamily = family, fontSize = if (fontSize.isSpecified) fontSize * scale else fontSize,
        lineHeight = if (lineHeight.isSpecified) lineHeight * scale else lineHeight)
    return with(ariaTypography) {
        copy(h1 = h1.custom(), h2 = h2.custom(), h3 = h3.custom(), h4 = h4.custom(), h5 = h5.custom(), h6 = h6.custom(),
            subtitle1 = subtitle1.custom(), subtitle2 = subtitle2.custom(), body1 = body1.custom(), body2 = body2.custom(),
            button = button.custom(), caption = caption.custom(), overline = overline.custom())
    }
}

internal val LocalStyleSettings = staticCompositionLocalOf { AppSettings() }
internal val LocalGlassEnabled = staticCompositionLocalOf { true }
internal val LocalCornerRadius = staticCompositionLocalOf<Dp> { 16.dp }
@Composable internal fun favoriteInk() = if (MaterialTheme.colors.isLight) Color(0xFFC62845) else Color(0xFFFF647C)
internal val LocalDecorativeAccent = staticCompositionLocalOf { fixedAccent(AccentMode.BLUE, false) }
// A page override is scoped below the app theme, including queue and lyric overlays.
internal object LocalCardOpacity {
    val current: Float
        @Composable get() {
            val settings = LocalStyleSettings.current
            val pack = if (MaterialTheme.colors.isLight) ThemePack.LIGHT else ThemePack.DARK
            val wallpaper = settings.background(pack, LocalStylePage.current)
            return (settings.visual.cards.opacity ?: wallpaper?.surfaceOpacity ?: 60).coerceIn(0, 100) / 100f
        }
}
internal fun themePalette(dark: Boolean) = if (dark) ariaDark else ariaLight

internal fun updateSystemBars(context: Context, light: Boolean) {
    context.activity()?.window?.let { window ->
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
        window.isNavigationBarContrastEnforced = false
    }
}

@Composable
internal fun themeCardColor() = MaterialTheme.colors.surface.copy(alpha = LocalCardOpacity.current)

internal tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
