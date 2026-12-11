package app.semplice.player.design

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.library.CoverCache
import app.semplice.player.library.Track
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOf

@Composable
internal fun TopLine(
    title: String,
    onBack: (() -> Unit)? = null,
    branded: Boolean = false,
    wordmark: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val expansion = LocalPageExpansion.current
    if (onBack != null && expansion != null) {
        val shape = RoundedCornerShape(26.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .glassMaterial(shape, LocalStyleSettings.current.material, .85f, LocalWallpaperLayers.current)
            .heightIn(min = 48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphButton(Glyph.Back, stringResource(R.string.back), onBack)
            Box(Modifier.weight(1f)) {
                if (expansion < .45f) Text(title, style = MaterialTheme.typography.subtitle1,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            actions()
        }
        if (expansion >= .45f) Text(title, Modifier.padding(start = 20.dp, top = 8.dp * expansion, bottom = 8.dp * expansion),
            style = MaterialTheme.typography.h5, maxLines = 2, overflow = TextOverflow.Ellipsis)
        return
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            onBack != null -> GlyphButton(Glyph.Back, stringResource(R.string.back), onBack)
            branded -> Image(
                painterResource(R.drawable.aria_mark), null, Modifier.padding(start = 12.dp, end = 8.dp).size(28.dp),
                colorFilter = ColorFilter.tint(MaterialTheme.colors.primary),
            )
        }
        Text(
            title, Modifier.weight(1f).padding(start = if (onBack != null) 2.dp else 8.dp, end = 4.dp),
            style = if (wordmark) MaterialTheme.typography.h5.copy(
                fontFamily = androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(R.font.dancing_script)),
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            else MaterialTheme.typography.h6, color = MaterialTheme.colors.onBackground,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

@Composable
internal fun BackOnly(back: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp)) {
        GlyphButton(Glyph.Back, stringResource(R.string.back), back)
    }
}

@Composable
internal fun SectionTitle(eyebrow: String, main: String, detail: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
        Text(eyebrow, style = MaterialTheme.typography.overline, color = MaterialTheme.colors.primary)
        Spacer(Modifier.height(4.dp))
        Text(main, style = MaterialTheme.typography.h4, color = MaterialTheme.colors.onBackground)
        if (detail != null) {
            Spacer(Modifier.height(6.dp))
            Text(detail, style = MaterialTheme.typography.body2, color = supportingColor())
        }
    }
}

@Composable
internal fun supportingColor() = MaterialTheme.colors.onSurface.copy(alpha = .72f)

@Composable
internal fun EmptyScene(glyph: Glyph, title: String, detail: String? = null, action: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(20.dp)).background(LocalDecorativeAccent.current.copy(alpha = .1f)),
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(glyph, tint = MaterialTheme.colors.primary, size = 26.dp) }
        Text(title, style = MaterialTheme.typography.subtitle1, textAlign = TextAlign.Center)
        if (detail != null) Text(detail, style = MaterialTheme.typography.body2, color = supportingColor(), textAlign = TextAlign.Center)
        action()
    }
}

@Composable
internal fun artworkShape(): androidx.compose.ui.graphics.Shape {
    val style = LocalStyleSettings.current.visual
    return if (style.roundCover) androidx.compose.foundation.shape.CircleShape
        else RoundedCornerShape(style.coverRadius.coerceIn(0, 40).dp)
}

@Composable
internal fun CoverImage(bitmap: Bitmap?, modifier: Modifier, fallbackInk: Color? = null) {
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background((fallbackInk ?: MaterialTheme.colors.onSurface).copy(alpha = .09f)), contentAlignment = Alignment.Center) {
            if (fallbackInk != null) androidx.compose.material.Icon(painterResource(R.drawable.aria_mark), null,
                Modifier.fillMaxSize(.5f), tint = fallbackInk)
            else GlyphIcon(Glyph.Music, size = 20.dp, tint = supportingColor())
        }
    }
}

@Composable
internal fun Artwork(track: Track?, cache: CoverCache, size: Dp, modifier: Modifier = Modifier,
    coverId: String? = track?.id) {
    key(coverId, track?.id) {
        val revision by remember(cache, coverId) { coverId?.let(cache::revision) ?: flowOf(0L) }
            .collectAsStateWithLifecycle(0L)
        val trackRevision by remember(cache, track?.id) { track?.id?.let(cache::revision) ?: flowOf(0L) }
            .collectAsStateWithLifecycle(0L)
        val image by produceState<Bitmap?>(null, track, revision, trackRevision) {
            value = coverId?.takeIf { it != track?.id }?.let { cache.loadOverride(it, 128) }
                ?: track?.let { cache.load(it, 128) }
        }
        val style = LocalStyleSettings.current.visual
        val listShape = if (style.roundCover) androidx.compose.foundation.shape.CircleShape
            else RoundedCornerShape((style.coverRadius * .4f).dp)
        CoverImage(image, modifier.size(size).clip(listShape))
    }
}

@Composable
internal fun InputDialog(
    title: String,
    label: String,
    submitLabel: String,
    initial: String = "",
    maxLength: Int = 80,
    onClose: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf(initial) }
    GlassAlert(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { OutlinedTextField(
            value = input, onValueChange = { input = it.take(maxLength) }, label = { Text(label) },
            modifier = Modifier.fillMaxWidth(), singleLine = true, visualTransformation = scriptInput()
        ) },
        confirmButton = { PillAction(enabled = input.isNotBlank(), onClick = { onSubmit(input.trim()) }) { Text(submitLabel) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun ConfirmDialog(title: String, body: String, onClose: () -> Unit, confirm: () -> Unit,
    @androidx.annotation.StringRes confirmLabel: Int = R.string.remove) {
    GlassAlert(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = confirm) { Text(stringResource(confirmLabel)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
