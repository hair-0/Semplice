package app.semplice.player.downloads

import android.content.Context
import android.net.Uri
import androidx.work.*
import app.semplice.player.library.tags
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

class CoverRepairWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val graph = applicationContext.sempliceGraph
        val uri = Uri.parse(inputData.getString("uri") ?: return@withContext Result.failure())
        val source = inputData.getString("art") ?: return@withContext Result.failure()
        try {
            if (SharedAudio(applicationContext).ownedDownloadState(uri) != SharedAudioState.PUBLISHED) return@withContext Result.success()
            val song = graph.library.indexPublished(uri)
            val art = graph.biliArtwork.load(source) ?: return@withContext retryLater()
            val bytes = ByteArrayOutputStream().use { out -> check(art.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)); out.toByteArray() }
            graph.fileTags.write(song, uri, song.tags(), cover = bytes, textFields = emptySet()) {}
            Result.success()
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { retryLater() }
    }
    private fun retryLater() = if (runAttemptCount < 3) Result.retry() else Result.failure()
    companion object {
        internal fun schedule(context: Context, task: DownloadTask, uri: Uri) {
            val work = OneTimeWorkRequestBuilder<CoverRepairWorker>().setInputData(workDataOf("uri" to uri.toString(), "art" to task.artwork))
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED)).build()
            WorkManager.getInstance(context).enqueueUniqueWork("cover-" + task.token, ExistingWorkPolicy.KEEP, work)
        }
    }
}
