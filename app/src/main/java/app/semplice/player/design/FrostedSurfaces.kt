package app.semplice.player.design

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.AlertDialog
import androidx.compose.material.DropdownMenu
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import java.util.function.Consumer

@Composable
internal fun frostedSurface(windowBlur: Boolean = false): Color {
    val base = MaterialTheme.colors.surface
    if (!LocalGlassEnabled.current) return base
    return base.copy(alpha = if (windowBlur) .78f else .93f)
}

@Composable
internal fun GlassAlert(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties()) {
    val blur = isGlassBlurAvailable()
    val corners = LocalCornerRadius.current
    AlertDialog(onDismissRequest, confirmButton = {
        ApplyWindowFrost(blur)
        confirmButton()
    }, modifier = modifier.imePadding(), dismissButton = dismissButton, title = title, text = text,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(corners),
        backgroundColor = frostedSurface(blur), contentColor = MaterialTheme.colors.onSurface,
        properties = properties)
}

@Composable
internal fun GlassMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit) {
    if (!expanded) return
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
    Popup(anchor, onDismissRequest, properties = PopupProperties(focusable = true)) {
        val maxHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp - 64.dp).coerceAtLeast(72.dp)
        Column(modifier.widthIn(min = 176.dp, max = 300.dp).heightIn(max = maxHeight)
            .shadow(9.dp, shape).glassMaterial(shape, LocalStyleSettings.current.material, 1f, LocalPageLayers.current)
            .verticalScroll(rememberScrollState()).padding(vertical = 6.dp), content = content)
    }
}

@Composable
internal fun isGlassBlurAvailable(): Boolean {
    val manager = LocalContext.current.getSystemService(WindowManager::class.java) ?: return false
    val use = LocalGlassEnabled.current && Build.VERSION.SDK_INT >= 31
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
    manager.addCrossWindowBlurEnabledListener(callback)
    return { manager.removeCrossWindowBlurEnabledListener(callback) }
}

@Composable
internal fun ApplyWindowFrost(enabled: Boolean, corner: Dp = LocalCornerRadius.current) {
    val view = LocalView.current
    val density = LocalDensity.current
    val window = generateSequence(view) { it.parent as? View }.firstNotNullOfOrNull {
        (it as? DialogWindowProvider)?.window
    }
    val blurRadius = with(density) { 24.dp.roundToPx() }
    val curve = with(density) { corner.toPx() }
    DisposableEffect(window, enabled, blurRadius, curve) {
        if (enabled && window != null && Build.VERSION.SDK_INT >= 31) {
            val original = window.decorView.background
            window.setBackgroundDrawable(GradientDrawable().apply {
                setColor(android.graphics.Color.TRANSPARENT)
                cornerRadius = curve
            })
            window.setBackgroundBlurRadius(blurRadius)
            onDispose {
                window.setBackgroundBlurRadius(0)
                window.setBackgroundDrawable(original)
            }
        } else onDispose {}
    }
}
