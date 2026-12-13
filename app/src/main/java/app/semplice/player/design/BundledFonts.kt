package app.semplice.player.design

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.font.FontFamily
import org.tukaani.xz.XZInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.lang.ref.WeakReference

// Compose retains the active typeface. Let the 25 MiB native buffer go once users
// switch away from this family and no preview still references it.
private val fontLock = Any()
private var cachedWenKai: WeakReference<FontFamily>? = null

/** Load the original OpenType bytes directly into native font memory on first selection. */
internal fun bundledChineseFont(context: Context, key: String): FontFamily = synchronized(fontLock) {
    require(key == "lxgw")
    cachedWenKai?.get()?.let { return@synchronized it }
    val file = "lxgw_regular"
    val bytes = ByteBuffer.allocateDirect(25_928_940).order(ByteOrder.nativeOrder())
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
    FontFamily(Typeface.CustomFallbackBuilder(family).setSystemFallback("sans-serif").build())
        .also { cachedWenKai = WeakReference(it) }
}
