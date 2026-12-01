package app.semplice.player.downloads

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.library.LibraryRepository
import app.semplice.player.sources.CatalogItem
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class DownloadRepository(private val context: Context, db: SempliceDatabase, private val library: LibraryRepository) {
    private val dao = db.downloads()
    private val work get() = WorkManager.getInstance(context)
    private val audio = SharedAudio(context)
    private val gate = Mutex()
    private var orphanedWorkCancelled = false
    val tasks = dao.observe()

    internal suspend fun enqueue(item: CatalogItem) = withContext(Dispatchers.IO) {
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

    internal suspend fun retry(task: DownloadTask) = withContext(Dispatchers.IO) {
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

    // Called on upgrade and on subsequent launches. Never restart a v1 transfer.
    internal suspend fun retireLegacyDownloads() = withContext(Dispatchers.IO) {
        gate.withLock {
            attemptRetirement {
                if (!orphanedWorkCancelled) {
                    work.cancelAllWorkByTag(AudioDownloadWorker::class.java.name).result.get()
                    orphanedWorkCancelled = true
                }
                for (task in dao.unfinished()) {
                    attemptRetirement {
                        work.cancelUniqueWork(downloadWorkName(task.sourceId, task.trackId)).result.get()
                        val uri = task.pendingUri?.let(Uri::parse)
                        if (uri != null && audio.ownedDownloadState(uri) == SharedAudioState.PUBLISHED) {
                            val track = library.indexPublished(uri)
                            dao.completeRetired(task.token, track.id, track.size)
                        } else {
                            uri?.let(audio::deleteOwnedPendingDownload)
                            dao.cancelRetired(task.token)
                        }
                    }
                }
            }
        }
    }

    private inline fun attemptRetirement(action: () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SempliceDownloads", "Legacy download cleanup will retry on the next foreground entry", e)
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

    internal suspend fun cancel(task: DownloadTask) = withContext(Dispatchers.IO) {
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
