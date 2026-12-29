package app.semplice.player.design

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.foundation.layout.*
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.ContrastMode
import app.semplice.player.data.VisualStyle
import app.semplice.player.data.GlassQuality
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.effects.runtimeShaderEffect

/** Gravity in screen coordinates. In the natural orientation Android's positive Y points upwards. */
internal fun screenDown(x: Float, y: Float, rotation: Int): Offset = when (rotation) {
    Surface.ROTATION_90 -> Offset(y, x)
    Surface.ROTATION_180 -> Offset(x, -y)
    Surface.ROTATION_270 -> Offset(-y, -x)
    else -> Offset(-x, y)
}

@Composable internal fun rememberGlassGravity(active: Boolean): State<Offset> {
    val context = LocalContext.current
    val view = LocalView.current
    val resumed by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val enabled = active && resumed == Lifecycle.State.RESUMED && allowWallpaperMotion()
    val tilt = remember(enabled) { mutableStateOf(Offset.Zero) }
    DisposableEffect(enabled, view) {
        val manager = context.getSystemService(SensorManager::class.java)
        if (!enabled || manager == null) return@DisposableEffect onDispose {}
        val listener = object : SensorEventListener {
            private val matrix = FloatArray(9)
            private var previous = Offset.Zero
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size < 3 || !event.values[0].isFinite() || !event.values[1].isFinite() || !event.values[2].isFinite()) return
                val vector = event.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR
                if (vector) SensorManager.getRotationMatrixFromVector(matrix, event.values)
                val x = if (vector) matrix[6] else event.values[0] / SensorManager.GRAVITY_EARTH
                val y = if (vector) matrix[7] else event.values[1] / SensorManager.GRAVITY_EARTH
                if (!x.isFinite() || !y.isFinite()) return
                val down = screenDown(x.coerceIn(-1f, 1f), y.coerceIn(-1f, 1f), view.display?.rotation ?: 0)
                previous += (down - previous) * if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) .14f else .27f
                if ((previous - tilt.value).getDistanceSquared() > .00016f) tilt.value = previous
            }
        }
        for (type in listOf(Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER)) {
            val sensor = manager.getDefaultSensor(type) ?: continue
            if (manager.registerListener(listener, sensor, 33333)) break
        }
        onDispose { manager.unregisterListener(listener) }
    }
    return tilt
}

// Signed distance to the rim of a capsule. Refract only at the rim, leaving the interior
// and all foreground geometry untouched. Three samples represent RGB wavelengths.
internal const val DISPERSION = """
uniform shader scene;
uniform float2 dimensions;
uniform float2 pull;
uniform float edgeWidth;
uniform float amount;
uniform float inset;
half4 main(float2 coord) {
    float2 h = max(dimensions * 0.5, float2(1.0));
    float2 p = coord - float2(inset) - h;
    float radius = min(h.x,h.y);
    float2 q = p - clamp(p, -h + radius, h - radius);
    float d = length(q);
    float2 normal = q / max(d, 0.01);
    float low = clamp(dot(normal, pull), -1.0, 1.0);
    float widthPx = max(1.0, edgeWidth * (1.0 + 0.82 * low + 0.22 * max(low, 0.0) * max(low, 0.0)));
    float rim = 1.0 - smoothstep(0.0, widthPx, abs(radius - d));
    float2 bend = normal * rim * rim * widthPx * (0.26 + 0.13 * low);
    float2 shift = normal * rim * edgeWidth * amount * (0.43 + 0.19 * low);
    half4 sampleG = scene.eval(coord - bend);
    half3 rgb = half3(scene.eval(coord - bend + shift).r, sampleG.g, scene.eval(coord - bend - shift).b);
    float phase = dot(normal, float2(1.4,1.1)) + low * 1.65;
    float3 hue = 0.5 + 0.5 * cos(float3(phase) + float3(0.0,2.094,4.189));
    float shine = smoothstep(0.70, 1.0, rim) * (0.08 + 0.08 * low);
    rgb += half3(hue * (amount * rim * (0.23 + 0.13 * low)) + float3(shine)) * sampleG.a;
    return half4(clamp(rgb,half3(0.0),half3(sampleG.a)),sampleG.a);
}
"""

internal fun BackdropEffectScope.prismaticRim(pull: Offset, intensity: Float, edgeWidth: Dp = 10.dp) {
    if (intensity <= 0f && pull == Offset.Zero) return
    val width = size.width
    val height = size.height
    val insetPx = padding
    val edge = minOf(edgeWidth.toPx(), height * .21f)
    runtimeShaderEffect("semplice-chromatic-rim", DISPERSION, "scene") {
        setFloatUniform("dimensions", width, height)
        setFloatUniform("inset", insetPx)
        setFloatUniform("pull", pull.x, pull.y)
        setFloatUniform("edgeWidth", edge)
        setFloatUniform("amount", intensity.coerceIn(0f, 1.5f))
    }
}

@Composable internal fun GlassControls(model: MainViewModel, style: VisualStyle) {
    SwitchRow(stringResource(R.string.tab_vibration), null, style.tabHaptics, true, "tab-haptic") { v ->
        model.editVisual { it.copy(tabHaptics = v) }
    }
    Column {
        val t = labels()
        val policy = LocalRenderPolicy.current
        val choices = listOf(t("省电", "Eco"), t("均衡", "Balanced"), t("精细", "High"))
        AppearanceHeading(t("玻璃效果", "Glass quality"))
        BubbleTabs(choices, style.glassQuality.ordinal) { index ->
            model.editVisual { it.withGlassQuality(GlassQuality.entries[index]) }
        }
        val hint = when {
            policy.quality != style.glassQuality -> {
                val actual = choices[policy.quality.ordinal]
                t("受省电模式或系统版本限制，当前使用「$actual」。", "Power saving or this Android version limits rendering to $actual.")
            }
            policy.efficient -> t("保留轮廓和触摸反馈，关闭实时模糊与倾斜感应。",
                "Keep outlines and touch feedback without live blur or tilt sensing.")
            policy.detailed -> t("增强折射、边缘色散和按压高光，耗电可能增加。",
                "Stronger refraction, dispersion and highlights can use more power.")
            else -> t("底栏保留动态折射，常用按钮简化光效。",
                "Live refraction in the dock with simpler lighting on controls.")
        }
        ScriptText(hint, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.body2, color = supportingColor())
        PanelSettings(style) { opacity, frost ->
            model.editVisual { it.copy(panelOpacity = opacity, panelFrost = frost) }
        }
        AppearanceHeading(stringResource(R.string.gravity_glass))
        SwitchRow(stringResource(R.string.tilt_glass), stringResource(R.string.tilt_detail), style.glassGravity,
            !policy.efficient, "tilt_glass") { v -> model.editVisual { it.copy(glassGravity = v) } }
        if (style.glassGravity && !policy.efficient) ValueSlider(stringResource(R.string.gravity_gain),
            style.gravityPower, 0..100, "%", { n -> model.editVisual { it.copy(gravityPower = n) } }, "gravity-gain")
        ValueSlider(stringResource(R.string.glass_dispersion), style.dispersion, 0..100, "%",
            { n -> model.editVisual { it.copy(dispersion = n) } }, "dispersion")
        ValueSlider(stringResource(R.string.glass_rebound), style.rebound, 0..100, "%",
            { n -> model.editVisual { it.copy(rebound = n) } }, "rebound")
        AppearanceHeading(stringResource(R.string.contrast_controls))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ContrastMode.entries.forEach { mode ->
            val label = when (mode) {
                ContrastMode.AUTO -> R.string.contrast_auto
                ContrastMode.BACKED -> R.string.contrast_backed
                ContrastMode.HIGH -> R.string.contrast_high
            }
            ChoicePill(stringResource(label), style.contrastMode == mode, { model.editVisual { it.copy(contrastMode = mode) } })
        } }
        Row(Modifier.fillMaxWidth().controlGroup().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround) {
            listOf(Glyph.Locate to MaterialTheme.colors.onSurface, Glyph.AudioAI to LocalDecorativeAccent.current,
                Glyph.HeartOn to favoriteInk()).forEach { (icon, ink) ->
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    GlyphIcon(icon, tint = controlInk(ink))
                }
            }
        }
    }
}
