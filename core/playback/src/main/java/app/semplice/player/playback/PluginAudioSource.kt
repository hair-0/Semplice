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
import app.semplice.player.plugins.BILI_ID
import app.semplice.player.plugins.YOUTUBE_ID
import app.semplice.player.plugins.sourceTrackId
import app.semplice.player.plugins.mimeType
import app.semplice.player.plugins.downloadKey
import app.semplice.player.plugins.expiredMedia
import app.semplice.player.plugins.mediaDenial
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl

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
            is PluginFailure -> cause.issue !in setOf(PluginIssue.NETWORK, PluginIssue.TIMEOUT)
            is HttpDataSource.InvalidResponseCodeException -> mediaDenial(cause.responseCode) != null
            else -> false
        }
    }

@OptIn(UnstableApi::class)
internal class PluginLoadPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long =
        if (needsUserRetry(loadErrorInfo.exception)) C.TIME_UNSET
        else super.getRetryDelayMsFor(loadErrorInfo)
}

/** A byte offset belongs to the rendition opened earlier, even if a resolver now ranks others first. */
internal fun PluginAudio.resumeCandidates(previous: PluginAudio): List<HttpUrl> {
    if (revision != previous.revision || providerId != previous.providerId || localAudio != null) return emptyList()
    val original = previous.urls.singleOrNull() ?: return emptyList()
    return urls.filter { candidate ->
        when (providerId) {
            BILI_ID -> original.encodedPath == candidate.encodedPath
            YOUTUBE_ID -> {
                val itag = original.queryParameterValues("itag").singleOrNull()?.toIntOrNull()
                itag != null && itag > 0 && listOf("itag", "lmt", "clen", "mime", "xtags").all { key ->
                    original.queryParameterValues(key) == candidate.queryParameterValues(key)
                }
            }
            else -> original == candidate
        }
    }
}

/** Runs on Media3's loader. It never hands a CDN URL to a controller or persists it. */
@OptIn(UnstableApi::class)
internal class PluginAudioSource(
    private val httpFor: (PluginAudio) -> DataSource,
    private val enabled: suspend (PluginTrackId) -> Boolean,
    private val allowed: (PluginAudio) -> Boolean,
    private val resolve: suspend (PluginTrackId) -> PluginAudio,
) : DataSource {
    private class StaleAddress : IOException()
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
        val (length, selected) = try {
            openAudio(dataSpec, audio)
        } catch (_: StaleAddress) {
            val renewed = runBlocking { resolve(id) }
            // A first request may already have an offset, without any earlier successful open.
            val resume = previous?.takeIf { dataSpec.position > 0 }
            try { openAudio(dataSpec, renewed, resume) } catch (_: StaleAddress) {
                throw PluginFailure(PluginIssue.UNAVAILABLE)
            }
        }
        cached = id to selected
        opened = dataSpec.uri
        return length
    }

    private fun openAudio(spec: DataSpec, audio: PluginAudio, resume: PluginAudio? = null): Pair<Long, PluginAudio> {
        if (!allowed(audio)) {
            audio.localAudio?.delete()
            throw PluginFailure(PluginIssue.DISABLED)
        }
        val urls = if (resume == null) audio.urls else audio.resumeCandidates(resume)
        if (resume != null && urls.isEmpty()) {
            audio.localAudio?.delete()
            throw PluginFailure(PluginIssue.UNAVAILABLE)
        }
        audio.localAudio?.let { file ->
            val cache = androidx.media3.datasource.FileDataSource()
            listeners.forEach(cache::addTransferListener)
            val size = try {
                cache.open(spec.withUri(Uri.fromFile(file)))
            } catch (failure: IOException) {
                runCatching { cache.close() }
                if (cached?.second?.localAudio != file) file.delete()
                throw failure
            }
            local = cache
            return size to audio
        }
        val client = httpFor(audio.copy(urls = urls))
        listeners.forEach(client::addTransferListener)
        val headers = if (audio.referer.isEmpty()) spec.httpRequestHeaders else
            spec.httpRequestHeaders + ("Referer" to audio.referer)
        var last: IOException? = null
        var stale = false
        for (url in urls.take(3)) {
            if (expiredMedia(url)) { stale = true; continue }
            try {
                val size = client.open(spec.withUri(Uri.parse(url.toString())).withRequestHeaders(headers))
                http = client
                return size to audio.copy(urls = listOf(url))
            } catch (error: IOException) {
                runCatching { client.close() }
                if (Thread.currentThread().isInterrupted || error is PluginFailure) throw error
                if (error is HttpDataSource.InvalidResponseCodeException) {
                    val code = error.responseCode
                    if (code in setOf(404, 410) || (code in setOf(401, 403) && expiredMedia(url))) {
                        stale = true
                        continue
                    }
                    mediaDenial(code)?.let { throw PluginFailure(it) }
                }
                last = error
            }
        }
        if (stale) throw StaleAddress()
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
