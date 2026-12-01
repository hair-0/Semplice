package app.semplice.player.downloads

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.semplice.player.sempliceGraph
import app.semplice.player.sources.AudioType
import app.semplice.player.sources.requireHttps
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class AudioDownloadWorker internal constructor(
    context: Context, params: WorkerParameters, private val client: OkHttpClient?,
) : CoroutineWorker(context, params) {
    constructor(context: Context, params: WorkerParameters) : this(context, params, null)

    private val graph get() = applicationContext.sempliceGraph

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // WorkManager calls the two-argument constructor for persisted v1 jobs, even
        // before any activity opens. Only a test factory injects a legacy transport.
        val transport = client ?: return@withContext Result.success()
        val source = inputData.getString("source") ?: return@withContext Result.failure()
        val trackId = inputData.getString("track") ?: return@withContext Result.failure()
        val token = inputData.getString("token") ?: return@withContext Result.failure()
        val dao = graph.db.downloads()
        val task = dao.get(source, trackId) ?: return@withContext Result.success()
        if (task.token != token || dao.start(token) == 0) return@withContext Result.success()

        val audio = SharedAudio(applicationContext)
        var destination = task.pendingUri?.let(Uri::parse)
        try {
            destination?.let { previous ->
                if (audio.state(previous) == SharedAudioState.PUBLISHED) {
                    // A process can die between making the MediaStore row visible and committing Room state.
                    commit(dao, audio, token, previous, 0, alreadyPublished = true)
                    return@withContext Result.success()
                }
                audio.deletePending(previous)
                destination = null
            }

            val type = AudioType.resolve(task.mimeType) ?: throw DownloadFailure(DownloadError.INVALID_AUDIO)
            val request = Request.Builder()
                .url(requireHttps(task.url))
                .header("Accept", type.mime + ", application/octet-stream;q=0.5")
                .build()
            transport.newCall(request).execute().use { response ->
                if (response.code == 429) throw DownloadFailure(DownloadError.RATE_LIMITED)
                if (response.code != 200 || !response.request.url.isHttps) throw DownloadFailure(DownloadError.SERVER)
                val body = response.body
                val expected = body.contentLength()
                if (expected > MAX_AUDIO_BYTES) throw DownloadFailure(DownloadError.FILE_LIMIT)
                if (!type.matchesResponse(response.header("Content-Type"))) throw DownloadFailure(DownloadError.INVALID_AUDIO)
                currentCoroutineContext().ensureActive()
                val uri = audio.reserve(task, type)
                destination = uri
                if (dao.reserve(token, uri.toString()) == 0) throw DownloadSuperseded()
                var received = 0L
                var lastProgress = 0L
                dao.progress(token, received, expected)
                body.byteStream().use { input ->
                    audio.open(uri).buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            received += read
                            if (received > MAX_AUDIO_BYTES) throw DownloadFailure(DownloadError.FILE_LIMIT)
                            output.write(buffer, 0, read)
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastProgress >= 250) {
                                dao.progress(token, received, expected)
                                lastProgress = now
                            }
                        }
                    }
                }
                if (received == 0L || (expected >= 0 && received != expected)) throw DownloadFailure(DownloadError.TRANSFER)
                audio.validate(uri)
                commit(dao, audio, token, uri, received)
            }
            Result.success()
        } catch (_: DownloadSuperseded) {
            Result.success()
        } catch (e: CancellationException) {
            withContext(NonCancellable) { dao.requeue(token) }
            throw e
        } catch (e: Exception) {
            val reason = when (e) {
                is DownloadFailure -> e.kind
                is SecurityException -> DownloadError.STORAGE
                is IOException -> DownloadError.TRANSFER
                else -> DownloadError.STORAGE
            }
            dao.fail(token, reason.name)
            Result.failure()
        } finally {
            withContext(NonCancellable) { destination?.let { runCatching { audio.deletePending(it) } } }
        }
    }

    private suspend fun commit(
        dao: DownloadDao, audio: SharedAudio, token: String, uri: Uri, bytes: Long, alreadyPublished: Boolean = false,
    ) {
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            if (dao.finish(token) == 0) throw DownloadSuperseded()
            if (!alreadyPublished) audio.publish(uri)
            val track = graph.library.indexPublished(uri)
            dao.complete(token, track.id, bytes.takeIf { it > 0 } ?: track.size)
        }
    }
}

private class DownloadSuperseded : IllegalStateException()
