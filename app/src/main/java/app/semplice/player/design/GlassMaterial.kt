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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
import dev.chrisbanes.haze.*

internal data class GlassLayers(val liquid: LayerBackdrop?, val frost: HazeState?,
    val android12Blur: LayerBackdrop? = null, val uniformWallpaper: Boolean = false) {
    val hasFrost get() = frost != null || android12Blur != null
    fun source() = Modifier.then((liquid ?: android12Blur)?.let { Modifier.layerBackdrop(it) } ?: Modifier)
        .then(if (frost != null) Modifier.hazeSource(frost) else Modifier)
}
internal val LocalWallpaperLayers = staticCompositionLocalOf { GlassLayers(null, null) }
internal val LocalPageLayers = staticCompositionLocalOf { GlassLayers(null, null) }
internal val LocalEditTrack = staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable
internal fun rememberGlassLayers(modes: Set<SurfaceMaterial>): GlassLayers {
    val useLiquid = SurfaceMaterial.LIQUID in modes && Build.VERSION.SDK_INT >= 33
    val useFrost = SurfaceMaterial.FROSTED in modes || SurfaceMaterial.LIQUID in modes && !useLiquid
    // Haze invalidates on every source pre-draw on API 31. Use Android's RenderEffect
    // directly on the recorded layer there so an idle player can stop producing frames.
    return GlassLayers(if (useLiquid) rememberLayerBackdrop() else null,
        if (useFrost && Build.VERSION.SDK_INT >= 32) rememberHazeState(true) else null,
        if (useFrost && Build.VERSION.SDK_INT == 31) rememberLayerBackdrop() else null)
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

@Composable
internal fun Modifier.glassMaterial(shape: Shape, mode: SurfaceMaterial, opacity: Float, layers: GlassLayers): Modifier {
    val colors = MaterialTheme.colors
    val surface = colors.surface
    val luminous = if (colors.isLight) .35f else .44f
    val edge = (if (colors.isLight) Color.White else colors.onSurface).copy(alpha = if (colors.isLight) .56f else .21f)
    val amount = opacity.coerceIn(0f, 1f)
    val paint = when {
        mode == SurfaceMaterial.SOLID -> Modifier.background(surface.copy(alpha = amount), shape)
        mode == SurfaceMaterial.LIQUID && layers.liquid != null -> Modifier.drawBackdrop(layers.liquid, { shape },
            effects = { sceneBloom(); vibrancy(); blur(9.dp.toPx()); lens(14.dp.toPx(), 18.dp.toPx()) },
            onDrawSurface = { drawRect(surface.copy(alpha = luminous * amount)) })
        layers.android12Blur != null -> Modifier.drawBackdrop(layers.android12Blur, { shape },
            effects = { padding = 20.dp.toPx(); blur(20.dp.toPx()) }, highlight = null, shadow = null,
            onDrawSurface = { drawRect(surface.copy(alpha = .6f * amount)) })
        layers.frost != null -> Modifier.clip(shape).hazeEffect(layers.frost,
            HazeStyle(backgroundColor = colors.background, tint = HazeTint(surface.copy(alpha = .6f * amount)),
                blurRadius = 20.dp, noiseFactor = .025f, fallbackTint = HazeTint(surface.copy(alpha = .84f * amount))))
        else -> {
            val tint = when {
                !layers.uniformWallpaper || Build.VERSION.SDK_INT < 31 -> .85f
                mode == SurfaceMaterial.LIQUID && Build.VERSION.SDK_INT >= 33 -> luminous
                else -> .6f
            }
            Modifier.background(surface.copy(alpha = tint * amount), shape)
        }
    }
    return then(paint).then(if (mode == SurfaceMaterial.SOLID) Modifier else Modifier.border(1.dp, edge, shape)).clip(shape)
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

internal val LocalPageExpansion = compositionLocalOf<Float?> { null }

@Composable
internal fun PageColumn(secondary: Boolean, modifier: Modifier, route: Any? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val distance = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() }
    var offset by remember(secondary, route) { mutableFloatStateOf(0f) }
    val scroll = remember(distance, secondary, route) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                offset = (offset - available.y).coerceIn(0f, distance)
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    CompositionLocalProvider(LocalPageExpansion provides if (secondary) 1f - offset / distance else null) {
        androidx.compose.foundation.layout.Column(
            modifier.then(if (secondary) Modifier.nestedScroll(scroll) else Modifier), content = content)
    }
}

@Composable
internal fun secondaryRow(): Modifier {
    if (LocalPageExpansion.current == null) return Modifier
    return Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
        .glassMaterial(RoundedCornerShape(LocalCornerRadius.current), LocalStyleSettings.current.material,
            LocalCardOpacity.current, LocalWallpaperLayers.current)
}
