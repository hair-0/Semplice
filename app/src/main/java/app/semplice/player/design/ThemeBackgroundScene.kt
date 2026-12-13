package app.semplice.player.design

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import app.semplice.player.data.WallpaperFit
import app.semplice.player.data.softwareBlur
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.AppSettings
import app.semplice.player.data.BackgroundKind
import app.semplice.player.data.gradientKeys
import app.semplice.player.data.ThemeBackground
import app.semplice.player.data.ThemeImages
import app.semplice.player.data.StylePage
import app.semplice.player.data.ThemePack
import app.semplice.player.data.WallpaperImage
import kotlin.math.roundToInt

@Composable
internal fun Wallpaper(store: ThemeImages, prefs: ThemeBackground?, dark: Boolean, modifier: Modifier = Modifier,
    editorPreview: Boolean = false, posterOnly: Boolean = false, prepared: WallpaperImage? = null,
    holdMotion: Boolean = false) {
    val palette = themePalette(dark)
    WallpaperMotionLayer(prefs, editorPreview, posterOnly || holdMotion) { visibility, moving ->
        Box(modifier.then(visibility).background(palette.background)) {
            if (prefs == null) return@Box
            key(prefs.file) {
                val image = prepared ?: if (prefs.asset != null && prefs.visibility > 0)
                    produceState<WallpaperImage?>(null, posterOnly, if (Build.VERSION.SDK_INT < 31) prefs.blur else 0) {
                        value = store.load(prefs, thumbnail = posterOnly)
                    }.value else null
                val wanted = prefs.visibility / 100f
                val guard = wallpaperContrast(palette.background, dark, wanted, posterOnly)
                val contrastMode = LocalStyleSettings.current.visual.contrastMode
                val veilAlpha = when {
                    guard != null -> 1f
                    contrastMode == app.semplice.player.data.ContrastMode.HIGH -> minOf(if (dark) .22f else .36f, wanted)
                    contrastMode == app.semplice.player.data.ContrastMode.BACKED -> minOf(if (dark) .30f else .44f, wanted)
                    prefs.kind != BackgroundKind.IMAGE -> minOf(if (dark) .38f else .51f, wanted)
                    image != null -> readableWallpaperAlpha(requireNotNull(image), palette.background, palette.onBackground, dark, wanted)
                    else -> wanted
                }
                val blur = if (Build.VERSION.SDK_INT >= 31 && prefs.blur > 0) Modifier.blur(prefs.blur.dp) else Modifier
                Box(Modifier.matchParentSize().graphicsLayer {
                    renderEffect = guard
                    alpha = veilAlpha
                    clip = true
                }.then(blur)) {
                    if (prefs.kind == BackgroundKind.GRADIENT) {
                        FlowWallpaper(prefs, moving, Modifier.matchParentSize())
                    } else if (image != null) {
                        val bitmap = image.bitmap
                        if (prefs.fit == WallpaperFit.EXTEND) {
                            // Blurred margins always use the poster, including for video. One decoder.
                            val backdrop by produceState<android.graphics.Bitmap?>(null, bitmap) {
                                value = withContext(Dispatchers.Default) { softwareBlur(bitmap, 40) }
                            }
                            backdrop?.let { Image(it.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                        }
                        Box(Modifier.matchParentSize().graphicsLayer {
                            val place = wallpaperFrame(prefs, bitmap.width, bitmap.height, size.width, size.height)
                            scaleX = place.scaleX
                            scaleY = place.scaleY
                            translationX = place.x
                            translationY = place.y
                        }) {
                            val poster: @Composable () -> Unit = {
                                Image(bitmap.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
                            }
                            when {
                                !moving -> poster()
                                prefs.kind == BackgroundKind.VIDEO -> {
                                    poster()
                                    MovieWallpaper(store.movieFile(prefs), prefs.speed, Modifier.matchParentSize())
                                }
                                prefs.kind == BackgroundKind.ANIMATION -> AnimatedWallpaper(store, prefs, Modifier.matchParentSize(), poster)
                                else -> poster()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Limit an extreme image, not the foreground ink, if the wallpaper would erase text contrast. */
private fun readableWallpaperAlpha(art: WallpaperImage, base: Color, ink: Color, dark: Boolean, wanted: Float): Float {
    val extreme = Color(if (dark) art.lightest else art.darkest)
    fun readable(alpha: Float): Boolean {
        val fill = extreme.copy(alpha = extreme.alpha * alpha).compositeOver(base).luminance()
        val text = ink.luminance()
        return (maxOf(text, fill) + .05f) / (minOf(text, fill) + .05f) >= 4.5f
    }
    if (readable(wanted)) return wanted
    var low = 0f
    var high = wanted
    repeat(8) {
        val mid = (low + high) / 2
        if (readable(mid)) low = mid else high = mid
    }
    return low
}

@Composable
internal fun ThemeBackgroundScene(model: MainViewModel, settings: AppSettings, bottom: Dp) {
    val dark = !MaterialTheme.colors.isLight
    var page by rememberSaveable { mutableStateOf(StylePage.GLOBAL) }
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom + 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.testTag("theme-background-editor")) {
        item { GlobalWallpaperSwitch(model, settings) }
        if (!settings.visual.globalWallpaper) item { PageChoices(page) { page = it } }
        item { WallpaperEditor(model, settings, if (settings.visual.globalWallpaper) StylePage.GLOBAL else page, dark) }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun WallpaperEditor(model: MainViewModel, settings: AppSettings, page: StylePage, dark: Boolean) {
    var pack by rememberSaveable { mutableStateOf(if (dark) ThemePack.DARK else ThemePack.LIGHT) }
    var pickingPage by rememberSaveable { mutableStateOf(StylePage.GLOBAL) }
    var picking by rememberSaveable { mutableStateOf<ThemePack?>(null) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = picking
        picking = null
        if (uri != null && target != null) model.replaceWallpaper(target, uri, pickingPage)
    }
    fun pick(type: String) {
        picking = pack
        pickingPage = page
        runCatching { choose.launch(arrayOf(type)) }
            .onFailure { picking = null; model.showMessage(R.string.files_unavailable) }
    }
    val saved = settings.background(pack, page)
    val inherited = page != StylePage.GLOBAL && "$page/$pack" !in settings.visual.wallpapers
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var framing by remember(saved, page, pack) { mutableStateOf(saved) }
    fun persist(frame: ThemeBackground) {
        framing = frame
        val target = pack
        scope.launch { context.sempliceGraph.settings.tuneBackground(target, frame.file, page = page, framing = frame) }
    }
    var visibility by remember(saved) { mutableFloatStateOf((saved?.visibility ?: 45).toFloat()) }
    var surface by remember(saved) { mutableFloatStateOf((saved?.surfaceOpacity ?: 80).toFloat()) }
    var blur by remember(saved) { mutableFloatStateOf((saved?.blur ?: 12).toFloat()) }
    var showGradients by remember(page, pack, saved?.kind) { mutableStateOf(saved?.kind == BackgroundKind.GRADIENT) }
    val palette = themePalette(pack == ThemePack.DARK)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePack.entries.forEach { value ->
                ChoicePill(stringResource(value.label), pack == value, { pack = value },
                    Modifier.testTag("background-pack-" + value.name))
            }
        }
        if (inherited) Text(stringResource(R.string.use_global), color = supportingColor(), style = MaterialTheme.typography.body2)
        val current = framing
        val manual = !inherited && current != null && current.kind != BackgroundKind.GRADIENT && current.fit == WallpaperFit.CUSTOM
        var viewport by remember { mutableStateOf(IntSize.Zero) }
        val original by produceState<WallpaperImage?>(null, saved?.file, manual) {
            value = if (manual && saved != null) model.themeImages.load(saved) else null
        }
        val transform = rememberTransformableState { center, zoom, pan, _ ->
            val frame = framing
            val image = original?.bitmap
            if (frame != null && image != null) {
                framing = adjustFrame(frame, zoom, pan.x, pan.y, image.width, image.height,
                    viewport.width, viewport.height, center.x, center.y)
            }
        }
        var started by remember(page, pack, saved) { mutableStateOf(false) }
        LaunchedEffect(transform.isTransformInProgress, manual) {
            if (manual && transform.isTransformInProgress) started = true
            else if (manual && started) { started = false; framing?.let { persist(it) } }
        }
        val config = LocalConfiguration.current
        val previewSize = if (current != null && current.kind != BackgroundKind.GRADIENT)
            Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally).heightIn(max = if (manual) 350.dp else 215.dp)
                .aspectRatio(config.screenWidthDp.toFloat() / config.screenHeightDp.coerceAtLeast(1), matchHeightConstraintsFirst = true)
            else Modifier.fillMaxWidth().height(180.dp)
        Box(previewSize.clip(RoundedCornerShape(14.dp)).onSizeChanged { viewport = it }
            .then(if (manual) Modifier.ownZoomGestures().transformable(transform) else Modifier)) {
            val preview = current?.copy(visibility = visibility.roundToInt(),
                blur = if (Build.VERSION.SDK_INT >= 31) blur.roundToInt() else current.blur)
            Wallpaper(model.themeImages, preview, pack == ThemePack.DARK, Modifier.matchParentSize(), editorPreview = true)
            if (!manual && current?.kind == BackgroundKind.GRADIENT) Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.wallpaper_preview), color = palette.onBackground, style = MaterialTheme.typography.h6)
                Text(stringResource(R.string.local_library), modifier = Modifier.padding(top = 18.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(palette.surface.copy(alpha = if (saved == null) 1f else surface / 100f))
                    .padding(horizontal = 16.dp, vertical = 12.dp), color = palette.onSurface)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PillAction({ pick("image/*") }, Modifier.testTag("wallpaper-choose")) {
                Text(stringResource(R.string.motion_images))
            }
            PillAction({ pick("video/mp4") }, Modifier.testTag("wallpaper-choose-video")) {
                Text(stringResource(R.string.motion_video))
            }
            PillAction({ showGradients = !showGradients }, Modifier.testTag("wallpaper-gradient")) {
                Text(stringResource(R.string.motion_gradient))
                GlyphIcon(if (showGradients) Glyph.Up else Glyph.Down, size = 16.dp)
            }
        }
        if (showGradients) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val labels = listOf(R.string.motion_ocean, R.string.motion_dusk, R.string.motion_meadow, R.string.motion_orchid)
            gradientKeys.forEachIndexed { index, key ->
                TextButton({ model.gradientWallpaper(pack, page, key) }, Modifier.testTag("wallpaper-" + key)) {
                    Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(Brush.linearGradient(flowColors(key))))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(labels[index]))
                    if (!inherited && saved?.file == key) GlyphIcon(Glyph.Check, size = 16.dp)
                }
            }
        }
        Text(stringResource(R.string.motion_hint), style = MaterialTheme.typography.caption, color = supportingColor())
        if (saved != null && !inherited) {
            if (saved.kind != BackgroundKind.GRADIENT && current != null) {
                SelectionFold(stringResource(R.string.epsilon_frame), WallpaperFit.entries, current.fit,
                    { stringResource(it.label) }) { selected -> persist(current.copy(fit = selected)) }
                if (manual) {
                    Text(stringResource(R.string.epsilon_drag), style = MaterialTheme.typography.caption)
                    ValueSlider(stringResource(R.string.epsilon_zoom), current.zoom, 100..400, "%",
                        { amount -> persist(current.copy(zoom = amount)) }, "wallpaper-zoom")
                    TextButton({ persist(current.copy(focusX = 5_000, focusY = 5_000, zoom = 100)) }) {
                        Text(stringResource(R.string.epsilon_center))
                    }
                }
            }
            if (saved.kind != BackgroundKind.IMAGE) {
                ValueSlider(stringResource(R.string.motion_speed), saved.speed, 50..200, "%", { value ->
                    model.tuneWallpaper(pack, saved.file, page = page, speed = value)
                }, "wallpaper-speed")
            }
            WallpaperSlider(R.string.wallpaper_blur, "wallpaper-blur", blur, 60, false, { blur = it }) {
                model.tuneWallpaper(pack, saved.file, page = page, blur = blur.roundToInt())
            }
            WallpaperSlider(R.string.wallpaper_visibility, "wallpaper-visibility", visibility, 100, true, { visibility = it }) {
                model.tuneWallpaper(pack, saved.file, page = page, visibility = visibility.roundToInt())
            }
            WallpaperSlider(R.string.wallpaper_surface, "wallpaper-opacity", surface, 100, true, { surface = it }) {
                model.tuneWallpaper(pack, saved.file, page = page, opacity = surface.roundToInt())
            }
            Text(stringResource(R.string.wallpaper_contrast), style = MaterialTheme.typography.caption, color = supportingColor())
            TextButton(onClick = { model.removeWallpaper(pack, page) }, modifier = Modifier.testTag("wallpaper-remove")) {
                Text(stringResource(if (page == StylePage.GLOBAL) R.string.remove else R.string.use_global))
            }
        }
    }
}

@Composable
private fun WallpaperSlider(label: Int, tag: String, value: Float, max: Int, percent: Boolean,
    change: (Float) -> Unit, commit: () -> Unit) {
    val text = stringResource(label)
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text)
            Text(value.roundToInt().toString() + if (percent) "%" else "")
        }
        Slider(value, change, Modifier.testTag(tag).semantics { contentDescription = text },
            valueRange = 0f..max.toFloat(), onValueChangeFinished = commit,
            colors = SliderDefaults.colors(thumbColor = LocalDecorativeAccent.current, activeTrackColor = LocalDecorativeAccent.current))
    }
}

@Composable internal fun GlobalWallpaperSwitch(model: MainViewModel, settings: AppSettings) {
    SwitchRow(stringResource(R.string.epsilon_unified), stringResource(R.string.epsilon_unified_hint),
        settings.visual.globalWallpaper, true, "wallpaper-unified") { unified ->
        model.editVisual { it.copy(globalWallpaper = unified) }
    }
}

private val WallpaperFit.label get() = when (this) {
    WallpaperFit.CROP -> R.string.epsilon_crop
    WallpaperFit.FIT -> R.string.epsilon_fit
    WallpaperFit.EXTEND -> R.string.epsilon_extend
    WallpaperFit.STRETCH -> R.string.epsilon_stretch
    WallpaperFit.CUSTOM -> R.string.epsilon_custom
}

internal data class WallpaperFrame(val scaleX: Float, val scaleY: Float, val x: Float, val y: Float)

// The same transform applies to the frame poster, animated drawable and TextureView.
// Focus is expressed as the fraction of cropped pixels to the left and above the frame.
internal fun wallpaperFrame(prefs: ThemeBackground, sourceW: Int, sourceH: Int, w: Float, h: Float): WallpaperFrame {
    if (prefs.fit == WallpaperFit.STRETCH || w <= 0f || h <= 0f || sourceW <= 0 || sourceH <= 0)
        return WallpaperFrame(1f, 1f, 0f, 0f)
    val fit = prefs.fit == WallpaperFit.FIT || prefs.fit == WallpaperFit.EXTEND
    val manual = prefs.fit == WallpaperFit.CUSTOM
    val scale = if (fit) minOf(w / sourceW, h / sourceH) else
        maxOf(w / sourceW, h / sourceH) * (if (manual) prefs.zoom / 100f else 1f)
    val sx = sourceW * scale / w
    val sy = sourceH * scale / h
    return WallpaperFrame(sx, sy,
        if (manual) (w * sx - w) * (.5f - prefs.focusX / 10_000f) else 0f,
        if (manual) (h * sy - h) * (.5f - prefs.focusY / 10_000f) else 0f)
}

internal fun adjustFrame(prefs: ThemeBackground, zoom: Float, dx: Float, dy: Float, sourceW: Int, sourceH: Int,
    w: Int, h: Int, pivotX: Float = w / 2f, pivotY: Float = h / 2f): ThemeBackground {
    if (!zoom.isFinite() || zoom <= 0f || !dx.isFinite() || !dy.isFinite() || w <= 0 || h <= 0 || sourceW <= 0 || sourceH <= 0) return prefs
    val scaled = prefs.copy(zoom = (prefs.zoom * zoom).roundToInt().coerceIn(100, 400))
    val before = wallpaperFrame(prefs, sourceW, sourceH, w.toFloat(), h.toFloat())
    val after = wallpaperFrame(scaled, sourceW, sourceH, w.toFloat(), h.toFloat())
    fun adjust(size: Int, scale: Float, current: Float, pan: Float, pivot: Float): Int {
        val overflow = size * (scale - 1f)
        if (overflow < 1f) return 5_000
        // Keep the same point of the image under the fingers, even at the zoom limits.
        val ratio = scaled.zoom.toFloat() / prefs.zoom
        val anchor = if (pivot.isFinite()) pivot - size / 2f else 0f
        val translation = current * ratio + pan + anchor * (1f - ratio)
        return ((.5f - translation / overflow) * 10_000f)
            .roundToInt().coerceIn(0, 10_000)
    }
    return scaled.copy(focusX = adjust(w, after.scaleX, before.x, dx, pivotX),
        focusY = adjust(h, after.scaleY, before.y, dy, pivotY))
}
