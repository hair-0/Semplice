package app.semplice.player.design

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.font.FontFamily
import org.tukaani.xz.XZInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

private val fonts = android.util.LruCache<String, FontFamily>(2)

/** Load the original OpenType bytes directly into native font memory on first selection. */
internal fun bundledChineseFont(context: Context, key: String): FontFamily = synchronized(fonts) {
    fonts.get(key)?.let { return@synchronized it }
    val serif = key == "notoSerif"
    val file = if (serif) "noto_serif_sc" else "noto_sans_sc"
    val bytes = ByteBuffer.allocateDirect(if (serif) 11625800 else 8331336).order(ByteOrder.nativeOrder())
    context.assets.open("fonts/$file.xz").use { packed ->
        XZInputStream(packed, 16384).use { stream ->
            val buffer = ByteArray(65536)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                bytes.put(buffer, 0, n)
            }
        }
    }
    check(!bytes.hasRemaining())
    bytes.flip()
    val font = android.graphics.fonts.Font.Builder(bytes).build()
    val family = android.graphics.fonts.FontFamily.Builder(font).build()
    FontFamily(Typeface.CustomFallbackBuilder(family).setSystemFallback(if (serif) "serif" else "sans-serif").build())
        .also { fonts.put(key, it) }
}
