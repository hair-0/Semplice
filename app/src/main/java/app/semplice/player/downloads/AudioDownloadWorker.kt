package app.semplice.player.downloads

import android.content.Context
import androidx.room.withTransaction
import android.net.Uri
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import app.semplice.player.plugins.BILI_DOWNLOAD_SOURCE
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.PluginSearchProvider
import app.semplice.player.plugins.biliAudioHeaders
import app.semplice.player.plugins.expiredMedia
import app.semplice.player.plugins.mediaDenial
import app.semplice.player.sempliceGraph
import app.semplice.player.sources.AudioType
import app.semplice.player.sources.requireHttps
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.MediaType.Companion.toMediaType
import okio.source
import okio.buffer

class AudioDownloadWorker internal constructor(
    context: Context, params: WorkerParameters, private val client: OkHttpClient?,
) : CoroutineWorker(context, params) {
    constructor(context: Context, params: WorkerParameters) : this(context, params, null)

    override suspend fun doWork(): Result {
        // Old persisted work must not restart on app upgrade. Tests can still exercise it.
        val transport = client ?: return Result.success()
        return transferAudio(applicationContext, inputData, attempts = runAttemptCount, plugin = false) { task, type, consume ->
            val request = Request.Builder().url(requireHttps(task.url))
                .header("Accept", type.mime + ", application/octet-stream;q=0.5").build()
            transport.newCall(request).withResponse { response ->
                if (!response.request.url.isHttps) throw DownloadFailure(DownloadError.SERVER)
                consume(response)
            }
        }
    }
}

class PluginAudioDownloadWorker internal constructor(
    context: Context, params: WorkerParameters, private val testProvider: PluginSearchProvider?,
    private val testClient: OkHttpClient?,
) : CoroutineWorker(context, params) {
    constructor(context: Context, params: WorkerParameters) : this(context, params, null, null)

    override suspend fun doWork(): Result {
        val graph = applicationContext.sempliceGraph
        graph.scripts.store.awaitReady()
        val source = inputData.getString("source")?.removePrefix("plugin:") ?: return Result.failure()
        val owner = graph.scripts.store.installed.value.firstOrNull { it.manifest.id == source }
        fun authorized() = testProvider != null || owner != null &&
            "download" in owner.manifest.capabilities &&
            graph.scripts.store.allowed(source, owner.digest, "network") &&
            graph.scripts.store.allowed(source, owner.digest, "downloads")
        return transferAudio(applicationContext, inputData, attempts = runAttemptCount, plugin = true,
            authorized = ::authorized) { task, _, consume ->
            val id = app.semplice.player.plugins.onlineMediaId(task.sourceId + ":" + task.trackId) ?: throw DownloadFailure(DownloadError.SOURCE_UNAVAILABLE)
            if (!authorized()) throw PluginFailure(PluginIssue.DISABLED)
            val provider = testProvider ?: graph.pluginSearch.providerFor(id.providerId) ?: throw DownloadFailure(DownloadError.SOURCE_UNAVAILABLE)
            val commonsPage = CommonsAudio.selectedPage(task.url)
            if (commonsPage != null && id.providerId == "youtube") {
                if (!graph.settings.settings.first().youtubeEnabled) throw PluginFailure(PluginIssue.DISABLED)
                val copy = graph.commonsAudio.find(id.sourceId, commonsPage).singleOrNull() ?: throw PluginFailure(PluginIssue.UNAVAILABLE)
                graph.commonsAudio.withAudio(applicationContext, copy, progress = { bytes, total ->
                    graph.db.downloads().progress(task.token, bytes, total)
                }) { file ->
                    val req = Request.Builder().url(copy.page).tag(CommonsRecording::class.java, copy).build()
                    val body = file.source().buffer().asResponseBody("audio/opus".toMediaType(), file.length())
                    Response.Builder().request(req).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                        .header("Content-Type", "audio/opus").body(body).build().use { consume(it) }
                }
                return@transferAudio
            }
            val youtube = id.providerId == "youtube"
            val elapsedStart = SystemClock.elapsedRealtime()
            val report = app.semplice.player.plugins.AudioTransferProgress { bytes, total ->
                if (!authorized()) throw PluginFailure(PluginIssue.DISABLED)
                if (!graph.db.downloads().isTransferring(task.token)) throw DownloadSuperseded()
                graph.db.downloads().progress(task.token, bytes, total)
            }
            val partial = ResumableAudio(java.io.File(applicationContext.cacheDir, "stream-parts"), task.token)
            for (refresh in 0..1) {
                if (!authorized()) throw PluginFailure(PluginIssue.DISABLED)
                val audio = withContext(report) { provider.resolveAudio(id) }
                audio.localAudio?.let { file ->
                    try {
                        if (!authorized()) throw PluginFailure(PluginIssue.DISABLED)
                        if (youtube) graph.diagnostics.event("youtube_audio", "sabr_ready")
                        val mime = if (file.extension == "m4a") "audio/mp4" else "audio/webm"
                        // This synthetic response describes the source page, never the private cache path.
                        val request = Request.Builder().url(requireHttps(task.url)).build()
                        val body = file.source().buffer().asResponseBody(mime.toMediaType(), file.length())
                        Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                            .code(200).message("OK").header("Content-Type", mime).body(body).build().use { consume(it) }
                    } finally {
                        if (testProvider == null) file.delete()
                    }
                    return@transferAudio
                }
                val client = testClient ?: graph.pluginHttp(audio, "downloads")
                if (youtube) graph.diagnostics.event("youtube_audio", "direct_ready")
                var expired = false
                var failure: IOException? = null
                for (url in audio.urls.take(3)) {
                    if (!authorized()) throw PluginFailure(PluginIssue.DISABLED)
                    if (expiredMedia(url)) { expired = true; continue }
                    val request = Request.Builder().url(url).biliAudioHeaders(audio).build()
                    if (youtube || task.sourceId == BILI_DOWNLOAD_SOURCE) {
                        val ready = try {
                            partial.fetch(client, request, report.update)
                        } catch (e: AudioHttpError) {
                            if (youtube) graph.diagnostics.event("youtube_audio", "direct_http_" + e.status)
                            if (e.status in setOf(404, 410) || (e.status in setOf(401, 403) && expiredMedia(url))) expired = true
                            else throw PluginFailure(mediaDenial(e.status) ?: PluginIssue.UNAVAILABLE, retryAfterMs = e.waitMillis)
                            continue
                        } catch (e: IOException) {
                            currentCoroutineContext().ensureActive()
                            if (e is PluginFailure || e is DownloadFailure &&
                                e.kind in setOf(DownloadError.STORAGE, DownloadError.FILE_LIMIT)) throw e
                            failure = e
                            continue
                        }
                        try {
                            if (youtube) graph.diagnostics.event("youtube_audio", "direct_received_ms_" + (SystemClock.elapsedRealtime() - elapsedStart))
                            ready.use { consume(it) }
                        } finally { partial.discard() }
                        return@transferAudio
                    }
                    val done = client.newCall(request).withResponse { response ->
                        mediaDenial(response.code)?.let { throw PluginFailure(it) }
                        when (response.code) {
                            404, 410 -> { expired = true; false }
                            502, 503 -> false
                            else -> { consume(response); true }
                        }
                    }
                    if (done) return@transferAudio
                }
                if (!expired) throw (failure ?: DownloadFailure(DownloadError.SERVER))
            }
            throw DownloadFailure(DownloadError.SOURCE_UNAVAILABLE)
        }
    }
}

internal suspend fun <T> Call.withResponse(consume: suspend (Response) -> T): T = coroutineScope {
    val cancelCall = launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { this@withResponse.cancel() }
    }
    try { execute().use { consume(it) } }
    finally { cancelCall.cancel() }
}

private suspend fun transferAudio(
    context: Context,
    input: Data,
    attempts: Int,
    plugin: Boolean,
    authorized: () -> Boolean = { true },
    send: suspend (DownloadTask, AudioType, consume: suspend (Response) -> Unit) -> Unit,
): Result = withContext(Dispatchers.IO) {
    val source = input.getString("source") ?: return@withContext Result.failure()
    val trackId = input.getString("track") ?: return@withContext Result.failure()
    val token = input.getString("token") ?: return@withContext Result.failure()
    if (plugin != source.startsWith("plugin:")) return@withContext Result.failure()
    val graph = context.sempliceGraph
    val dao = graph.db.downloads()
    val task = dao.get(source, trackId) ?: return@withContext Result.success()
    if (task.token != token || dao.start(token) == 0) return@withContext Result.success()

    val audio = SharedAudio(context)
    var destination = task.pendingUri?.let(Uri::parse)
    suspend fun commit(uri: Uri, bytes: Long, alreadyPublished: Boolean = false, embedded: Boolean = false) {
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            graph.downloads.serializePublication {
                if (!alreadyPublished && !authorized()) throw PluginFailure(PluginIssue.DISABLED)
                if (dao.finish(token) == 0) throw DownloadSuperseded()
                if (!alreadyPublished) storageStep { audio.publish(uri) }
                // Some providers expose the indexed row only after the IS_PENDING update returns.
                // Never resend the update or restart a network transfer after a successful publish.
                val track = storageStep {
                    var indexed: app.semplice.player.library.Track? = null
                    for (wait in listOf(0L, 120L, 450L)) {
                        kotlinx.coroutines.delay(wait)
                        if (audio.ownedDownloadState(uri) != SharedAudioState.PUBLISHED) continue
                        try {
                            indexed = graph.library.indexPublished(uri)
                            break
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: IllegalStateException) { /* media index still loading */ }
                    }
                    indexed ?: throw DownloadFailure(DownloadError.STORAGE)
                }
                val publication = task.publication(track.id, embedded)
                graph.db.withTransaction {
                    dao.complete(token, track.id, bytes.takeIf { it > 0 } ?: track.size)
                    graph.db.organizing().savePublished(publication)
                }
                graph.covers.invalidate(track.id)
                // A scheduler outage must not mark already published audio as failed.
                // Startup reconciliation will find the durable PENDING row.
                runCatching { CoverRepairWorker.schedule(context, publication) }
            }
        }
    }

    try {
        destination?.let { previous ->
            val state = audio.ownedDownloadState(previous)
            if (state == SharedAudioState.UNAVAILABLE) throw DownloadFailure(DownloadError.STORAGE)
            if (state == SharedAudioState.PUBLISHED) {
                // The process may have died after publishing but before updating the database.
                commit(previous, 0, alreadyPublished = true)
                return@withContext Result.success()
            }
            audio.deleteOwnedPendingDownload(previous)
            destination = null
        }
        val type = AudioType.resolve(task.mimeType) ?: throw DownloadFailure(DownloadError.INVALID_AUDIO)
        send(task, type) { response ->
            if (!authorized()) throw PluginFailure(PluginIssue.DISABLED)
            if (response.code in setOf(412, 429)) throw DownloadFailure(DownloadError.RATE_LIMITED)
            val body = response.body
            val expected = when (response.code) {
                200 -> body.contentLength()
                206 -> completeRangeLength(response.header("Content-Range"), body.contentLength())
                    ?: throw DownloadFailure(DownloadError.TRANSFER)
                else -> throw DownloadFailure(DownloadError.SERVER)
            }
            if (expected > MAX_AUDIO_BYTES) throw DownloadFailure(DownloadError.FILE_LIMIT)
            val mime = response.header("Content-Type")
            val dashMp4 = plugin && mime?.substringBefore(';')?.trim().equals("video/mp4", ignoreCase = true)
            val actualType = if (source == "plugin:youtube") AudioType.resolve(mime.orEmpty().substringBefore(';')) ?: type else type
            if (!actualType.matchesResponse(mime) && !dashMp4) throw DownloadFailure(DownloadError.INVALID_AUDIO)
            currentCoroutineContext().ensureActive()
            val uri = graph.downloads.serializePublication {
                if (!dao.isTransferring(token)) throw DownloadSuperseded()
                storageStep { audio.reserve(task, actualType) }.also { reserved ->
                    destination = reserved
                    if (dao.reserve(token, reserved.toString()) == 0) throw DownloadSuperseded()
                }
            }
            var received = 0L
            var lastProgress = 0L
            val reportBodyProgress = source !in setOf("plugin:youtube", BILI_DOWNLOAD_SOURCE) &&
                response.request.tag(CommonsRecording::class.java) == null
            if (reportBodyProgress) dao.progress(token, received, expected)
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            body.byteStream().use { stream ->
                audio.open(uri).buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (!authorized()) throw PluginFailure(PluginIssue.DISABLED)
                        val read = stream.read(buffer)
                        if (read == -1) break
                        if (read == 0) throw DownloadFailure(DownloadError.TRANSFER)
                        received += read
                        if (received > MAX_AUDIO_BYTES) throw DownloadFailure(DownloadError.FILE_LIMIT)
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        val now = SystemClock.elapsedRealtime()
                        if (reportBodyProgress && now - lastProgress >= 250) {
                            dao.progress(token, received, expected)
                            lastProgress = now
                        }
                    }
                }
            }
            if (received == 0L || (expected >= 0 && received != expected)) throw DownloadFailure(DownloadError.TRANSFER)
            currentCoroutineContext().ensureActive()
            audio.verifyCopy(uri, received, digest.digest())
            audio.validate(uri)
            var embedded = false
            if (plugin) {
                if (actualType == AudioType.WEBM) storageStep { audio.prepareOpus(uri, task) }
                val artwork = if (task.sourceCover) try {
                    app.semplice.player.plugins.onlineMediaId("$source:$trackId")?.let {
                        graph.sourcePicture(it, task.artwork, refresh = false)
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { null } else null
                val credit = response.request.tag(CommonsRecording::class.java)?.attribution
                embedded = storageStep { audio.embed(uri, task, artwork, credit) }
                audio.validate(uri)
            }
            commit(uri, if (plugin) 0 else received, embedded = embedded)
            if (source == "plugin:youtube") runCatching { graph.diagnostics.event("youtube_audio", "verified_and_indexed") }
        }
        Result.success()
    } catch (_: DownloadSuperseded) {
        Result.success()
    } catch (e: CancellationException) {
        val revoked = !authorized()
        withContext(NonCancellable) { if (revoked) dao.cancel(token) else dao.requeue(token) }
        if (revoked) {
            currentCoroutineContext().ensureActive()
            return@withContext Result.success()
        }
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        if (!authorized() || e is PluginFailure && e.issue == PluginIssue.DISABLED) {
            dao.cancel(token)
            return@withContext Result.success()
        }
        val reason = when (e) {
            is DownloadFailure -> e.kind
            is PluginFailure -> when (e.issue) {
                PluginIssue.LIMIT -> DownloadError.RATE_LIMITED
                PluginIssue.NETWORK -> DownloadError.TRANSFER
                PluginIssue.RESTRICTED -> DownloadError.SOURCE_RESTRICTED
                PluginIssue.LOGIN -> DownloadError.SOURCE_LOGIN
                PluginIssue.REGION -> DownloadError.SOURCE_REGION
                PluginIssue.VERIFY -> DownloadError.SOURCE_VERIFY
                PluginIssue.TIMEOUT -> DownloadError.TIMEOUT
                PluginIssue.FILE_LIMIT -> DownloadError.FILE_LIMIT
                PluginIssue.PROTOCOL -> DownloadError.SOURCE_PROTOCOL
                else -> DownloadError.SOURCE_UNAVAILABLE
            }
            is SecurityException -> DownloadError.STORAGE
            is java.net.SocketTimeoutException -> DownloadError.TIMEOUT
            is IOException -> DownloadError.TRANSFER
            else -> DownloadError.STORAGE
        }
        if (source == "plugin:youtube") {
            val wait = (e as? PluginFailure)?.retryAfterMs
            graph.diagnostics.event("youtube_audio", "transfer_" + reason.name + (wait?.let { "_retry_ms_" + it } ?: ""))
        }
        if (plugin && attempts < 3 && reason in setOf(DownloadError.TRANSFER, DownloadError.SERVER, DownloadError.TIMEOUT)) {
            dao.requeue(token)
            return@withContext Result.retry()
        }
        if (plugin) ResumableAudio(java.io.File(context.cacheDir, "stream-parts"), token).discard()
        dao.fail(token, reason.name)
        Result.failure()
    } finally {
        withContext(NonCancellable) { destination?.let { runCatching { audio.deleteOwnedPendingDownload(it) } } }
    }
}

internal fun completeRangeLength(header: String?, bodyLength: Long): Long? {
    val parts = Regex("""bytes 0-([0-9]+)/([0-9]+)""", RegexOption.IGNORE_CASE).matchEntire(header?.trim().orEmpty()) ?: return null
    val end = parts.groupValues[1].toLongOrNull() ?: return null
    val total = parts.groupValues[2].toLongOrNull() ?: return null
    return total.takeIf { it > 0 && end == it - 1 && (bodyLength < 0 || bodyLength == it) }
}

private class DownloadSuperseded : IllegalStateException()
