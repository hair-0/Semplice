package app.semplice.player.data

import android.content.Context
import androidx.work.*
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.CancellationException

class FontPrefetch(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Discard delta's automatic prefetch if it was still waiting for Wi-Fi at upgrade.
        if (!inputData.getBoolean("user_requested", false)) return Result.success()
        return download()
    }

    private suspend fun download(): Result = try {
        val selected = catalogFonts.filter { it.label in offlineFamilies }
        fun progress(n: Int) = workDataOf("done" to n, "total" to selected.size)
        setProgress(progress(0))
        for ((index, font) in selected.withIndex()) {
            applicationContext.sempliceGraph.themeImages.prefetchFont(font)
            setProgress(progress(index + 1))
        }
        Result.success(progress(selected.size))
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { if (runAttemptCount < 3) Result.retry() else Result.failure() }

    companion object {
        private val offlineFamilies = setOf("Lora", "Noto Sans SC", "Noto Serif SC")

        const val WORK_NAME = "offline-fonts-v1"

        fun request(scheduler: WorkManager) {
            val work = OneTimeWorkRequestBuilder<FontPrefetch>()
                .setInputData(workDataOf("user_requested" to true))
                .setConstraints(Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED).setRequiresStorageNotLow(true).build()).build()
            scheduler.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, work)
        }
    }
}
