package app.semplice.player.ai

import android.content.Context

internal const val TEMP_PREFIX = "transcribe-"

internal fun deleteInterruptedTranscriptions(context: Context, processStartMs: Long) {
    context.cacheDir.listFiles { file -> file.isFile && file.name.startsWith(TEMP_PREFIX) &&
        file.name.endsWith(".tmp") && file.lastModified() < processStartMs }?.forEach { it.delete() }
}
