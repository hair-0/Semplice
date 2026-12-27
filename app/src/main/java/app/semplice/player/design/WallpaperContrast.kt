package app.semplice.player.design

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.lerp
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
private fun wallpaperGuard(background: Color, dark: Boolean, opacity: Float, mode: ContrastMode): RenderEffect {
    val guard = RuntimeShader(LUMINANCE_GUARD)
    guard.setFloatUniform("opacity", opacity.coerceIn(0f, 1f))
    guard.setFloatUniform("base", background.red, background.green, background.blue)
    guard.setFloatUniform("lightMode", if (dark) 0f else 1f)
    guard.setFloatUniform("limit", wallpaperLimit(!dark, mode))
    return android.graphics.RenderEffect.createRuntimeShaderEffect(guard, "wall").asComposeRenderEffect()
}

@Composable internal fun wallpaperContrast(appearance: Color, dark: Boolean, opacity: Float, thumbnail: Boolean): RenderEffect? {
    val style = LocalStyleSettings.current.visual
    if (Build.VERSION.SDK_INT < 33 || thumbnail || LocalRenderPolicy.current.efficient) return null
    return remember(appearance, dark, opacity, style.contrastMode) {
        runCatching { wallpaperGuard(appearance, dark, opacity, style.contrastMode) }.getOrNull()
    }
}

internal fun contrastRatio(a: Float, b: Float) = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)

internal fun wallpaperLimit(light: Boolean, mode: ContrastMode) = when (mode) {
    ContrastMode.HIGH -> if (light) .32f else .095f
    ContrastMode.BACKED -> if (light) .28f else .13f
    ContrastMode.AUTO -> if (light) .19f else .178f
}

// Keep the glyph on the correct side of the luminance bound. For example, a white
// glyph could contrast against the darkest light-mode patch, then vanish elsewhere.
internal fun readableGlyph(ink: Color, light: Boolean, mode: ContrastMode): Color {
    val worst = wallpaperLimit(light, mode)
    val target = if (mode == ContrastMode.HIGH) 4.5f else 3f
    fun readable(color: Color): Boolean {
        val luma = color.luminance()
        return (if (light) luma < worst else luma > worst) && contrastRatio(luma, worst) >= target
    }
    if (readable(ink)) return ink
    val preferred = if (light) Color.Black else Color.White
    var low = 0f
    var high = 1f
    repeat(7) {
        val mid = (low + high) * .5f
        if (readable(lerp(ink, preferred, mid))) high = mid else low = mid
    }
    return lerp(ink, preferred, high).copy(alpha = ink.alpha)
}

@Composable internal fun controlInk(ink: Color): Color {
    val settings = LocalStyleSettings.current
    val light = MaterialTheme.colors.isLight
    val page = LocalStylePage.current
    if (page == app.semplice.player.data.StylePage.PLAYER ||
        settings.background(if (light) ThemePack.LIGHT else ThemePack.DARK, page) == null) return ink
    val mode = settings.visual.contrastMode
    return remember(ink, mode, light) { readableGlyph(ink, light, mode) }
}

@Composable internal fun Modifier.controlGroup(): Modifier {
    val mode = LocalStyleSettings.current.visual.contrastMode
    return when (mode) {
        ContrastMode.AUTO -> this
        ContrastMode.BACKED -> background(MaterialTheme.colors.surface.copy(alpha = .46f))
        ContrastMode.HIGH -> background(MaterialTheme.colors.surface.copy(alpha = .78f))
    }
}
