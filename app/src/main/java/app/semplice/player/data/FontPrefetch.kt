package app.semplice.player.data

import android.content.Context
import androidx.work.*
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.CancellationException

class FontPrefetch(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val selected = catalogFonts.filter { it.label in setOf("Lora", "霞鹜文楷") }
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
        fun schedule(context: Context) {
            val prefs = context.getSharedPreferences("font_prefetch", Context.MODE_PRIVATE)
            if (prefs.getBoolean("requested", false)) return
            request(context)
        }
        fun request(context: Context) {
            val prefs = context.getSharedPreferences("font_prefetch", Context.MODE_PRIVATE)
            val work = OneTimeWorkRequestBuilder<FontPrefetch>().setConstraints(Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED).setRequiresStorageNotLow(true).build()).build()
            val result = WorkManager.getInstance(context).enqueueUniqueWork("offline-fonts-v1", ExistingWorkPolicy.KEEP, work).result
            result.addListener({ if (runCatching { result.get() }.isSuccess) prefs.edit().putBoolean("requested", true).apply() },
                androidx.core.content.ContextCompat.getMainExecutor(context))
        }
    }
}
