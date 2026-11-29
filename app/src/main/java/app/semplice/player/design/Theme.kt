package app.semplice.player.design

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Shapes
import androidx.compose.material.Typography
import androidx.compose.material.darkColors
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

private val ariaLight = lightColors(
    primary = Color(0xFF354A82), secondary = Color(0xFF354A82),
    background = Color(0xFFFAFAF8), surface = Color(0xFFFFFFFF),
    onPrimary = Color.White, onSecondary = Color.White,
    onBackground = Color(0xFF17191F), onSurface = Color(0xFF17191F),
    error = Color(0xFFAE271F), onError = Color.White,
)
private val ariaDark = darkColors(
    primary = Color(0xFFBDC8F3), secondary = Color(0xFFBDC8F3),
    background = Color(0xFF191B20), surface = Color(0xFF24272F),
    onPrimary = Color(0xFF182C5C), onSecondary = Color(0xFF182C5C),
    onBackground = Color(0xFFF5F1E9), onSurface = Color(0xFFF5F1E9),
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
internal fun SempliceTheme(dynamicColor: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val dark = isSystemInDarkTheme()
    val base = if (dark) ariaDark else ariaLight
    val colors = if (dynamicColor && Build.VERSION.SDK_INT >= 31) {
        // Android exposes the wallpaper-derived Material You tonal palettes directly.
        fun tone(id: Int) = Color(resources.getColor(id, context.theme))
        val primary = tone(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
        val onPrimary = if (dark) tone(android.R.color.system_accent1_800) else Color.White
        val onSurface = tone(if (dark) android.R.color.system_neutral1_50 else android.R.color.system_neutral1_900)
        base.copy(
            primary = primary, onPrimary = onPrimary, secondary = primary, onSecondary = onPrimary,
            background = tone(if (dark) android.R.color.system_neutral1_900 else android.R.color.system_neutral1_10),
            surface = tone(if (dark) android.R.color.system_neutral1_800 else android.R.color.system_neutral1_0),
            onBackground = onSurface, onSurface = onSurface,
        )
    } else base
    SideEffect {
        context.activity()?.window?.let { window ->
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(
        colors = colors,
        shapes = Shapes(RoundedCornerShape(4.dp), RoundedCornerShape(8.dp), RoundedCornerShape(12.dp)),
        typography = ariaTypography,
        content = content,
    )
}

internal tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
