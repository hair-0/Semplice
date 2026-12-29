package app.semplice.player.design

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.material.LocalContentColor
import androidx.compose.material.MaterialTheme
import androidx.compose.material.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import app.semplice.player.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import java.util.function.Consumer
import app.semplice.player.data.BackgroundKind
import app.semplice.player.data.ContrastMode
import app.semplice.player.data.SurfaceMaterial
import app.semplice.player.data.ThemePack
import app.semplice.player.data.VisualStyle
import kotlin.math.roundToInt

@Composable
internal fun frostedSurface(): Color {
    val base = MaterialTheme.colors.surface
    if (!LocalGlassEnabled.current) return base
    if (LocalStyleSettings.current.material == SurfaceMaterial.LIQUID) return base
    return base.copy(alpha = .94f)
}

// A dialog owns a separate window. Recreate only the clean wallpaper under its
// transparent controls. An Activity Backdrop cannot cross windows, and some
// devices report blur support while leaving every letter underneath readable.
private val detachedLayers = GlassLayers(null, null)

@Composable
private fun Modifier.panelWallpaper(): Modifier {
    val colors = MaterialTheme.colors
    val pack = if (colors.isLight) ThemePack.LIGHT else ThemePack.DARK
    val wallpaper = LocalStyleSettings.current.background(pack, LocalStylePage.current)
    if (wallpaper?.kind != BackgroundKind.GRADIENT || wallpaper.visibility == 0) {
        // A custom photo or movie stays in the original window. Do not start a
        // second decoder, or expose part of that photo behind a permission prompt.
        return background(colors.background)
    }
    val amount = minOf(wallpaper.visibility / 100f, if (colors.isLight) .46f else .32f)
    val gradient = remember(wallpaper.file) {
        val palette = flowColors(wallpaper.file)
        Brush.verticalGradient(listOf(palette[1], palette[0], palette[2]))
    }
    return background(colors.background).background(gradient, alpha = amount)
}

// Menus use blur-behind (the entire display), sheets use window background blur.
// Both APIs take physical pixels. Keep the menu much lighter than the sheet.
internal data class PanelTreatment(val opacity: Int, val radiusPx: Int) {
    // A window can reject blur even after WindowManager advertised support.
    // Start with the same safe background until the call has succeeded.
    fun effectiveOpacity(active: Boolean) = if (active && radiusPx > 0) opacity else maxOf(opacity, 96)
}

internal fun panelTreatment(style: VisualStyle, material: SurfaceMaterial, blurAvailable: Boolean,
                            menu: Boolean = false): PanelTreatment {
    if (material == SurfaceMaterial.SOLID || style.contrastMode == ContrastMode.HIGH)
        return PanelTreatment(100, 0)
    val opacity = style.panelOpacity.coerceIn(if (style.contrastMode == ContrastMode.BACKED) 92 else 50, 100)
    val strength = style.panelFrost.coerceIn(0, 100)
    val radius = if (blurAvailable && strength > 0 && opacity < 100)
        ((if (menu) 32f else 120f) * strength / 100f).roundToInt().coerceAtLeast(1) else 0
    return PanelTreatment(opacity, radius)
}

@Composable
private fun floatingPanel(menu: Boolean): PanelTreatment {
    val settings = LocalStyleSettings.current
    return panelTreatment(settings.visual, settings.material, isGlassBlurAvailable(includeLiquid = true), menu)
}

@Composable
internal fun WindowPanel(blur: Boolean, shape: RoundedCornerShape, modifier: Modifier, floating: PanelTreatment? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colors
    val glass = LocalGlassEnabled.current
    val surface = colors.surface.copy(alpha = (floating?.effectiveOpacity(blur) ?: 100) / 100f)
    val edge = if (colors.isLight) Color.White.copy(alpha = .78f) else Color.White.copy(alpha = .28f)
    val tint = LocalDecorativeAccent.current
    val liquid = LocalStyleSettings.current.material == SurfaceMaterial.LIQUID
    // Menus may sample the window behind them. Keep confirmation panels isolated.
    val material = if (!glass) Modifier.background(colors.surface) else if (liquid && floating != null) {
        Modifier.background(surface)
            .background(Brush.linearGradient(listOf(Color.White.copy(alpha = .14f),
                tint.copy(alpha = .08f), Color.White.copy(alpha = .03f))))
            .liquidRim(shape)
    } else if (liquid) Modifier.panelWallpaper().liquidRim(shape) else Modifier
        .background(surface)
        .background(Brush.linearGradient(listOf(Color.White.copy(alpha = .06f), Color.Transparent, tint.copy(alpha = .055f))))
        .border(1.dp, Brush.linearGradient(listOf(edge, edge.copy(alpha = .10f),
            edge.copy(alpha = .09f), edge)), shape)
    CompositionLocalProvider(LocalPageLayers provides detachedLayers, LocalWallpaperLayers provides detachedLayers,
        LocalPlayerPhotoHalo provides false, LocalContentColor provides colors.onSurface) {
        Column(modifier.clip(shape).then(material), content = content)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GlassAlert(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties()) {
    val corners = LocalCornerRadius.current.coerceIn(12.dp, 34.dp)
    // Measure the host, since a wrap-content window may shrink with its own limits.
    val screenHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    Dialog(onDismissRequest, properties = properties) {
        DialogDensity {
        val compact = screenHeight < 420.dp || WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val margin = if (compact) 8.dp else 16.dp
        WindowPanel(false, RoundedCornerShape(corners), modifier.imePadding().widthIn(max = 540.dp)
            .fillMaxWidth().heightIn(max = screenHeight * .92f)) {
            if (title != null) {
                Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = margin, bottom = margin / 2)
                    .heightIn(max = if (compact) 40.dp else screenHeight * .18f).verticalScroll(rememberScrollState())) {
                    ProvideTextStyle(MaterialTheme.typography.h6, title)
                }
            }
            if (text != null) {
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false)
                    .padding(horizontal = 20.dp).padding(top = if (title == null) margin else 4.dp)) {
                    // Nested lists, reorder controls and scrollable editors need a finite
                    // height. The outer scroll absorbs overflow when the IME appears.
                    val bodyLimit = maxOf(maxHeight, 560.dp)
                    Box(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .heightIn(max = bodyLimit)) {
                        ProvideTextStyle(MaterialTheme.typography.body1, text)
                    }
                }
            }
            val controls = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = margin / 2)
            val spacing = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)
            FlowRow(controls, horizontalArrangement = spacing, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                dismissButton?.invoke()
                confirmButton()
            }
        }
        }
    }
}

@Composable
internal fun GlassMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit) {
    if (!expanded) return
    val sourceRoot = LocalView.current.rootView
    val treatment = floatingPanel(menu = true)
    val margin = with(LocalDensity.current) { 8.dp.roundToPx() }
    val anchor = remember(margin) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                popupContentSize: IntSize): IntOffset {
                val x = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.right - popupContentSize.width else anchorBounds.left
                val below = anchorBounds.bottom + margin
                val y = if (below + popupContentSize.height <= windowSize.height - margin) below
                    else anchorBounds.top - margin - popupContentSize.height
                return IntOffset(x.coerceIn(margin, maxOf(margin, windowSize.width - popupContentSize.width - margin)),
                    y.coerceIn(margin, maxOf(margin, windowSize.height - popupContentSize.height - margin)))
            }
        }
    }
    val shape = RoundedCornerShape(LocalCornerRadius.current.coerceIn(8.dp, 32.dp))
    val maxHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() - 64.dp }.coerceAtLeast(72.dp)
    Popup(anchor, onDismissRequest, properties = PopupProperties(focusable = true)) {
        val blurred = popupBlur(sourceRoot, treatment.radiusPx)
        WindowPanel(blurred, shape, modifier.widthIn(min = 176.dp, max = 300.dp).heightIn(max = maxHeight)
            .shadow(9.dp, shape), floating = treatment) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 6.dp), content = content)
        }
    }
}

@Composable
private fun popupBlur(sourceRoot: View, radius: Int): Boolean {
    val root = LocalView.current.rootView
    val manager = LocalContext.current.getSystemService(WindowManager::class.java)
    var active by remember(root, sourceRoot, manager, radius) { mutableStateOf(false) }
    DisposableEffect(root, sourceRoot, manager, radius) {
        val params = root.layoutParams as? WindowManager.LayoutParams
        if (radius > 0 && Build.VERSION.SDK_INT >= 31 && manager != null && params != null &&
            sourceRoot !== root && root.isAttachedToWindow) {
            val flag = WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            val previous = params.flags and flag
            val original = params.blurBehindRadius
            active = runCatching {
                params.flags = params.flags or flag
                params.blurBehindRadius = radius
                manager.updateViewLayout(root, params)
            }.isSuccess
            onDispose {
                runCatching {
                    params.flags = (params.flags and flag.inv()) or previous
                    params.blurBehindRadius = original
                    if (root.isAttachedToWindow) manager.updateViewLayout(root, params)
                }
            }
        } else onDispose {}
    }
    return active
}

@Composable
internal fun isGlassBlurAvailable(includeLiquid: Boolean = false): Boolean {
    val manager = LocalContext.current.getSystemService(WindowManager::class.java) ?: return false
    val use = LocalGlassEnabled.current && !LocalRenderPolicy.current.efficient && Build.VERSION.SDK_INT >= 31 &&
        (includeLiquid || LocalStyleSettings.current.material == SurfaceMaterial.FROSTED)
    var supported by remember(manager, use) { mutableStateOf(false) }
    DisposableEffect(use, manager) {
        if (Build.VERSION.SDK_INT >= 31 && use) {
            val subscription = subscribeBlur(manager) { supported = it }
            onDispose { subscription() }
        } else onDispose {}
    }
    return use && supported
}

@RequiresApi(31)
private fun subscribeBlur(manager: WindowManager, listener: (Boolean) -> Unit): () -> Unit {
    val callback = Consumer<Boolean> { listener(it) }
    if (runCatching { manager.addCrossWindowBlurEnabledListener(callback) }.isFailure) return {}
    return { runCatching { manager.removeCrossWindowBlurEnabledListener(callback) } }
}

@Composable
internal fun ApplyWindowFrost(enabled: Boolean, corner: Dp = LocalCornerRadius.current) {
    val radius = if (enabled) with(LocalDensity.current) { 24.dp.roundToPx() } else 0
    windowFrostApplied(radius, corner)
}

@Composable
private fun windowFrostApplied(blurRadius: Int, corner: Dp): Boolean {
    val view = LocalView.current
    val density = LocalDensity.current
    val window = generateSequence(view) { it.parent as? View }.firstNotNullOfOrNull {
        (it as? DialogWindowProvider)?.window
    }
    val curve = with(density) { corner.toPx() }
    var active by remember(window, blurRadius, curve) { mutableStateOf(false) }
    DisposableEffect(window, blurRadius, curve) {
        if (blurRadius > 0 && window != null && Build.VERSION.SDK_INT >= 31) {
            val original = window.decorView.background
            active = runCatching {
                window.setBackgroundDrawable(GradientDrawable().apply {
                    setColor(android.graphics.Color.TRANSPARENT)
                    cornerRadius = curve
                })
                window.setBackgroundBlurRadius(blurRadius)
            }.isSuccess
            onDispose {
                runCatching { window.setBackgroundBlurRadius(0) }
                runCatching { window.setBackgroundDrawable(original) }
            }
        } else onDispose {}
    }
    return active
}

/**
 * Lists and editors own their scrolling. Keep the heading and actions outside
 * the bounded body so neither gets trapped behind a long list or the IME.
 */
@Composable
internal fun DetailPanel(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val treatment = floatingPanel(menu = false)
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val corners = LocalCornerRadius.current.coerceIn(12.dp, 34.dp)
    // A wrap-content dialog's own bounds depend on its contents. Use the host height to
    // avoid a height feedback loop when the list or keyboard changes.
    val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogDensity {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            DisposableEffect(window) {
                val gravity = window?.attributes?.gravity
                val dim = window?.attributes?.dimAmount
                window?.setDimAmount(.13f)
                window?.setGravity(android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL)
                onDispose {
                    if (gravity != null) window.setGravity(gravity)
                    if (dim != null) window.setDimAmount(dim)
                }
            }
            val blur = windowFrostApplied(treatment.radiusPx, corners)
            val compact = height < 460.dp || WindowInsets.ime.getBottom(LocalDensity.current) > 0
            val shape = RoundedCornerShape(topStart = corners, topEnd = corners)
            val size = if (expanded || compact) Modifier.height(height)
                else Modifier.heightIn(max = height * .84f)
            WindowPanel(blur, shape, modifier.widthIn(max = 640.dp).fillMaxWidth().imePadding().then(size), floating = treatment) {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 4.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    GlyphButton(Glyph.Back, stringResource(R.string.back), onDismiss)
                    ScriptText(title, Modifier.weight(1f).padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.h6, fontWeight = FontWeight.SemiBold,
                        maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
                    if (!compact) GlyphButton(if (expanded) Glyph.Down else Glyph.Up,
                        stringResource(if (expanded) R.string.panel_collapse else R.string.panel_expand),
                        { expanded = !expanded })
                }
                PageHairline()
                ProvideTextStyle(MaterialTheme.typography.body1) {
                    Column(Modifier.fillMaxWidth().weight(1f, fill = expanded || compact)
                        .padding(horizontal = 16.dp, vertical = 6.dp), content = content)
                }
                if (footer != null) {
                    androidx.compose.material.Divider(color = MaterialTheme.colors.onSurface.copy(.12f))
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (compact) 4.dp else 10.dp),
                        contentAlignment = androidx.compose.ui.Alignment.CenterEnd) { footer() }
                }
            }
        }
    }
}
