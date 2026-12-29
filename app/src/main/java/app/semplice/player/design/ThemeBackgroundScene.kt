package app.semplice.player.design

import android.os.Build
import androidx.compose.foundation.Image
import app.semplice.player.data.WallpaperFit
import app.semplice.player.data.softwareBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.AppSettings
import app.semplice.player.data.BackgroundKind
import app.semplice.player.data.ThemeBackground
import app.semplice.player.data.ThemeImages
import app.semplice.player.data.WallpaperImage
import kotlin.math.roundToInt

@Composable
internal fun Wallpaper(store: ThemeImages, prefs: ThemeBackground?, dark: Boolean, modifier: Modifier = Modifier,
    editorPreview: Boolean = false, posterOnly: Boolean = false, prepared: WallpaperImage? = null,
    holdMotion: Boolean = false, thumbnail: Boolean = posterOnly) {
    val draftId = LocalDraftId.current
    val palette = themePalette(dark)
    WallpaperMotionLayer(prefs, editorPreview, posterOnly || holdMotion) { visibility, moving ->
        Box(modifier.then(visibility).background(palette.background)) {
            if (prefs == null) return@Box
            key(prefs.file) {
                val image = prepared ?: if (prefs.asset != null && prefs.visibility > 0)
                    produceState<WallpaperImage?>(null, draftId, thumbnail, if (Build.VERSION.SDK_INT < 31) prefs.blur else 0) {
                        value = store.load(prefs, thumbnail = thumbnail, draftId = draftId)
                    }.value else null
                val wanted = prefs.visibility / 100f
                val guard = if (prefs.kind == BackgroundKind.IMAGE) null else
                    wallpaperContrast(palette.background, dark, wanted, thumbnail && !editorPreview)
                val contrastMode = LocalStyleSettings.current.visual.contrastMode
                val veilAlpha = when {
                    prefs.kind == BackgroundKind.IMAGE -> wanted
                    guard != null -> 1f
                    contrastMode == app.semplice.player.data.ContrastMode.HIGH -> minOf(if (dark) .22f else .36f, wanted)
                    contrastMode == app.semplice.player.data.ContrastMode.BACKED -> minOf(if (dark) .30f else .44f, wanted)
                    else -> minOf(if (dark) .38f else .51f, wanted)
                }
                val blur = when {
                    Build.VERSION.SDK_INT < 31 || prefs.blur == 0 -> Modifier
                    !posterOnly && !editorPreview -> Modifier.blur(prefs.blur.dp)
                    else -> {
                        // Software blur already scales with the bitmap. Match the on-screen
                        // radius to the preview viewport for hardware blur and manual crops.
                        val window = LocalWindowInfo.current.containerSize
                        val shortEdge = minOf(window.width, window.height).coerceAtLeast(1)
                        Modifier.graphicsLayer {
                            val scale = (size.minDimension / shortEdge).coerceIn(0f, 1f)
                            val radius = prefs.blur.dp.toPx() * scale
                            renderEffect = if (radius > 0f) BlurEffect(radius, radius) else null
                            clip = true
                        }
                    }
                }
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
                                    MovieWallpaper(store.movieFile(prefs, draftId), prefs.speed, Modifier.matchParentSize())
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

@Composable
internal fun ThemeBackgroundScene(model: MainViewModel, settings: AppSettings, bottom: Dp) =
    PageDirectory(model, settings, bottom)

internal val WallpaperFit.label get() = when (this) {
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
