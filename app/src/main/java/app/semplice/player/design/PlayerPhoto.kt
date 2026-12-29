package app.semplice.player.design

import android.graphics.Bitmap
import androidx.core.graphics.get
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import app.semplice.player.data.BackgroundKind
import app.semplice.player.data.ThemeBackground
import app.semplice.player.data.ThemeImages
import app.semplice.player.data.WallpaperFit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class PhotoInk(val light: Boolean, val topLight: Boolean, val bottomLight: Boolean,
    val mixed: Boolean, val worst: Float)

@Composable
internal fun photoInk(images: ThemeImages, background: ThemeBackground?, base: Color): PhotoInk? {
    if (background == null || background.kind != BackgroundKind.IMAGE || background.visibility == 0) return null
    val draft = LocalDraftId.current
    val viewport = LocalWindowInfo.current.containerSize
    return key(draft, background, base, viewport) {
        produceState<PhotoInk?>(null) {
            val poster = images.load(background, thumbnail = true, draftId = draft) ?: return@produceState
            value = withContext(Dispatchers.Default) { samplePhoto(poster.bitmap, background, base, viewport) }
        }.value
    }
}

// Sample the visible crop once per photo/viewport, never on the playback clock. Only the
// foreground adapts. A bright sky and a dark foreground can require opposite icon colors.
internal fun samplePhoto(bitmap: Bitmap, prefs: ThemeBackground, base: Color, viewport: IntSize): PhotoInk {
    val w = viewport.width.coerceAtLeast(1).toFloat()
    val h = viewport.height.coerceAtLeast(1).toFloat()
    val frame = wallpaperFrame(prefs, bitmap.width, bitmap.height, w, h)
    val margins = if (prefs.fit == WallpaperFit.EXTEND)
        wallpaperFrame(prefs.copy(fit = WallpaperFit.CROP), bitmap.width, bitmap.height, w, h) else null
    val opacity = prefs.visibility.coerceIn(0, 100) / 100f
    fun pixel(frame: WallpaperFrame, x: Float, y: Float): Color? {
        val u = (x - .5f - frame.x / w) / frame.scaleX + .5f
        val v = (y - .5f - frame.y / h) / frame.scaleY + .5f
        if (u !in 0f..1f || v !in 0f..1f) return null
        return Color(bitmap[(u * (bitmap.width - 1)).toInt(), (v * (bitmap.height - 1)).toInt()])
    }
    var dark = 1f
    var bright = 0f
    var all = 0
    var top = 0
    var bottom = 0
    for (row in 0 until 32) for (column in 0 until 24) {
        val x = (column + .5f) / 24
        val y = (row + .5f) / 32
        val color = pixel(frame, x, y) ?: margins?.let { pixel(it, x, y) } ?: base
        val luma = color.copy(alpha = color.alpha * opacity).compositeOver(base).luminance()
        dark = minOf(dark, luma)
        bright = maxOf(bright, luma)
        val vote = if (luma > .179f) 1 else -1
        all += vote
        if (row < 5) top += vote
        if (row >= 22) bottom += vote
    }
    val light = all > 0 || (all == 0 && base.luminance() > .179f)
    return PhotoInk(light, if (top == 0) light else top > 0, if (bottom == 0) light else bottom > 0,
        mixed = dark < .175f && bright > .183f, worst = if (light) dark else bright)
}
