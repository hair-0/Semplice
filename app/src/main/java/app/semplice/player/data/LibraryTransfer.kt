package app.semplice.player.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.semplice.player.R
import app.semplice.player.library.Track
import java.util.zip.ZipException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class TransferState(
    val busy: Boolean = false,
    val preview: RestorePreview? = null,
    val choices: Map<String, Track> = emptyMap(),
)

/** Own the temporary preview and the transfer for the lifetime of the ViewModel, including rotation. */
internal class LibraryTransfer(
    private val context: Context,
    private val archive: LibraryArchive,
    private val scope: CoroutineScope,
    private val message: (Int) -> Unit,
) {
    private val mutable = MutableStateFlow(TransferState())
    val state = mutable.asStateFlow()
    val progress = archive.progress
    private var task: Job? = null

    fun choose(originalId: String, selected: Track?) {
        val value = mutable.value
        if (value.busy || value.preview == null) return
        if (selected != null && value.choices.any { it.key != originalId && it.value.id == selected.id }) return
        mutable.value = value.copy(choices =
            if (selected == null) value.choices - originalId else value.choices + (originalId to selected))
    }

    private fun run(operation: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true)
        task = scope.launch {
            try {
                operation()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                message(when (e) {
                    is ExportCheckException -> e.messageId
                    is IllegalStateException -> if (e.message == "stale") R.string.archive_track_changed else R.string.action_failed
                    is ArchiveSpaceException -> R.string.archive_low_space
                    is ArchiveSizeException -> R.string.archive_size_limit
                    is SecurityException, is java.io.FileNotFoundException -> R.string.archive_no_access
                    is ZipException, is IllegalArgumentException, is java.io.EOFException -> R.string.archive_invalid
                    else -> R.string.action_failed
                })
            } finally {
                mutable.value = mutable.value.copy(busy = false)
            }
        }
    }

    fun cancel() {
        if (progress.value?.phase != ArchivePhase.FINISH) task?.cancel()
    }

    fun export(uri: Uri, options: BackupOptions) = run {
        archive.export(uri, options)
        message(R.string.backup_ok)
    }

    fun playlist(uri: Uri, id: Long) = run {
        archive.exportPlaylist(uri, id)
        message(R.string.backup_ok)
    }

    fun inspect(uri: Uri, playlist: Boolean = false, listsFromZipOnly: Boolean = false) = run {
        val name = if (playlist) withContext(Dispatchers.IO) {
            val label = try {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            label?.substringBeforeLast('.') ?: "M3U"
        } else null
        val next = archive.inspect(uri, name, listsFromZipOnly)
        mutable.value.preview?.discard()
        mutable.value = TransferState(busy = true, preview = next)
    }

    fun confirm(replace: Boolean) {
        val value = mutable.value
        val preview = value.preview ?: return
        run {
            archive.restore(preview, value.choices.mapValues { it.value.id }, replace, value.choices)
            preview.discard()
            mutable.value = TransferState(busy = true)
            message(R.string.epsilon_archive_ok)
        }
    }

    fun exportMissing(uri: Uri) = run {
        val value = mutable.value
        val preview = requireNotNull(value.preview)
        withContext(Dispatchers.IO) {
            context.stageExport(uri) { stream ->
                stream.bufferedWriter().use { out ->
                    preview.matches.forEachIndexed { index, row ->
                        ensureActive()
                        if (!row.certain && row.original.id !in value.choices) {
                            val old = row.original
                            val text = listOf(old.tags.title, old.tags.artist, old.tags.album, old.name)
                                .filter(String::isNotBlank).joinToString(" · ")
                                .map { if (it.isISOControl()) ' ' else it }.joinToString("")
                            out.appendLine("${index + 1}. $text")
                        }
                    }
                }
            }
        }
        message(R.string.backup_ok)
    }

    fun discard() {
        if (mutable.value.busy) return
        mutable.value.preview?.discard()
        mutable.value = TransferState()
    }

    fun close() {
        val pending = task
        if (pending == null) discard()
        else {
            pending.invokeOnCompletion { mutable.value.preview?.discard() }
            pending.cancel()
        }
    }
}
