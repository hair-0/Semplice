package app.semplice.player.design

import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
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
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(LocalCornerRadius.current)
    MaterialTheme(colors = MaterialTheme.colors.copy(surface = frostedSurface()),
        shapes = MaterialTheme.shapes.copy(medium = shape)) {
        DropdownMenu(expanded, onDismissRequest, modifier, content = content)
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
