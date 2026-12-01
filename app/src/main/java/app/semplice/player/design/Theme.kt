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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.semplice.player.data.ThemeMode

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
internal fun SempliceTheme(mode: ThemeMode, dynamicColor: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val dark = mode.isDark(isSystemInDarkTheme())
    val base = if (dark) ariaDark else ariaLight
    // Wallpaper color is used for fills only. Text and icons always use the theme's ink.
    val accent = if (dynamicColor && Build.VERSION.SDK_INT >= 31) {
        val id = if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600
        Color(resources.getColor(id, context.theme))
    } else if (dark) Color(0xFFBDC8F3) else Color(0xFF354A82)
    SideEffect {
        context.activity()?.window?.let { window ->
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
            window.isNavigationBarContrastEnforced = false
        }
    }
    CompositionLocalProvider(LocalDecorativeAccent provides accent) {
        MaterialTheme(
            colors = base,
            shapes = Shapes(RoundedCornerShape(4.dp), RoundedCornerShape(8.dp), RoundedCornerShape(12.dp)),
            typography = ariaTypography,
        ) {
            CompositionLocalProvider(LocalContentColor provides base.onSurface, LocalContentAlpha provides 1f, content = content)
        }
    }
}

internal val LocalDecorativeAccent = staticCompositionLocalOf { Color(0xFF354A82) }

internal tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
