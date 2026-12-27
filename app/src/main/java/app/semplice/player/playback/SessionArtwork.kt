package app.semplice.player.playback

import android.content.ContentResolver
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.appcompat.content.res.AppCompatResources
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import app.semplice.player.R
import app.semplice.player.AppGraph
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import java.io.IOException
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Attach a bounded thumbnail to the active queue entry only. A metadata update keeps playback,
 * language overrides, queue identity and media URI intact. Do not retain an image per queue item. */
@OptIn(UnstableApi::class)
internal fun observeSessionArtwork(scope: CoroutineScope, graph: AppGraph, player: Player) {
    val active = MutableStateFlow<Pair<String, String>?>(null)
    player.addListener(object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            active.value = mediaItem?.takeUnless { it.mediaId.startsWith("plugin:") }?.let { it.mediaId to it.queueIdentity() }
        }
    })
    scope.launch {
        var previous: Pair<Int, String>? = null
        active.collectLatest { selected ->
            previous?.let { (index, entry) ->
                previous = null
                val old = if (index < player.mediaItemCount && player.getMediaItemAt(index).queueIdentity() == entry) index
                    else (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).queueIdentity() == entry }
                if (old != null && old != player.currentMediaItemIndex) {
                    val item = player.getMediaItemAt(old)
                    val metadata = item.mediaMetadata.buildUpon().setArtworkData(null, null).build()
                    player.replaceMediaItem(old, item.buildUpon().setMediaMetadata(metadata).build())
                }
            }
            if (selected == null) return@collectLatest
            val (id, entry) = selected
            graph.covers.revision(id).collectLatest update@{ version ->
                try {
                    // Media3 already handles embedded pictures on initial playback.
                    if (version == 0L && !graph.covers.hasOverride(id) && !graph.covers.hasSource(id)) return@update
                    val track = graph.library.track(id)?.takeIf { it.available } ?: return@update
                    val bytes = withContext(Dispatchers.IO) {
                        val cover = graph.covers.load(track, 192) ?: return@withContext null
                        val output = ByteArrayOutputStream()
                        if (!cover.compress(Bitmap.CompressFormat.JPEG, 82, output) || output.size() > 128 * 1024)
                            return@withContext null
                        output.toByteArray()
                    }
                    val item = player.currentMediaItem?.takeIf { it.mediaId == id && it.queueIdentity() == entry }
                        ?: return@update
                    if (item.mediaMetadata.artworkData.contentEquals(bytes)) return@update
                    val metadata = item.mediaMetadata.buildUpon()
                        .setArtworkData(bytes, bytes?.let { MediaMetadata.PICTURE_TYPE_FRONT_COVER }).build()
                    val index = player.currentMediaItemIndex
                    player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(metadata).build())
                    previous = if (bytes == null) null else index to entry
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { graph.diagnostics.event("cover", "notification") }
            }
        }
    }
}

@OptIn(UnstableApi::class)
internal fun sessionCoverLoader(context: Context): BitmapLoader {
    val images = CacheBitmapLoader(DataSourceBitmapLoader.Builder(context).build())
    fun defaultCover(): ListenableFuture<Bitmap> {
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val cover = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(cover)
        canvas.drawColor(if (night) 0xff292a2d.toInt() else 0xffeeeeef.toInt())
        AppCompatResources.getDrawable(context, R.drawable.aria_mark)?.mutate()?.apply {
            setTint(if (night) android.graphics.Color.WHITE else android.graphics.Color.DKGRAY)
            setBounds(64, 64, 192, 192)
            draw(canvas)
        }
        return Futures.immediateFuture(cover)
    }
    return object : BitmapLoader by images {
        override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap> {
            val artwork = images.loadBitmapFromMetadata(metadata) ?: return defaultCover()
            return Futures.catchingAsync(artwork, IOException::class.java, { defaultCover() }, MoreExecutors.directExecutor())
        }
    }
}
