package app.semplice.player.plugins

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Fetch artwork from the enabled integrations’ allowlisted image CDNs without credentials. */
internal class BiliArtwork {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .callTimeout(10, TimeUnit.SECONDS).build()
    private val images = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    suspend fun load(raw: String): Bitmap? {
        val uri = biliArtwork(raw) ?: raw.toHttpUrlOrNull()?.takeIf { it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() && it.host == "i.ytimg.com" } ?: return null
        val key = uri.toString()
        images.get(key)?.let { return it }
        return try {
            http.consume(Request.Builder().url(uri).header("Accept", "image/*").build()) { response ->
                if (!response.isSuccessful || response.body.source().request(4_194_305L)) return@consume null
                val bytes = response.body.bytes()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (minOf(bounds.outWidth, bounds.outHeight) <= 0) return@consume null
                val largest = maxOf(bounds.outWidth, bounds.outHeight)
                var sample = 1
                while (largest / sample > 768) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                    inSampleSize = sample
                })?.also { images.put(key, it) }
            }
        } catch (_: IOException) {
            null
        }
    }
}
