package app.semplice.player.playback

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import app.semplice.player.plugins.PluginAudio
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.PluginTrack
import app.semplice.player.plugins.PluginTrackId
import app.semplice.player.plugins.sourceTrackId
import app.semplice.player.plugins.mimeType
import app.semplice.player.plugins.PreviewClip
import app.semplice.player.plugins.NETEASE_ID
import app.semplice.player.plugins.downloadKey
import java.io.IOException
import kotlinx.coroutines.runBlocking

internal const val PLUGIN_SCHEME = "semplice-plugin"

// Match Media3 clipping to the current grant. A refreshed preview must never play as a full song.
internal fun neteaseGrantKey(start: Long, end: Long): String =
    if (start == 0L && end == C.TIME_END_OF_SOURCE) "netease:full" else "netease:$start:$end"

internal fun pluginId(uri: Uri): PluginTrackId? {
    if (uri.scheme != PLUGIN_SCHEME || uri.host == null || uri.port != -1 || uri.userInfo != null || uri.query != null ||
        uri.fragment != null || uri.pathSegments.size != 2) return null
    return sourceTrackId(uri.host ?: return null, uri.pathSegments[0], uri.pathSegments[1])
}

@OptIn(UnstableApi::class)
internal fun PluginTrack.asMediaItem(preview: PreviewClip? = null): MediaItem {
    val location = Uri.Builder().scheme(PLUGIN_SCHEME).authority(id.providerId)
        .appendPath(id.sourceId).appendPath(id.trackId).build()
    return MediaItem.Builder().setMediaId("plugin:${id.providerId}:${id.downloadKey()}")
        .setUri(location).setMimeType(id.mimeType).apply {
            if (preview != null) setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(preview.startMs).setEndPositionMs(preview.endMs).build())
            if (id.providerId == NETEASE_ID) setCustomCacheKey(neteaseGrantKey(preview?.startMs ?: 0,
                preview?.endMs ?: C.TIME_END_OF_SOURCE))
        }
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(location).build())
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
            .setArtworkUri(artwork?.let { Uri.parse(it.toString()) }).setIsPlayable(true)
            .setExtras(Bundle().apply { putInt("semplice.sourcePart", part) }).build())
        .build()
}

/** Runs on Media3's loader. It never hands a CDN URL to a controller or persists it. */
@OptIn(UnstableApi::class)
internal class PluginAudioSource(
    private val http: DataSource,
    private val enabled: suspend (String) -> Boolean,
    private val netease: DataSource?,
    private val resolve: suspend (PluginTrackId) -> PluginAudio,
) : DataSource {
    constructor(http: DataSource, enabled: suspend () -> Boolean,
        resolve: suspend (PluginTrackId) -> PluginAudio) : this(http, { _ -> enabled() }, null, resolve)

    private var transport: DataSource = http
    private var opened: Uri? = null
    private var cached: Pair<PluginTrackId, PluginAudio>? = null

    override fun addTransferListener(transferListener: TransferListener) {
        http.addTransferListener(transferListener)
        netease?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val id = pluginId(dataSpec.uri) ?: throw PluginFailure(PluginIssue.INVALID)
        if (!runBlocking { enabled(id.providerId) }) throw PluginFailure(PluginIssue.DISABLED)
        transport = if (id.providerId == NETEASE_ID) netease ?: throw PluginFailure(PluginIssue.UNAVAILABLE) else http
        val previous = cached?.takeIf { it.first == id && id.providerId != NETEASE_ID }?.second
        val audio = previous ?: runBlocking { resolve(id) }
        if (id.providerId == NETEASE_ID && dataSpec.key != neteaseGrantKey(audio.preview?.startMs ?: 0,
                audio.preview?.endMs ?: C.TIME_END_OF_SOURCE)) throw PluginFailure(PluginIssue.RESTRICTED)
        cached = id to audio
        val length = try {
            openAudio(dataSpec, audio)
        } catch (error: HttpDataSource.InvalidResponseCodeException) {
            if (id.providerId == NETEASE_ID || previous == null || error.responseCode !in listOf(401, 403, 410)) throw error
            val renewed = runBlocking { resolve(id) }
            cached = id to renewed
            openAudio(dataSpec, renewed)
        }
        opened = dataSpec.uri
        return length
    }

    private fun openAudio(spec: DataSpec, audio: PluginAudio): Long {
        var last: IOException? = null
        for (url in audio.urls.take(3)) {
            try {
                return transport.open(spec.withUri(Uri.parse(url.toString()))
                    .withRequestHeaders(spec.httpRequestHeaders + mapOf("Referer" to audio.referer)))
            } catch (error: IOException) {
                runCatching { transport.close() }
                if (Thread.currentThread().isInterrupted ||
                    (error is HttpDataSource.InvalidResponseCodeException && error.responseCode in setOf(412, 429))
                ) throw error
                last = error
            }
        }
        throw last ?: PluginFailure(PluginIssue.UNAVAILABLE)
    }

    override fun getUri(): Uri? = opened
    override fun getResponseHeaders(): Map<String, List<String>> = transport.responseHeaders
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = transport.read(buffer, offset, length)
    override fun close() {
        opened = null
        transport.close()
    }
}
