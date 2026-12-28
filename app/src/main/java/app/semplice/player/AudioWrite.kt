package app.semplice.player

import android.app.RecoverableSecurityException
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.StringRes
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.WorkflowAuthorization
import app.semplice.player.library.SavedFileTags
import app.semplice.player.library.TagWriteException
import app.semplice.player.library.TagWriteFailure
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.library.sameContentAs
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal sealed interface WriteRequest {
    data class ChooseDocument(val track: Track) : WriteRequest
    data class Consent(val sender: IntentSender, val uri: Uri) : WriteRequest
}

internal class MetadataWriteFailure(@StringRes val reason: Int, cause: Throwable? = null) : Exception(null, cause)

@StringRes
internal fun TagWriteFailure.messageId(): Int = when (this) {
    TagWriteFailure.UNSUPPORTED -> R.string.metadata_unwritable
    TagWriteFailure.WRONG_FILE -> R.string.metadata_choose_original
    TagWriteFailure.FILE_CHANGED -> R.string.metadata_file_changed
    TagWriteFailure.RECOVERY -> R.string.metadata_recovery_needed
    TagWriteFailure.WRITE_FAILED -> R.string.metadata_write_failed
    TagWriteFailure.SPACE -> R.string.metadata_no_space
    TagWriteFailure.VERIFY -> R.string.metadata_verify_failed
}

/**
 * Ask once for the reviewed MediaStore rows. The grant is only an optimization. Each save
 * still checks the current track, file, provider permissions and the user's reviewed changes.
 */
internal suspend fun MainViewModel.requestBatchAccess(
    ids: List<String>, coverOnly: Boolean, authorize: WorkflowAuthorization,
    review: suspend (Int) -> Unit,
) = withContext(Dispatchers.IO) {
    if (Build.VERSION.SDK_INT < 30 || ids.size !in 2..500) return@withContext
    val tracks = library.availableByIds(ids)
    val pending = linkedMapOf<Uri, Track>()
    for (id in ids) {
        currentCoroutineContext().ensureActive()
        val track = tracks[id] ?: continue
        if (coverOnly && (covers.hasOverride(id) || covers.load(track, 96) != null)) continue
        val info = fileTags.info(track)
        if (!info.canWriteFormat || info.recovery) continue
        val access = fileTags.writeAccess(track, library.grantedTreeDocument(id))
        if (!access.writable && access.uri.authority == MediaStore.AUTHORITY) pending[access.uri] = track
    }
    if (pending.size < 2) return@withContext
    // Some OEM providers reject a group or a mixed-volume request. In that case retain
    // single-file consent when saving. A user cancellation, however, cancels this batch.
    val sender = runCatching {
        MediaStore.createWriteRequest(applicationContext.contentResolver, pending.keys.toList()).intentSender
    }.getOrNull() ?: return@withContext
    review(pending.size)
    suspend fun checkSelection() {
        val live = library.availableByIds(pending.values.map { it.id })
        if (pending.values.any { track -> live[track.id]?.let(track::sameContentAs) != true })
            throw MetadataWriteFailure(R.string.metadata_file_changed)
    }
    checkSelection()
    val first = pending.keys.first()
    val granted = withContext(Dispatchers.Main.immediate) { authorize(WriteRequest.Consent(sender, first)) }
    if (granted?.uri != first) throw MetadataWriteFailure(R.string.metadata_write_denied)
    checkSelection()
}

/** One explicit save, one exact target. An unsuccessful write never becomes an app-only edit. */
internal suspend fun MainViewModel.writeMetadata(
    track: Track, tags: TrackTags, authorize: WorkflowAuthorization, restoring: Boolean = false,
    year: Int? = null, trackNumber: Int? = null, cover: ByteArray? = null, textFields: Set<String>? = null,
    replaceArtwork: String? = null, revert: SavedFileTags? = null, validate: suspend () -> Unit = {},
) {
    val value = tags.normalized()
    if (!restoring && value.title.isBlank() && (textFields == null || "TITLE" in textFields))
        throw MetadataWriteFailure(R.string.metadata_empty_title)
    suspend fun checkSource() {
        val live = library.track(track.id)
        if (live?.available != true) throw MetadataWriteFailure(R.string.metadata_no_track)
        if (!track.sameContentAs(live)) throw MetadataWriteFailure(R.string.metadata_file_changed)
        validate()
    }
    suspend fun attempt(uri: Uri) {
        var resume: (() -> Unit)? = null
        val pause: suspend () -> Unit = {
            withContext(Dispatchers.Main.immediate) { resume = playback.holdFileForTagWrite(track.id) }
            checkSource()
        }
        try {
            if (restoring) fileTags.restore(track, uri, pause)
            else fileTags.write(track, uri, value, year, trackNumber, cover, textFields, replaceArtwork, revert, pause)
        } finally {
            // Resume before waiting for an Android permission dialog, including cancellation.
            if (resume != null) withContext(NonCancellable + Dispatchers.Main.immediate) { resume.invoke() }
        }
    }
    try {
        checkSource()
        var target = fileTags.writeAccess(track, library.grantedTreeDocument(track.id)).uri
        var requestedMedia = false
        var requestedDocument = false
        while (true) {
            try {
                attempt(target)
                break
            } catch (failure: Exception) {
                if (failure !is SecurityException && failure !is FileNotFoundException) throw failure
                if (requestedDocument) throw failure
                val sender = if (requestedMedia || target.authority != MediaStore.AUTHORITY) null
                    else if (Build.VERSION.SDK_INT >= 30) runCatching {
                        MediaStore.createWriteRequest(applicationContext.contentResolver, listOf(target)).intentSender
                    }.getOrNull()
                    else (failure as? RecoverableSecurityException)?.userAction?.actionIntent?.intentSender
                val request = if (sender != null) {
                    requestedMedia = true
                    WriteRequest.Consent(sender, target)
                } else {
                    requestedDocument = true
                    WriteRequest.ChooseDocument(track)
                }
                val grant = withContext(Dispatchers.Main.immediate) { authorize(request) }
                    ?: throw MetadataWriteFailure(R.string.metadata_write_denied)
                currentCoroutineContext().ensureActive()
                checkSource()
                target = grant.uri
            }
        }
        diagnostics.event("tags", if (restoring) "restored" else "written")
    } catch (e: CancellationException) {
        throw e
    } catch (e: MetadataWriteFailure) {
        throw e
    } catch (e: AiFailure) {
        throw e
    } catch (e: TagWriteException) {
        diagnostics.event("tags", e.failure.name)
        throw MetadataWriteFailure(e.failure.messageId(), e)
    } catch (e: SecurityException) {
        throw MetadataWriteFailure(R.string.metadata_write_denied, e)
    } catch (e: FileNotFoundException) {
        throw MetadataWriteFailure(R.string.metadata_missing_file, e)
    } catch (e: Exception) {
        throw MetadataWriteFailure(R.string.metadata_write_failed, e)
    } catch (e: LinkageError) {
        throw MetadataWriteFailure(R.string.metadata_unwritable, e)
    }
}
