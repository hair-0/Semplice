package app.semplice.player.playback

import kotlin.math.roundToInt

internal data class LyricWindowFractions(val x: Float, val y: Float, val width: Float, val height: Float) {
    companion object {
        fun read(saved: Map<String, *>): LyricWindowFractions {
            fun fraction(key: String, fallback: Float) =
                (saved[key] as? Float)?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: fallback
            return LyricWindowFractions(fraction("x", .5f), fraction("y", .67f),
                fraction("width", .83f), fraction("height", 0f))
        }
    }
}

internal data class LyricWindowRect(val x: Int, val y: Int, val width: Int, val height: Int) {
    /** Expansion is transient. The saved geometry always describes the lyrics alone. */
    fun withMenu(w: Int, h: Int, minimumWidth: Int, barHeight: Int): LyricWindowRect {
        val expandedWidth = maxOf(width, minimumWidth).coerceAtMost(w)
        val expandedHeight = (height + barHeight).coerceAtMost(h)
        return LyricWindowRect((x - (expandedWidth - width) / 2).coerceIn(0, w - expandedWidth),
            y.coerceIn(0, h - expandedHeight), expandedWidth, expandedHeight)
    }

    fun normalized(w: Int, h: Int) = LyricWindowFractions(
        x / (w - width).coerceAtLeast(1).toFloat(), y / (h - height).coerceAtLeast(1).toFloat(),
        width.toFloat() / w, height.toFloat() / h)
}

internal class LyricWindowBounds(val width: Int, val height: Int, minW: Int, minH: Int) {
    private val minWidth = minW.coerceIn(1, width)
    private val minHeight = minH.coerceIn(1, height)

    fun restore(position: LyricWindowFractions): LyricWindowRect {
        val w = (position.width * width).roundToInt().coerceIn(minWidth, width)
        val h = (position.height * height).roundToInt().coerceIn(minHeight, height)
        return LyricWindowRect(((width - w) * position.x.coerceIn(0f, 1f)).roundToInt(),
            ((height - h) * position.y.coerceIn(0f, 1f)).roundToInt(), w, h)
    }

    fun drag(rect: LyricWindowRect, dx: Int, dy: Int, resize: Boolean): LyricWindowRect = if (resize)
        rect.copy(width = (rect.width + dx).coerceIn(minWidth, width - rect.x),
            height = (rect.height + dy).coerceIn(minHeight, height - rect.y))
    else rect.copy(x = (rect.x + dx).coerceIn(0, width - rect.width),
        y = (rect.y + dy).coerceIn(0, height - rect.height))
}
