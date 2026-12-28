package app.semplice.player

import android.content.Context
import app.semplice.player.library.FileTags

internal fun tagWriter(context: Context, afterWrite: () -> Unit = {}): FileTags {
    val writer = FileTags(context, afterWrite = afterWrite)
    writer.onCommitted = context.sempliceGraph.fileTags.onCommitted
    return writer
}
