package app.semplice.player

import android.content.Context
import app.semplice.player.library.FileTags
import app.semplice.player.library.verifyBackup
import java.io.File

/** Use real byte copies and read-back checks without requiring an interactive folder grant. */
internal fun tagWriter(context: Context, afterWrite: () -> Unit = {}): FileTags {
    val writer = FileTags(context, backup = { _, original, digest ->
        val copy = File.createTempFile("tag-fixture-", ".bak", context.cacheDir)
        try {
            original.copyTo(copy, overwrite = true)
            check(copy.inputStream().use { verifyBackup(it, original.length(), digest) })
        } finally { copy.delete() }
    }, afterWrite = afterWrite)
    writer.onCommitted = context.sempliceGraph.fileTags.onCommitted
    return writer
}
