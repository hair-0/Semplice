package app.semplice.player.plugins

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal fun approvedArtwork(raw: String): HttpUrl? = biliArtwork(raw) ?: raw.toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() && it.host == "i.ytimg.com"
}

/** Fetch artwork from the enabled integrations’ allowlisted image CDNs without credentials. */
internal class BiliArtwork(client: OkHttpClient = OkHttpClient()) {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(10, TimeUnit.SECONDS).build()
    private val images = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    suspend fun load(raw: String): Bitmap? {
        val uri = approvedArtwork(raw) ?: return null
        val key = uri.toString()
        images.get(key)?.let { return it }
        return fetch(uri, 768)?.also { images.put(key, it) }
    }

    /** Encode a separate, higher resolution JPEG for consistent M4A and Opus tag support. */
    suspend fun forEmbedding(raw: String): ByteArray? {
        val uri = approvedArtwork(raw) ?: return null
        val bitmap = fetch(uri, 1600) ?: images.get(uri.toString()) ?: return null
        return ByteArrayOutputStream().use { out ->
            if (bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)) out.toByteArray() else null
        }
    }

    private suspend fun fetch(original: HttpUrl, dimension: Int): Bitmap? {
        var uri = original
        val youtube = original.host == "i.ytimg.com"
        repeat(3) {
            val request = Request.Builder().url(uri).header("Accept", "image/*")
                .header("Referer", if (youtube) "https://www.youtube.com/" else "https://www.bilibili.com/").build()
            var redirect: HttpUrl? = null
            val bitmap = try {
                http.consume(request) { response ->
                    if (response.isRedirect) {
                        redirect = response.header("Location")?.let(uri::resolve)?.let { approvedArtwork(it.toString()) }
                            ?.takeIf { (it.host == "i.ytimg.com") == youtube }
                        return@consume null
                    }
                    if (!response.isSuccessful || response.body.source().request(8_388_609L)) return@consume null
                    val bytes = response.body.bytes()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    val largest = maxOf(bounds.outWidth, bounds.outHeight)
                    if (minOf(bounds.outWidth, bounds.outHeight) <= 0 || largest > 32_768) return@consume null
                    var sample = 1
                    while (largest / sample > dimension) sample *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                }
            } catch (_: IOException) { return null }
            uri = redirect ?: return bitmap
        }
        return null
    }
}
