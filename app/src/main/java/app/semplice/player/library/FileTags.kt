package app.semplice.player.library

import android.content.ContentResolver
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import android.util.AtomicFile
import com.kyant.taglib.TagLib
import com.kyant.taglib.Picture
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable internal data class SavedPicture(val data: String, val desc: String, val type: String, val mime: String) {
    fun picture() = Picture(android.util.Base64.decode(data, android.util.Base64.NO_WRAP), desc, type, mime)
}
@Serializable internal data class SavedFileTags(
    val values: Map<String, List<String>> = emptyMap(), val pictures: List<SavedPicture>? = null,
    val originalHash: String, val writtenHash: String
)

// Attached to a specific AI commit, never to unrelated concurrent writes.
internal class TagAudit : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<TagAudit>
    var saved: SavedFileTags? = null
    fun capture(file: File, names: Set<String>, cover: Boolean, original: String, written: String) {
        fun descriptor() = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).detachFd()
        val values = if (names.isEmpty()) emptyMap() else {
            val tags = requireNotNull(TagLib.getMetadata(descriptor(), false)).propertyMap
            names.associateWith { tags[it].orEmpty().toList() }
        }
        val artwork = if (!cover) null else {
            val images = TagLib.getPictures(descriptor()).orEmpty()
            require(images.sumOf { it.data.size.toLong() } <= 16L * 1024 * 1024)
            images.map { SavedPicture(android.util.Base64.encodeToString(it.data, android.util.Base64.NO_WRAP),
                it.description, it.pictureType, it.mimeType) }
        }
        saved = SavedFileTags(values, artwork, original, written)
    }
}

internal data class FileTagInfo(val name: String, val format: String, val size: Long, val canWriteFormat: Boolean, val recovery: Boolean)
internal enum class TagWriteFailure { UNSUPPORTED, WRONG_FILE, FILE_CHANGED, WRITE_FAILED, RECOVERY }
internal class TagWriteException(val failure: TagWriteFailure, cause: Throwable? = null) : IOException(failure.name, cause)

/** A change to the actual picture set invalidates an open replacement preview. */
private fun artworkStamp(pictures: Array<out Picture>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (picture in pictures) {
        digest.update(picture.pictureType.toByteArray())
        digest.update(MessageDigest.getInstance("SHA-256").digest(picture.data))
    }
    return digest.digest().toHexString()
}

internal fun replaceFront(pictures: Array<out Picture>, front: Picture): Array<Picture> {
    // MP4 covr can return an untyped picture. Preserve named back covers, leaflets and other images.
    val old = pictures.indexOfFirst { it.pictureType.equals("Front Cover", true) }.takeIf { it >= 0 }
        ?: pictures.indexOfFirst { it.pictureType.isBlank() || it.pictureType.equals("Other", true) }
    return (listOf(front) + pictures.filterIndexed { i, _ -> i != old }).toTypedArray()
}

/** Only touches an audio file after the user explicitly requests a tag write. */
internal class FileTags(
    private val context: Context,
    private val backup: suspend (Uri, File, String) -> Unit = OriginalBackups(context)::audio,
    private val afterWrite: () -> Unit = {},
) {
    private val resolver: ContentResolver get() = context.contentResolver
    private val lock = Mutex()
    var onCommitted: (suspend (String, TrackTags, Set<String>?) -> Unit)? = null

    internal suspend fun pictureStamp(track: Track): String? = withContext(Dispatchers.IO) {
        try {
            val source = resolver.openFileDescriptor(Uri.parse(track.uri), "r") ?: return@withContext null
            artworkStamp(TagLib.getPictures(source.detachFd()).orEmpty())
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (_: Exception) { null }
        catch (_: LinkageError) { null }
    }

    suspend fun discardPreparations() = withContext(Dispatchers.IO) { lock.withLock {
        File(context.filesDir, "tag-writes").listFiles().orEmpty().forEach { dir ->
            val marker = AtomicFile(File(dir, "pending.json"))
            val pending = runCatching { Json.decodeFromString<PendingWrite>(marker.openRead().bufferedReader().use { it.readText() }) }.getOrNull()
            if (pending?.preparing == true) dir.deleteRecursively()
            else if (pending != null && pending.id != null && pending.tags != null && pending.target != null) {
                try {
                    val hash = digest(Uri.parse(pending.target))
                    if (hash == pending.candidateHash) {
                        onCommitted?.invoke(pending.id, pending.tags, pending.fields)
                        marker.delete(); dir.deleteRecursively()
                    } else if (hash == pending.originalHash) { marker.delete(); dir.deleteRecursively() }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { /* Keep the original until the provider is accessible again. */ }
            }
        }
    } }

    suspend fun info(track: Track): FileTagInfo = withContext(Dispatchers.IO) {
        val uri = Uri.parse(track.uri)
        val details = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0).orEmpty() to it.getLong(1) else null }
        }.getOrNull()
        val name = details?.first?.takeIf(String::isNotBlank) ?: track.uri.substringAfterLast('/')
        val type = runCatching { resolver.getType(uri) }.getOrNull().orEmpty()
        val extension = audioExtension(name, type)
        FileTagInfo(name, extension?.uppercase(Locale.ROOT) ?: type, details?.second ?: track.size,
            extension != null, journal(track).baseFile.isFile)
    }

    fun sameFile(track: Track, uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        val original = Uri.parse(track.uri)
        if (uri == original || uri.toString() == track.documentUri) return true
        val key = documentKey(uri)
        if (key != null && (key == documentKey(original) || key == track.documentUri?.let { documentKey(Uri.parse(it)) })) return true
        fun canonical(value: Uri): Pair<String, String>? {
            val media = if (value.authority == MediaStore.AUTHORITY) value
                else runCatching { MediaStore.getMediaUri(context, value) }.getOrNull()
            val parts = media?.pathSegments ?: return null
            return if (parts.size >= 3 && parts.last().toLongOrNull() != null) parts.first() to parts.last() else null
        }
        val source = canonical(original)
        return source != null && source == canonical(uri)
    }

    suspend fun writeTarget(track: Track, tree: Uri?): Uri = withContext(Dispatchers.IO) {
        val original = Uri.parse(track.uri)
        val documents = listOfNotNull(tree, track.documentUri?.let(Uri::parse), original).distinct()
        val media = documents.firstNotNullOfOrNull { uri ->
            if (uri.authority == MediaStore.AUTHORITY) uri
            else runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull()
        }
        (documents + listOfNotNull(media)).distinct().firstOrNull { uri ->
            sameFile(track, uri) && runCatching { probe(uri) }.isSuccess
        } ?: media ?: original
    }

    suspend fun write(track: Track, target: Uri, tags: TrackTags, year: Int? = null, trackNumber: Int? = null, cover: ByteArray? = null,
        textFields: Set<String>? = null, replaceArtwork: String? = null, revert: SavedFileTags? = null, holdPlayback: suspend () -> Unit) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (!sameFile(track, target)) throw TagWriteException(TagWriteFailure.WRONG_FILE)
                val path = directory(track)
                val journal = journal(track)
                if (journal.baseFile.isFile) throw TagWriteException(TagWriteFailure.RECOVERY)
                val info = info(track)
                val ext = audioExtension(info.name, info.format)
                    ?: throw TagWriteException(TagWriteFailure.UNSUPPORTED)
                // Check permission and seekability without truncating or touching the file.
                probe(target)
                if (!path.isDirectory && !path.mkdirs()) throw IOException("Unable to create tag workspace")
                val size = resolver.openFileDescriptor(target, "r")?.use { it.statSize }?.takeIf { it > 0 } ?: info.size
                if (size <= 0 || size > (path.usableSpace - 4L * 1024 * 1024 - (cover?.size ?: 0)) / 2)
                    throw IOException("Insufficient space for verified tag write")
                val original = File(path, "original.$ext")
                val candidate = File(path, "edited.$ext")
                try {
                    journal.write(PendingWrite(ext, "", "", preparing = true, target = target.toString()))
                    val originalHash = copySource(target, original, size)
                    if (revert != null && originalHash != revert.writtenHash) throw TagWriteException(TagWriteFailure.FILE_CHANGED)
                    original.copyTo(candidate, overwrite = true)
                    updateCandidate(candidate, tags, year, trackNumber, cover, textFields, replaceArtwork, revert)
                    val candidateHash = candidate.inputStream().use { it.sha256() }
                    currentCoroutineContext()[TagAudit]?.capture(original,
                        (textFields ?: setOf("TITLE", "ARTIST", "ALBUM")) +
                            listOfNotNull(year?.let { "DATE" }, trackNumber?.let { "TRACKNUMBER" }),
                        cover != null, originalHash, candidateHash)
                    backup(target, original, originalHash)
                    currentCoroutineContext().ensureActive()
                    withContext(NonCancellable) {
                        holdPlayback()
                        val pending = PendingWrite(ext, originalHash, candidateHash, target = target.toString(),
                            id = track.id, tags = tags, fields = textFields)
                        journal.write(pending)
                        var touched = false
                        var completed = false
                        try {
                            // The session handoff and the journal sync may both outlast a concurrent edit.
                            replace(target, candidate, originalHash) { touched = true }
                            completed = true
                            afterWrite()
                            if (digest(target) != candidateHash) throw IOException("Written bytes did not verify")
                        } catch (failure: Exception) {
                            if (!touched) {
                                journal.delete()
                                throw failure
                            }
                            // Never roll back over an unrelated save, even after a successful fd write.
                            try {
                                recoverOriginal(track, target, pending, allowPartial = !completed)
                                journal.delete()
                            } catch (recovery: Exception) {
                                val problem = if (recovery is TagWriteException && recovery.failure == TagWriteFailure.FILE_CHANGED)
                                    TagWriteFailure.FILE_CHANGED else TagWriteFailure.RECOVERY
                                throw TagWriteException(problem, failure).also { it.addSuppressed(recovery) }
                            }
                            throw TagWriteException(TagWriteFailure.WRITE_FAILED, failure)
                        }
                        onCommitted?.invoke(track.id, tags, textFields)
                        journal.delete()
                    }
                } finally {
                    val preparation = runCatching { Json.decodeFromString<PendingWrite>(journal.openRead().bufferedReader().use { it.readText() }).preparing }.getOrDefault(false)
                    if (preparation) journal.delete()
                    if (!journal.baseFile.isFile) path.deleteRecursively()
                }
            }
        }

    suspend fun restore(track: Track, target: Uri, holdPlayback: suspend () -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!sameFile(track, target)) throw TagWriteException(TagWriteFailure.WRONG_FILE)
            val journal = journal(track)
            val pending = readPending(track)
            if (!pending.preparing) {
                probe(target)
                withContext(NonCancellable) {
                    holdPlayback()
                    recoverOriginal(track, target, pending, allowPartial = true)
                }
            }
            journal.delete()
            directory(track).deleteRecursively()
        }
    }

    /** Explicitly keep the current document. A fresh, verified external copy must exist first. */
    suspend fun archiveRecovery(track: Track) = withContext(Dispatchers.IO) {
        lock.withLock {
            val pending = readPending(track)
            if (pending.preparing) throw TagWriteException(TagWriteFailure.RECOVERY)
            backup(Uri.parse(track.uri), verifiedOriginal(track, pending), pending.originalHash)
            currentCoroutineContext().ensureActive()
            journal(track).delete()
            directory(track).deleteRecursively()
            Unit
        }
    }

    private fun readPending(track: Track): PendingWrite {
        val state = try {
            journal(track).openRead().bufferedReader().use { Json.decodeFromString<PendingWrite>(it.readText()) }
        } catch (failure: Exception) {
            throw TagWriteException(TagWriteFailure.RECOVERY, failure)
        }
        if (state.ext !in supported || state.id != null && state.id != track.id)
            throw TagWriteException(TagWriteFailure.RECOVERY)
        return state
    }

    private fun verifiedOriginal(track: Track, pending: PendingWrite): File {
        val original = File(directory(track), "original.${pending.ext}")
        if (!original.isFile || original.inputStream().use { it.sha256() } != pending.originalHash)
            throw TagWriteException(TagWriteFailure.RECOVERY)
        return original
    }

    private fun recoverOriginal(track: Track, target: Uri, pending: PendingWrite, allowPartial: Boolean) {
        val original = verifiedOriginal(track, pending)
        val live = digest(target)
        if (live == pending.originalHash) return
        if (live != pending.candidateHash) {
            val edited = File(directory(track), "edited.${pending.ext}")
            if (!allowPartial || !edited.isFile || edited.inputStream().use { it.sha256() } != pending.candidateHash ||
                !open(target).use { matchesInterruptedWrite(it, original, edited) })
                throw TagWriteException(TagWriteFailure.FILE_CHANGED)
        }
        replace(target, original, live)
        if (digest(target) != pending.originalHash) throw TagWriteException(TagWriteFailure.RECOVERY)
    }

    private fun probe(uri: Uri) {
        if (DocumentsContract.isTreeUri(uri)) FolderGrants(context).ensureMusicWrite(uri)
        resolver.openFileDescriptor(uri, "rw")?.use { parcel ->
            try {
                Os.lseek(parcel.fileDescriptor, 0, OsConstants.SEEK_CUR)
            } catch (failure: Exception) {
                throw TagWriteException(TagWriteFailure.UNSUPPORTED, failure)
            }
        } ?: throw FileNotFoundException("No writable descriptor")
    }

    private suspend fun copySource(uri: Uri, output: File, expectedSize: Long): String {
        val context = currentCoroutineContext()
        return open(uri).use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            FileOutputStream(output).use { stream ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    context.ensureActive()
                    val bytes = input.read(buffer)
                    if (bytes < 0) break
                    if (bytes == 0 || bytes > expectedSize - total) throw TagWriteException(TagWriteFailure.FILE_CHANGED)
                    total += bytes
                    stream.write(buffer, 0, bytes)
                    digest.update(buffer, 0, bytes)
                }
                if (total != expectedSize) throw TagWriteException(TagWriteFailure.FILE_CHANGED)
                stream.fd.sync()
            }
            digest.digest().toHexString()
        }
    }

    private fun updateCandidate(file: File, tags: TrackTags, year: Int?, trackNumber: Int?, cover: ByteArray?, textFields: Set<String>?,
        replaceArtwork: String?, revert: SavedFileTags?) {
        fun read() = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).let {
            TagLib.getMetadata(it.detachFd(), false)?.propertyMap
        } ?: throw TagWriteException(TagWriteFailure.UNSUPPORTED)
        val updated = HashMap(read())
        val expected = mapOf("TITLE" to tags.title, "ARTIST" to tags.artist, "ALBUM" to tags.album)
            .filterKeys { textFields == null || it in textFields }.toMutableMap()
        year?.let { expected["DATE"] = it.toString() }
        trackNumber?.let { expected["TRACKNUMBER"] = it.toString() }
        for ((key, text) in expected) {
            if (text.isEmpty()) updated.remove(key) else updated[key] = arrayOf(text)
        }
        if (revert != null) {
            require(expected.isEmpty() && cover == null)
            revert.values.forEach { (key, values) ->
                require(key in setOf("TITLE", "ARTIST", "ALBUM", "DATE", "TRACKNUMBER"))
                if (values.isEmpty()) updated.remove(key) else updated[key] = values.toTypedArray()
            }
            revert.pictures?.let { items ->
                val restored = items.map { it.picture() }.toTypedArray()
                val rw = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
                if (!TagLib.savePictures(rw.detachFd(), restored)) throw TagWriteException(TagWriteFailure.WRITE_FAILED)
                val observed = TagLib.getPictures(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).detachFd()).orEmpty()
                if (artworkStamp(observed) != artworkStamp(restored)) throw TagWriteException(TagWriteFailure.WRITE_FAILED)
            }
        }
        if (expected.isNotEmpty() || revert?.values?.isNotEmpty() == true) {
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
            if (!TagLib.savePropertyMap(fd.detachFd(), updated)) throw TagWriteException(TagWriteFailure.UNSUPPORTED)
        }
        if (cover != null) {
            fun pictures() = TagLib.getPictures(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).detachFd()).orEmpty()
            val original = pictures()
            if (if (replaceArtwork == null) original.isNotEmpty() else artworkStamp(original) != replaceArtwork)
                throw TagWriteException(TagWriteFailure.FILE_CHANGED)
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(cover, 0, cover.size, bounds)
            val mime = bounds.outMimeType ?: throw TagWriteException(TagWriteFailure.UNSUPPORTED)
            val next = replaceFront(original, Picture(cover, "", "Front Cover", mime))
            if (!TagLib.savePictures(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE).detachFd(), next))
                throw TagWriteException(TagWriteFailure.WRITE_FAILED)
            val verified = pictures()
            val primary = verified.firstOrNull { it.pictureType.equals("Front Cover", true) } ?: verified.firstOrNull()
            if (verified.size != next.size || primary?.data?.contentEquals(cover) != true)
                throw TagWriteException(TagWriteFailure.WRITE_FAILED)
            val remaining = verified.toMutableList()
            next.forEach { picture ->
                val match = remaining.indexOfFirst { it.data.contentEquals(picture.data) }
                if (match < 0) throw TagWriteException(TagWriteFailure.WRITE_FAILED)
                remaining.removeAt(match)
            }
        }
        val after = read()
        if (revert != null && (updated.any { (key, values) -> !values.contentEquals(after[key]) } ||
                revert.values.any { (key, values) -> after[key].orEmpty().toList() != values }))
            throw TagWriteException(TagWriteFailure.WRITE_FAILED)
        // An artwork-only repair must never silently drop other fields, including credits.
        if (cover != null && textFields?.isEmpty() == true &&
            updated.any { (field, values) -> !values.contentEquals(after[field]) })
            throw TagWriteException(TagWriteFailure.WRITE_FAILED)
        if (expected.any { (key, text) -> after[key]?.firstOrNull().orEmpty() != text }) {
            throw TagWriteException(TagWriteFailure.WRITE_FAILED)
        }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val types = (0 until extractor.trackCount).mapNotNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)
            }
            if (types.none { it.startsWith("audio/") } || types.any { it.startsWith("video/") }) {
                throw TagWriteException(TagWriteFailure.UNSUPPORTED)
            }
        } finally {
            extractor.release()
        }
    }

    private fun replace(uri: Uri, file: File, expected: String, starting: () -> Unit = {}) {
        resolver.openFileDescriptor(uri, "rw")?.use { parcel ->
            // Compare the same open file we will write. Reopening the URI could select a different file.
            Os.lseek(parcel.fileDescriptor, 0, OsConstants.SEEK_SET)
            val live = ParcelFileDescriptor.AutoCloseInputStream(parcel.dup()).use { it.sha256() }
            if (live != expected) throw TagWriteException(TagWriteFailure.FILE_CHANGED)
            Os.lseek(parcel.fileDescriptor, 0, OsConstants.SEEK_SET)
            ParcelFileDescriptor.AutoCloseOutputStream(parcel.dup()).use { out ->
                file.inputStream().use {
                    starting()
                    it.copyTo(out, 64 * 1024)
                }
                Os.ftruncate(parcel.fileDescriptor, file.length())
                out.fd.sync()
            }
        } ?: throw FileNotFoundException("No writable descriptor")
    }

    private fun open(uri: Uri) = resolver.openInputStream(uri) ?: throw FileNotFoundException("No readable descriptor")
    private fun digest(uri: Uri) = open(uri).use { it.sha256() }
    private fun directory(track: Track) = File(context.filesDir, "tag-writes/" +
        MessageDigest.getInstance("SHA-256").digest(track.id.toByteArray()).toHexString())
    private fun journal(track: Track) = AtomicFile(File(directory(track), "pending.json"))

    @Serializable
    private data class PendingWrite(val ext: String, val originalHash: String, val candidateHash: String, val preparing: Boolean = false, val target: String? = null, val id: String? = null,
        val tags: TrackTags? = null, val fields: Set<String>? = null)

    private fun AtomicFile.write(pending: PendingWrite) {
        val encoded = Json.encodeToString(pending).toByteArray()
        val stream = startWrite()
        try {
            stream.write(encoded)
            stream.fd.sync()
            finishWrite(stream)
        } catch (failure: Exception) {
            failWrite(stream)
            throw failure
        }
        if (!openRead().use { it.readBytes().contentEquals(encoded) }) throw IOException("Journal verification failed")
    }

    private fun InputStream.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val bytes = read(buffer)
            if (bytes < 0) break
            if (bytes == 0) throw IOException("Empty provider read")
            digest.update(buffer, 0, bytes)
        }
        return digest.digest().toHexString()
    }

    private companion object {
        val supported = setOf("mp3", "flac", "m4a", "ogg", "opus")
        fun audioExtension(name: String, type: String): String? =
            name.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it in supported } ?: when (type.lowercase(Locale.ROOT)) {
                "audio/mpeg", "mp3" -> "mp3"
                "audio/flac", "audio/x-flac", "flac" -> "flac"
                "audio/mp4", "audio/m4a", "audio/x-m4a", "m4a" -> "m4a"
                else -> null
            }
    }
}
