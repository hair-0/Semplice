package app.semplice.player.downloads

import android.content.Context
import androidx.work.*
import app.semplice.player.data.PublishedDownload
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Only the durable token grants an in-flight repair permission to update a file.
 * Pre-gamma workers carried just a URI, so they expire without writing. */
class CoverRepairWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val dao = applicationContext.sempliceGraph.db.organizing()
        val source = inputData.getString("source") ?: return@withContext Result.success()
        val id = inputData.getString("id") ?: return@withContext Result.success()
        val token = inputData.getString("token") ?: return@withContext Result.success()
        parallelism.withPermit {
            val row = dao.publication(source, id)?.takeIf { it.coverToken == token && it.coverStatus == CoverStatus.PENDING }
                ?: return@withPermit Result.success()
            val result = try { DownloadCovers(applicationContext).repair(row, allowLocalWhenBusy = runAttemptCount >= 3) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                if (runAttemptCount < 3) return@withPermit Result.retry()
                CoverStatus.FAILED
            }
            if (result != null) dao.finishCover(token, result.name)
            Result.success()
        }
    }
    companion object {
        private val parallelism = Semaphore(2)
        internal fun schedule(context: Context, row: PublishedDownload) {
            val token = row.coverToken ?: return
            if (row.coverStatus != CoverStatus.PENDING) return
            val work = OneTimeWorkRequestBuilder<CoverRepairWorker>()
                .setInputData(workDataOf("source" to row.sourceId, "id" to row.trackId, "token" to token))
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build()
            WorkManager.getInstance(context).enqueueUniqueWork("artwork-$token", ExistingWorkPolicy.KEEP, work)
        }
    }
}
