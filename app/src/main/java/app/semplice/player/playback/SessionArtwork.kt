package app.semplice.player.playback

import android.content.ContentResolver
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import app.semplice.player.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.io.IOException

@OptIn(UnstableApi::class)
internal fun sessionCoverLoader(context: Context): BitmapLoader {
    val images = CacheBitmapLoader(DataSourceBitmapLoader.Builder(context).build())
    fun defaultCover(): ListenableFuture<Bitmap> {
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val id = if (night) R.drawable.aria_cover_dark else R.drawable.aria_cover_light
        val uri = Uri.Builder().scheme(ContentResolver.SCHEME_ANDROID_RESOURCE).authority(context.packageName)
            .appendPath(id.toString()).build()
        return images.loadBitmap(uri)
    }
    return object : BitmapLoader by images {
        override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap> {
            val artwork = images.loadBitmapFromMetadata(metadata) ?: return defaultCover()
            return Futures.catchingAsync(artwork, IOException::class.java, { defaultCover() }, MoreExecutors.directExecutor())
        }
    }
}
