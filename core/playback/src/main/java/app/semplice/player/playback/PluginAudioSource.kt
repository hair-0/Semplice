package app.semplice.player.playback

import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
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
import app.semplice.player.plugins.downloadKey
import java.io.IOException
import kotlinx.coroutines.runBlocking

internal const val PLUGIN_SCHEME = "semplice-plugin"

internal fun pluginId(uri: Uri): PluginTrackId? {
    if (uri.scheme != PLUGIN_SCHEME || uri.host == null || uri.port != -1 || uri.userInfo != null || uri.query != null ||
        uri.fragment != null || uri.pathSegments.size != 2) return null
    return sourceTrackId(uri.host ?: return null, uri.pathSegments[0], uri.pathSegments[1])
}

@OptIn(UnstableApi::class)
internal fun PluginTrack.asMediaItem(): MediaItem {
    val location = Uri.Builder().scheme(PLUGIN_SCHEME).authority(id.providerId)
        .appendPath(id.sourceId).appendPath(id.trackId).build()
    return MediaItem.Builder().setMediaId("plugin:${id.providerId}:${id.downloadKey()}")
        .setUri(location).setMimeType(id.mimeType)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(location).build())
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist).setAlbumTitle(album)
            .setArtworkUri(artwork?.let { Uri.parse(it.toString()) }).setIsPlayable(true)
            .setExtras(Bundle().apply { putInt("semplice.sourcePart", part) }).build())
        .build()
}

// The provider has already considered all usable formats. ExoPlayer must not launch
// a second renderer or repeat a rejected request after the provider has stopped.
internal fun needsUserRetry(error: Throwable): Boolean =
    generateSequence(error) { it.cause }.take(10).any { cause ->
        when (cause) {
            is PluginFailure -> cause.issue != PluginIssue.NETWORK
            is HttpDataSource.InvalidResponseCodeException -> cause.responseCode in setOf(401, 403, 412, 429)
            else -> false
        }
    }

@OptIn(UnstableApi::class)
internal class PluginLoadPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long =
        if (needsUserRetry(loadErrorInfo.exception)) C.TIME_UNSET
        else super.getRetryDelayMsFor(loadErrorInfo)
}

/** Runs on Media3's loader. It never hands a CDN URL to a controller or persists it. */
@OptIn(UnstableApi::class)
internal class PluginAudioSource(
    private val httpFor: (PluginAudio) -> DataSource,
    private val enabled: suspend (PluginTrackId) -> Boolean,
    private val allowed: (PluginAudio) -> Boolean,
    private val resolve: suspend (PluginTrackId) -> PluginAudio,
) : DataSource {
    private val listeners = mutableListOf<TransferListener>()
    private var http: DataSource? = null
    private var local: androidx.media3.datasource.FileDataSource? = null
    private var opened: Uri? = null
    private var cached: Pair<PluginTrackId, PluginAudio>? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners.add(transferListener)
        http?.addTransferListener(transferListener)
        local?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val id = pluginId(dataSpec.uri) ?: throw PluginFailure(PluginIssue.INVALID)
        if (!runBlocking { enabled(id) }) throw PluginFailure(PluginIssue.DISABLED)
        val previous = cached?.takeIf { it.first == id && allowed(it.second) }?.second
        if (previous == null) {
            cached?.second?.localAudio?.delete()
            cached = null
        }
        val audio = previous ?: runBlocking { resolve(id) }
        cached = id to audio
        val length = try {
            openAudio(dataSpec, audio)
        } catch (error: HttpDataSource.InvalidResponseCodeException) {
            if (error.responseCode !in listOf(401, 403, 410) || (previous == null && id.providerId != "youtube")) throw error
            val renewed = runBlocking { resolve(id) }
            cached = id to renewed
            openAudio(dataSpec, renewed)
        }
        opened = dataSpec.uri
        return length
    }

    private fun openAudio(spec: DataSpec, audio: PluginAudio): Long {
        if (!allowed(audio)) {
            audio.localAudio?.delete()
            throw PluginFailure(PluginIssue.DISABLED)
        }
        audio.localAudio?.let { file ->
            val cache = androidx.media3.datasource.FileDataSource()
            listeners.forEach(cache::addTransferListener)
            local = cache
            return cache.open(spec.withUri(Uri.fromFile(file)))
        }
        val client = httpFor(audio)
        listeners.forEach(client::addTransferListener)
        http = client
        val headers = if (audio.referer.isEmpty()) spec.httpRequestHeaders else
            spec.httpRequestHeaders + ("Referer" to audio.referer)
        var last: IOException? = null
        for (url in audio.urls.take(3)) {
            try {
                return client.open(spec.withUri(Uri.parse(url.toString())).withRequestHeaders(headers))
            } catch (error: IOException) {
                runCatching { client.close() }
                if (error is HttpDataSource.InvalidResponseCodeException && error.responseCode in setOf(401, 403) &&
                    app.semplice.player.plugins.youtubeMedia(url) && !app.semplice.player.plugins.expiredYoutubeMedia(url)) {
                    throw PluginFailure(PluginIssue.RESTRICTED)
                }
                if (Thread.currentThread().isInterrupted ||
                    (error is HttpDataSource.InvalidResponseCodeException && error.responseCode in setOf(412, 429))
                ) throw error
                last = error
            }
        }
        throw last ?: PluginFailure(PluginIssue.UNAVAILABLE)
    }

    override fun getUri(): Uri? = opened
    override fun getResponseHeaders(): Map<String, List<String>> = http?.responseHeaders.orEmpty()
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val audio = cached?.second ?: throw PluginFailure(PluginIssue.INVALID)
        if (!allowed(audio)) throw PluginFailure(PluginIssue.DISABLED)
        return (local ?: http ?: throw PluginFailure(PluginIssue.INVALID)).read(buffer, offset, length)
    }
    override fun close() {
        opened = null
        local?.close(); local = null
        http?.close(); http = null
        cached?.second?.takeUnless(allowed)?.let { audio ->
            audio.localAudio?.delete()
            cached = null
        }
    }
}
