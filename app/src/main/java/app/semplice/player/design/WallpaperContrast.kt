package app.semplice.player.design

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.luminance
import app.semplice.player.data.ContrastMode
import app.semplice.player.data.ThemePack

// A local luminance bound is continuous across the whole image. It works on the live frame
// after blur, without reading screenshots back from the GPU or recomposing song rows.
internal const val LUMINANCE_GUARD = """
uniform shader wall;
uniform float opacity;
uniform float3 base;
uniform float lightMode;
uniform float limit;
half4 main(float2 p) {
    half4 pixel = wall.eval(p);
    float3 color = float3(pixel.rgb) * opacity + base * (1.0 - opacity * pixel.a);
    float3 linear = toLinearSrgb(color);
    float value = dot(linear, float3(0.2126,0.7152,0.0722));
    float3 result;
    if (lightMode > 0.5) {
        float amount = clamp((limit - value) / max(1.0 - value, 0.001), 0.0, 1.0);
        result = mix(linear, float3(1.0), amount);
    } else {
        result = linear * min(1.0, limit / max(value, 0.001));
    }
    return half4(fromLinearSrgb(result), 1.0);
}
"""

@RequiresApi(33)
private fun wallpaperGuard(background: Color, dark: Boolean, opacity: Float, strong: Boolean): RenderEffect {
    val guard = RuntimeShader(LUMINANCE_GUARD)
    guard.setFloatUniform("opacity", opacity.coerceIn(0f, 1f))
    guard.setFloatUniform("base", background.red, background.green, background.blue)
    guard.setFloatUniform("lightMode", if (dark) 0f else 1f)
    guard.setFloatUniform("limit", if (dark) { if (strong) .095f else .178f } else if (strong) .32f else .19f)
    return android.graphics.RenderEffect.createRuntimeShaderEffect(guard, "wall").asComposeRenderEffect()
}

@Composable internal fun wallpaperContrast(appearance: Color, dark: Boolean, opacity: Float, thumbnail: Boolean): RenderEffect? {
    val style = LocalStyleSettings.current.visual
    if (Build.VERSION.SDK_INT < 33 || thumbnail || style.efficientGlass) return null
    return remember(appearance, dark, opacity, style.contrastMode) {
        runCatching { wallpaperGuard(appearance, dark, opacity, style.contrastMode == ContrastMode.HIGH) }.getOrNull()
    }
}

internal fun contrastRatio(a: Float, b: Float) = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)

@Composable internal fun Modifier.controlContrast(ink: Color): Modifier {
    val settings = LocalStyleSettings.current
    val light = MaterialTheme.colors.isLight
    val mode = settings.visual.contrastMode
    if (mode == ContrastMode.AUTO && settings.background(if (light) ThemePack.LIGHT else ThemePack.DARK,
            LocalStylePage.current) == null) return this
    val lum = ink.luminance()
    // Use the least favourable wallpaper shade allowed by the local contrast filter.
    val worst = if (light) .19f else .178f
    if (mode == ContrastMode.AUTO && contrastRatio(lum, worst) >= 3f &&
        (light && lum < worst || !light && lum > worst)) return this
    val base = if (lum > .18f) Color.Black else Color.White
    val opacity = when (mode) {
        ContrastMode.HIGH -> .95f
        ContrastMode.BACKED -> .64f
        ContrastMode.AUTO -> .61f
    }
    return background(base.copy(alpha = opacity), CircleShape)
}
