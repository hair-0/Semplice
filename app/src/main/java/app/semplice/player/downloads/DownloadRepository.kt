package app.semplice.player.downloads

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.sources.CatalogItem
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class DownloadRepository(context: Context, db: SempliceDatabase) {
    private val dao = db.downloads()
    private val work by lazy { WorkManager.getInstance(context) }
    private val audio = SharedAudio(context)
    private val gate = Mutex()
    private val reconciled = AtomicBoolean(false)
    val tasks = dao.observe()

    suspend fun enqueue(item: CatalogItem) = withContext(Dispatchers.IO) {
        gate.withLock {
            val previous = dao.get(item.sourceId, item.id)
            if (previous != null && previous.state in active) return@withLock
            if (previous?.state == DownloadStage.COMPLETE && previous.pendingUri != null &&
                runCatching { audio.state(Uri.parse(previous.pendingUri)) }.getOrNull() == SharedAudioState.PUBLISHED
            ) return@withLock
            schedule(
                DownloadTask(
                    sourceId = item.sourceId, trackId = item.id, title = item.title, artist = item.artist,
                    url = item.downloadUrl, mimeType = item.mimeType, token = UUID.randomUUID().toString(),
                    pendingUri = previous?.pendingUri, updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    suspend fun retry(task: DownloadTask) = withContext(Dispatchers.IO) {
        gate.withLock {
            val current = dao.get(task.sourceId, task.trackId) ?: return@withLock
            if (current.token != task.token || current.state !in setOf(DownloadStage.FAILED, DownloadStage.CANCELLED)) {
                return@withLock
            }
            schedule(current.copy(
                token = UUID.randomUUID().toString(), stage = DownloadStage.QUEUED.name, trackKey = null,
                received = 0, total = -1, error = null, updatedAt = System.currentTimeMillis(),
            ))
        }
    }

    // Room and WorkManager cannot share a transaction. Recreate a job if the app exited
    // after saving its task but before WorkManager committed the request.
    suspend fun reconcile() = withContext(Dispatchers.IO) {
        if (!reconciled.compareAndSet(false, true)) return@withContext
        try {
            gate.withLock {
                for (task in dao.unfinished()) {
                    val scheduled = work.getWorkInfosByTag(task.token).get().any { !it.state.isFinished }
                    if (!scheduled) schedule(task)
                }
            }
        } catch (e: Exception) {
            reconciled.set(false)
            throw e
        }
    }

    private suspend fun schedule(task: DownloadTask) {
        dao.save(task)
        try {
            val request = OneTimeWorkRequestBuilder<AudioDownloadWorker>()
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setInputData(workDataOf("source" to task.sourceId, "track" to task.trackId, "token" to task.token))
                .addTag(task.token)
                .build()
            work.enqueueUniqueWork(downloadWorkName(task.sourceId, task.trackId), ExistingWorkPolicy.REPLACE, request)
                .result.get()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            dao.fail(task.token, DownloadError.TRANSFER.name)
            throw e
        }
    }

    suspend fun cancel(task: DownloadTask) = withContext(Dispatchers.IO) {
        gate.withLock {
            if (dao.cancel(task.token) == 0) return@withLock
            val current = dao.get(task.sourceId, task.trackId)
            work.cancelUniqueWork(downloadWorkName(task.sourceId, task.trackId)).result.get()
            current?.pendingUri?.let { runCatching { audio.deletePending(Uri.parse(it)) } }
            Unit
        }
    }

    companion object {
        private val active = setOf(DownloadStage.QUEUED, DownloadStage.DOWNLOADING, DownloadStage.FINISHING)
    }
}
