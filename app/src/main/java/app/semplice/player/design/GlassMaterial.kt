package app.semplice.player.design

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.semplice.player.data.HomeCard
import app.semplice.player.data.SurfaceMaterial
import app.semplice.player.data.ThemeBackground
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.effects.runtimeShaderEffect
import com.kyant.backdrop.effects.vibrancy

internal data class GlassLayers(
    val liquid: LayerBackdrop?, val frost: LayerBackdrop?, val uniformWallpaper: Boolean = false,
) {
    val hasFrost get() = frost != null
}

internal fun Modifier.glassSource(layers: GlassLayers): Modifier {
    val source = layers.liquid ?: layers.frost ?: return this
    return layerBackdrop(source)
}

internal val LocalWallpaperLayers = staticCompositionLocalOf { GlassLayers(null, null) }
internal val LocalPageLayers = staticCompositionLocalOf { GlassLayers(null, null) }
internal val LocalEditTrack = staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable
internal fun rememberGlassLayers(modes: Set<SurfaceMaterial>): GlassLayers {
    if (LocalRenderPolicy.current.efficient) return GlassLayers(null, null)
    val liquid = SurfaceMaterial.LIQUID in modes
    val frost = SurfaceMaterial.FROSTED in modes || liquid && Build.VERSION.SDK_INT < 33
    if (Build.VERSION.SDK_INT < 31 || !liquid && !frost) return GlassLayers(null, null)
    // Frost and refraction use different effects on the same recorded pixels.
    val layer = rememberLayerBackdrop()
    return GlassLayers(layer.takeIf { liquid && Build.VERSION.SDK_INT >= 33 }, layer.takeIf { frost })
}

@Composable
internal fun rememberWallpaperLayers(background: ThemeBackground?, modes: Set<SurfaceMaterial>): GlassLayers {
    // Blurring or refracting a uniform wallpaper returns the same color. Avoid recording
    // offscreen layers for every settings row and both theme previews in that case.
    return if (background == null) GlassLayers(null, null, uniformWallpaper = true) else rememberGlassLayers(modes)
}

// Sample the recorded scene, before surface tint and foreground controls are composited.
private const val bloomShader = """
    uniform shader scene;
    uniform float radius;
    uniform float strength;
    half4 main(float2 p) {
        half4 original = scene.eval(p);
        half3 light = (scene.eval(p + float2(radius,0)).rgb + scene.eval(p - float2(radius,0)).rgb
                    + scene.eval(p + float2(0,radius)).rgb + scene.eval(p - float2(0,radius)).rgb) * 0.25;
        half energy = smoothstep(0.15, 0.85, max(light.r,max(light.g,light.b)));
        return half4(min(half3(original.a), original.rgb + light * (1.0 - original.rgb) * energy * strength), original.a);
    }
"""
internal fun BackdropEffectScope.sceneBloom(strength: Float = .4f) {
    runtimeShaderEffect("semplice-scene-bloom", bloomShader, "scene") {
        setFloatUniform("radius", 5.dp.toPx())
        setFloatUniform("strength", strength)
    }
}

// Only the rim catches light. Keep the glass interior untinted, including on devices
// where Android cannot render refraction. The thin neutral seam is visible on white.
internal fun Modifier.liquidRim(shape: Shape, strong: Boolean = false, amount: Float = 1f): Modifier {
    val strength = amount.coerceIn(0f, 1f) * (if (strong) 1f else .78f)
    val shine = Color.White.copy(alpha = strength)
    val seam = Color(0xFF394961).copy(alpha = .30f * strength)
    return border(if (strong) 1.5.dp else 1.dp, Brush.linearGradient(
        0f to shine, .36f to seam, .67f to shine.copy(alpha = .45f * strength), 1f to seam
    ), shape)
}

// Keep a continuous seam under the highlights, even along very long straight edges.
// Compose the colors before drawing so the whole stroke follows the same inset path.
@Composable
internal fun Modifier.controlSurface(shape: Shape, strong: Boolean = false, lightweight: Boolean = false): Modifier {
    val light = MaterialTheme.colors.isLight
    val brush = remember(light, strong) {
        val base = if (light) Color(0xFF415571) else Color(0xFFC3D5EF)
        val seam = base.copy(alpha = if (strong) .82f else .59f)
        val gleam = Color.White.copy(alpha = .24f).compositeOver(seam)
        Brush.linearGradient(0f to gleam, .34f to seam, .76f to gleam, 1f to seam)
    }
    val rim = Modifier.border(if (strong) 1.5.dp else 1.dp, brush, shape)
    val layers = LocalWallpaperLayers.current
    return if (lightweight || LocalRenderPolicy.current.efficient || layers.liquid == null)
        then(rim).clip(shape)
    else glassMaterial(shape, SurfaceMaterial.LIQUID, 1f, layers, rim)
}

@Composable
internal fun Modifier.glassMaterial(shape: Shape, mode: SurfaceMaterial, opacity: Float, layers: GlassLayers,
                                   liquidOutline: Modifier? = null): Modifier {
    val colors = MaterialTheme.colors
    val surface = colors.surface
    val amount = opacity.coerceIn(0f, 1f)
    val style = LocalStyleSettings.current.visual
    val quality = LocalRenderPolicy.current
    val edge = if (style.artworkPalette) LocalDecorativeAccent.current.copy(alpha = .36f)
        else (if (colors.isLight) Color.White else colors.onSurface).copy(alpha = if (colors.isLight) .56f else .21f)
    val paint = when {
        mode == SurfaceMaterial.SOLID -> Modifier.background(surface.copy(alpha = amount), shape)
        mode == SurfaceMaterial.LIQUID && layers.liquid != null -> Modifier.drawBackdrop(layers.liquid, { shape },
            effects = {
                if (quality.detailed) { sceneBloom(); vibrancy() }
                blur(if (quality.detailed) 10.dp.toPx() else 6.dp.toPx())
                lens(14.dp.toPx(), 18.dp.toPx(), chromaticAberration = quality.detailed && style.dispersion > 0)
            },
            shadow = null, onDrawSurface = {})
        layers.frost != null -> Modifier.drawBackdrop(layers.frost, { shape },
            effects = { padding = 20.dp.toPx(); blur(20.dp.toPx()) }, highlight = null, shadow = null,
            onDrawSurface = {
                if (mode == SurfaceMaterial.FROSTED) drawRect(surface.copy(alpha = .6f * amount))
            })
        mode == SurfaceMaterial.LIQUID -> Modifier
        else -> {
            val tint = if (quality.efficient || !layers.uniformWallpaper || Build.VERSION.SDK_INT < 31) .85f else .6f
            Modifier.background(surface.copy(alpha = tint * amount), shape)
        }
    }
    return when (mode) {
        SurfaceMaterial.LIQUID -> then(paint).then(liquidOutline ?: Modifier.liquidRim(shape, amount = amount))
        SurfaceMaterial.SOLID -> then(paint)
        SurfaceMaterial.FROSTED -> then(paint).border(1.dp, edge, shape)
    }.clip(shape)
}

@Composable
internal fun Modifier.glassCard(home: HomeCard? = null): Modifier {
    val prefs = LocalStyleSettings.current
    val card = prefs.visual.card(home, LocalCornerRadius.current.value.toInt(), (LocalCardOpacity.current * 100).toInt())
    return glassMaterial(RoundedCornerShape(requireNotNull(card.radius).dp), requireNotNull(card.material),
        requireNotNull(card.opacity) / 100f, LocalWallpaperLayers.current)
}

@Composable
internal fun Modifier.rowActions(enabled: Boolean = true, active: Boolean = false, open: () -> Unit, menu: () -> Unit): Modifier {
    val outline = if (active) Modifier.background(LocalDecorativeAccent.current.copy(alpha = .10f),
        RoundedCornerShape(LocalCornerRadius.current)).border(1.dp, LocalDecorativeAccent.current.copy(alpha = .34f),
        RoundedCornerShape(LocalCornerRadius.current)) else Modifier
    return then(outline).combinedClickable(onClick = open,
        onLongClickLabel = androidx.compose.ui.res.stringResource(app.semplice.player.R.string.more),
        onLongClick = if (enabled && LocalStyleSettings.current.longPress) menu else null)
}

@Composable
internal fun PageColumn(secondary: Boolean, modifier: Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    // The wallpaper is recorded by a sibling. Sample it once for the entire
    // page instead of blurring a separate off-screen layer for every row.
    val sheet = if (secondary && LocalGlassEnabled.current) {
        val shape = RoundedCornerShape(LocalCornerRadius.current)
        Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            .glassMaterial(shape, LocalStyleSettings.current.material, LocalCardOpacity.current, LocalWallpaperLayers.current)
    } else Modifier
    androidx.compose.foundation.layout.Column(
        modifier.then(sheet), content = content)
}
