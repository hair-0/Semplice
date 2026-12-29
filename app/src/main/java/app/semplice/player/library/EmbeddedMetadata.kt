package app.semplice.player.library

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import app.semplice.player.sempliceGraph
import com.kyant.taglib.TagLib
import java.io.File
import java.io.FileNotFoundException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** File values are kept as lists. A display string is not a safe replacement for a multi-artist tag. */
internal data class EmbeddedMetadata(val values: Map<String, List<String>>) {
    val tags get() = TrackTags(first("TITLE"), first("ARTIST"), first("ALBUM"))
    fun first(field: String) = values[field]?.firstOrNull().orEmpty()
    fun matches(field: String, text: String) = first(field) == text ||
        values[field]?.joinToString("; ") == text
    fun differs(proposed: TrackTags, selected: Set<String>): Set<String> =
        proposed.fields().filter { (key, value) -> key in selected && !matches(key, value) }.keys
}

internal fun TrackTags.fields() = mapOf("TITLE" to title, "ARTIST" to artist, "ALBUM" to album)

// Distinguish a previous explicit local edit from a scanner's filename fallback or joined artist list.
internal fun pendingFields(draft: TrackTags, initial: TrackTags, local: MetadataOverride?): Set<String> {
    val before = initial.fields()
    val edited = draft.fields().filter { (key, value) -> value != before[key] }.keys
    if (local == null) return edited
    return edited + buildSet {
        if (local.title != null && local.title != local.originalTitle) add("TITLE")
        if (local.artist != null && local.artist != local.originalArtist) add("ARTIST")
        if (local.album != null && local.album != local.originalAlbum) add("ALBUM")
    }
}

internal fun ContentResolver.readEmbedded(uri: Uri): EmbeddedMetadata {
    val fd = openFileDescriptor(uri, "r") ?: throw FileNotFoundException()
    return embeddedMetadata(fd)
}

internal fun Throwable.noSpace(): Boolean = generateSequence(this) { it.cause }.take(8).any {
    it is android.system.ErrnoException && it.errno == android.system.OsConstants.ENOSPC ||
        it.message?.contains("ENOSPC") == true
}

internal fun embeddedMetadata(fd: android.os.ParcelFileDescriptor): EmbeddedMetadata {
    val map = TagLib.getMetadata(fd.detachFd(), false)?.propertyMap
        ?: throw TagWriteException(TagWriteFailure.UNSUPPORTED)
    return EmbeddedMetadata(map.filterKeys { it in setOf("TITLE", "ARTIST", "ALBUM", "DATE", "TRACKNUMBER") }
        .mapValues { it.value.toList() })
}

internal enum class IndexStatus { CURRENT, PENDING, NOT_INDEXED }

internal data class AudioInspection(
    val file: FileTagInfo, val embedded: EmbeddedMetadata?, val local: MetadataOverride?,
    val indexed: TrackTags?,
)

internal suspend fun Context.inspectAudio(track: Track): AudioInspection = withContext(Dispatchers.IO) {
    val graph = this@inspectAudio.sempliceGraph
    val info = graph.fileTags.info(track)
    val tags = try { contentResolver.readEmbedded(track.uri.toUri()) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }
        catch (_: LinkageError) { null }
    val index = MediaIndex(this@inspectAudio)
    val indexed = runCatching { index.mediaRow(track)?.let(index::readMedia)?.tags() }.getOrNull()
    AudioInspection(info, tags, graph.db.library().overrideFor(track.id), indexed)
}

internal fun MediaIndex.mediaRow(track: Track): Uri? {
    val (volume, id) = mediaIdentity(track.uri.toUri()) ?: return null
    return ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(volume), id)
}

/** Scan only a known provider path for this exact audio row. A content URI is never a filesystem path. */
internal suspend fun Context.refreshAudioIndex(track: Track, expected: EmbeddedMetadata): IndexStatus =
    withContext(Dispatchers.IO) {
        val index = MediaIndex(this@refreshAudioIndex)
        val row = index.mediaRow(track) ?: return@withContext IndexStatus.NOT_INDEXED
        fun matches(): Boolean {
            val value = index.readMedia(row) ?: return false
            return value.tags().fields().all { (field, label) ->
                (field == "TITLE" && expected.first(field).isBlank()) || expected.matches(field, label)
            }
        }
        try {
            @Suppress("DEPRECATION")
            val path = contentResolver.query(row, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            if (path != null && File(path).let { it.isAbsolute && it.isFile && it.canonicalPath == path }) {
                withTimeoutOrNull(1800) {
                    suspendCancellableCoroutine { done ->
                        MediaScannerConnection.scanFile(applicationContext, arrayOf(path), null) { _, uri ->
                            if (done.isActive) done.resume(uri)
                        }
                    }
                }
            }
            if (!matches()) delay(180)
            if (matches()) IndexStatus.CURRENT else IndexStatus.PENDING
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { IndexStatus.PENDING }
    }
