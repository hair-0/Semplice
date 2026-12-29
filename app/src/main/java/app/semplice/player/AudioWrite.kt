package app.semplice.player

import android.app.RecoverableSecurityException
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.StringRes
import androidx.core.net.toUri
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.WorkflowAuthorization
import app.semplice.player.library.EmbeddedMetadata
import app.semplice.player.library.IndexStatus
import app.semplice.player.library.noSpace
import app.semplice.player.library.readEmbedded
import app.semplice.player.library.refreshAudioIndex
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

internal data class WriteReceipt(val target: Uri, val hash: String?, val index: IndexStatus)

internal sealed interface WriteRequest {
    data class ChooseDocument(val track: Track, val directoryOnly: Boolean = false) : WriteRequest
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
    replaceArtwork: String? = null, revert: SavedFileTags? = null,
    expectedFile: EmbeddedMetadata? = null, validate: suspend () -> Unit = {},
): WriteReceipt {
    val value = tags.normalized()
    if (!restoring && value.title.isBlank() && (textFields == null || "TITLE" in textFields))
        throw MetadataWriteFailure(R.string.metadata_empty_title)
    suspend fun checkSource() {
        val live = library.track(track.id)
        if (live?.available != true) throw MetadataWriteFailure(R.string.metadata_no_track)
        if (!track.sameContentAs(live)) throw MetadataWriteFailure(R.string.metadata_file_changed)
        validate()
    }
    suspend fun attempt(uri: Uri): String? {
        var resume: (() -> Unit)? = null
        val pause: suspend () -> Unit = {
            withContext(Dispatchers.Main.immediate) { resume = playback.holdFileForTagWrite(track.id) }
            checkSource()
        }
        try {
            return if (restoring) {
                fileTags.restore(track, uri, pause)
                null
            } else fileTags.write(track, uri, value, year, trackNumber, cover, textFields, replaceArtwork, revert,
                expectedFile, cover?.let { covers.localStamp(track.id) }, pause)
        } finally {
            // Resume before waiting for an Android permission dialog, including cancellation.
            if (resume != null) withContext(NonCancellable + Dispatchers.Main.immediate) { resume.invoke() }
        }
    }
    try {
        checkSource()
        // An unchanged draft is a read/refresh operation, even if Android has not granted writes.
        if (expectedFile != null && textFields != null && !restoring && year == null &&
            trackNumber == null && cover == null && revert == null && expectedFile.differs(value, textFields).isEmpty()) {
            val uri = track.uri.toUri()
            val digest = withContext(Dispatchers.IO) {
                fileTags.exclusive {
                    checkSource()
                    if (fileTags.read(track) != expectedFile || fileTags.info(track).recovery)
                        throw MetadataWriteFailure(R.string.metadata_file_changed)
                    val hash = fileTags.digest(uri)
                    if (textFields.isNotEmpty()) library.commitFile(app.semplice.player.library.FileCommit(
                        track.id, value, textFields, track.uri, null, null, null, track.size))
                    hash
                }
            }
            return WriteReceipt(uri, digest, applicationContext.refreshAudioIndex(track, expectedFile))
        }
        var target = fileTags.writeAccess(track, library.grantedTreeDocument(track.id)).uri
        var requestedMedia = false
        var requestedDocument = false
        var hash: String?
        while (true) {
            try {
                hash = attempt(target)
                break
            } catch (failure: Exception) {
                // Never retry a touched write. FileTags wraps failures after the first write in TagWriteException.
                if (failure is CancellationException || failure is TagWriteException || failure is MetadataWriteFailure ||
                    failure is AiFailure) throw failure
                val denied = generateSequence<Throwable>(failure) { it.cause }.take(6).any {
                    it is SecurityException || it is FileNotFoundException || it is android.system.ErrnoException &&
                        it.errno in setOf(android.system.OsConstants.EACCES, android.system.OsConstants.EPERM)
                }
                if (!denied || failure.noSpace()) throw failure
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
        // The physical commit has already passed its read-back check. A slow scanner cannot undo it.
        val status = try {
            val actual = withContext(Dispatchers.IO) { applicationContext.contentResolver.readEmbedded(target) }
            applicationContext.refreshAudioIndex(track, actual)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { IndexStatus.PENDING }
        catch (_: LinkageError) { IndexStatus.PENDING }
        diagnostics.event("tags", if (restoring) "restored" else if (status == IndexStatus.PENDING) "index_pending" else "written")
        return WriteReceipt(target, hash, status)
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
        diagnostics.event("tags", "access_denied")
        throw MetadataWriteFailure(R.string.metadata_write_denied, e)
    } catch (e: FileNotFoundException) {
        throw MetadataWriteFailure(R.string.metadata_missing_file, e)
    } catch (e: Exception) {
        diagnostics.event("tags", if (e.noSpace()) "no_space" else "write_failed")
        throw MetadataWriteFailure(if (e.noSpace()) R.string.metadata_no_space else R.string.metadata_write_failed, e)
    } catch (e: LinkageError) {
        throw MetadataWriteFailure(R.string.metadata_unwritable, e)
    }
}
