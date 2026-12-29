package app.semplice.player.downloads

import android.content.ContentValues
import android.media.MediaCodec
import android.media.MediaMuxer
import java.nio.ByteBuffer
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media as Audio
import app.semplice.player.sources.AudioType
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.security.DigestOutputStream
import app.semplice.player.data.matchesExport

internal enum class SharedAudioState { MISSING, PENDING, PUBLISHED, UNAVAILABLE }

// Keep disk failures out of the network retry path, including buffered flush/close failures.
internal inline fun <T> storageStep(action: () -> T): T = try {
    action()
} catch (failure: DownloadFailure) { throw failure }
catch (failure: IOException) { throw DownloadFailure(DownloadError.STORAGE, failure) }
catch (failure: SecurityException) { throw DownloadFailure(DownloadError.STORAGE, failure) }

internal class DownloadSink(private val sink: OutputStream) : OutputStream() {
    override fun write(value: Int) = storageStep { sink.write(value) }
    override fun write(data: ByteArray, offset: Int, size: Int) = storageStep { sink.write(data, offset, size) }
    override fun flush() = storageStep { sink.flush() }
    override fun close() = storageStep { sink.close() }
}

internal class SharedAudio(private val context: Context) {
    private val resolver = context.contentResolver

    fun reserve(task: DownloadTask, type: AudioType): Uri {
        val values = ContentValues().apply {
            put(Audio.DISPLAY_NAME, audioFilename(task.title, type.extension))
            put(Audio.TITLE, task.title)
            if (task.sourceAuthor && task.artist.isNotEmpty()) put(Audio.ARTIST, task.artist)
            put(Audio.MIME_TYPE, type.mime)
            put(Audio.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Semplice/")
            put(Audio.IS_PENDING, 1)
        }
        return resolver.insert(Audio.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw DownloadFailure(DownloadError.STORAGE)
    }

    fun open(uri: Uri) = DownloadSink(storageStep {
        resolver.openOutputStream(uri, "w") ?: throw DownloadFailure(DownloadError.STORAGE)
    })

    fun verifyCopy(uri: Uri, size: Long, checksum: ByteArray) = storageStep {
        if (resolver.openInputStream(uri)?.use { it.matchesExport(size, checksum) } != true)
            throw DownloadFailure(DownloadError.STORAGE)
    }

    fun state(uri: Uri): SharedAudioState = queryState(uri, owned = false)

    /** Only act on MediaStore audio rows owned by Semplice in its download folder. */
    fun ownedDownloadState(uri: Uri): SharedAudioState = queryState(uri, owned = true)

    private fun queryState(uri: Uri, owned: Boolean): SharedAudioState {
        val path = uri.pathSegments
        if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY ||
            path.size != 4 || path[1] != "audio" || path[2] != "media" || path[3].toLongOrNull() == null
        ) return SharedAudioState.MISSING
        val projection = if (owned) arrayOf(Audio.IS_PENDING, Audio.OWNER_PACKAGE_NAME, Audio.RELATIVE_PATH)
            else arrayOf(Audio.IS_PENDING)
        return try {
            resolver.query(uri, projection, null, null, null)?.use {
                when {
                    it.extras.getBoolean(android.provider.DocumentsContract.EXTRA_LOADING) ||
                        it.extras.containsKey(android.provider.DocumentsContract.EXTRA_ERROR) -> SharedAudioState.UNAVAILABLE
                    !it.moveToFirst() -> SharedAudioState.MISSING
                    it.isNull(0) || owned && (it.isNull(1) || it.isNull(2)) -> SharedAudioState.UNAVAILABLE
                    owned && (it.getString(1) != context.packageName ||
                        it.getString(2).trimEnd('/') != Environment.DIRECTORY_MUSIC + "/Semplice") -> SharedAudioState.MISSING
                    it.getInt(0) == 0 -> SharedAudioState.PUBLISHED
                    else -> SharedAudioState.PENDING
                }
            } ?: SharedAudioState.UNAVAILABLE
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (_: SecurityException) {
            // Some versions throw for a deleted item URI. Only confirm absence via an
            // unrestricted collection query when access to the audio collection is granted.
            if (context.checkSelfPermission(app.semplice.player.library.MediaIndex.audioPermission) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) return SharedAudioState.UNAVAILABLE
            try {
                val volume = path[0]
                @Suppress("DEPRECATION")
                val collection = MediaStore.setIncludePending(Audio.getContentUri(volume))
                val absent = resolver.query(collection, arrayOf(Audio._ID), Audio._ID + " = ?", arrayOf(path[3]), null)
                    ?.use { !it.moveToFirst() && !it.extras.getBoolean(android.provider.DocumentsContract.EXTRA_LOADING) &&
                        !it.extras.containsKey(android.provider.DocumentsContract.EXTRA_ERROR) } == true
                if (absent) SharedAudioState.MISSING else SharedAudioState.UNAVAILABLE
            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
            catch (_: RuntimeException) { SharedAudioState.UNAVAILABLE }
        }
        catch (_: RuntimeException) {
            // Permission loss or a provider outage is not evidence of a deletion.
            SharedAudioState.UNAVAILABLE
        }
    }

    fun deleteOwnedPendingDownload(uri: Uri) {
        when (ownedDownloadState(uri)) {
            SharedAudioState.UNAVAILABLE -> throw DownloadFailure(DownloadError.STORAGE)
            SharedAudioState.PENDING -> storageStep {
                val deleted = resolver.delete(uri, Audio.IS_PENDING + " = 1", null)
                if (deleted != 1 && ownedDownloadState(uri) != SharedAudioState.MISSING)
                    throw DownloadFailure(DownloadError.STORAGE)
            }
            else -> Unit
        }
    }

    fun validate(uri: Uri) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) throw DownloadFailure(DownloadError.INVALID_AUDIO)
                if (audioTrack < 0 && mime.startsWith("audio/")) audioTrack = i
            }
            if (audioTrack < 0) throw DownloadFailure(DownloadError.INVALID_AUDIO)
            extractor.selectTrack(audioTrack)
            fun hasSample() = extractor.sampleTrackIndex == audioTrack && extractor.sampleSize > 0L &&
                extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0
            if (!hasSample()) throw DownloadFailure(DownloadError.INVALID_AUDIO)
            val format = extractor.getTrackFormat(audioTrack)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (durationUs > 2_000_000) {
                extractor.seekTo(durationUs - 1_000_000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var last = -1L
                while (hasSample()) {
                    last = extractor.sampleTime
                    if (!extractor.advance()) break
                }
                if (last < durationUs - 2_000_000) throw DownloadFailure(DownloadError.INVALID_AUDIO)
            }
        } catch (_: IOException) {
            throw DownloadFailure(DownloadError.INVALID_AUDIO)
        } catch (_: IllegalArgumentException) {
            throw DownloadFailure(DownloadError.INVALID_AUDIO)
        } finally {
            extractor.release()
        }
    }

    suspend fun prepareOpus(uri: Uri, task: DownloadTask) {
        val ex = MediaExtractor()
        val temp = java.io.File.createTempFile("opus-", ".ogg", context.cacheDir)
        try {
            ex.setDataSource(context, uri, null)
            if (ex.trackCount != 1 || ex.getTrackFormat(0).getString(MediaFormat.KEY_MIME) != MediaFormat.MIMETYPE_AUDIO_OPUS) return
            muxOpus(ex, 0, temp)
            val check = MediaExtractor()
            try { check.setDataSource(temp.path); require(check.trackCount == 1 && check.getTrackFormat(0)
                .getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_OPUS) } finally { check.release() }
            val digest = MessageDigest.getInstance("SHA-256")
            val written = DigestOutputStream(requireNotNull(resolver.openOutputStream(uri, "rwt")), digest).use { out ->
                temp.inputStream().use { it.copyTo(out, 64 * 1024) }
            }
            if (written != temp.length()) throw DownloadFailure(DownloadError.STORAGE)
            verifyCopy(uri, written, digest.digest())
            require(resolver.update(uri, ContentValues().apply {
                put(Audio.MIME_TYPE, "audio/ogg"); put(Audio.DISPLAY_NAME, audioFilename(task.title, "opus"))
            }, null, null) == 1)
        } finally { ex.release(); temp.delete() }
    }

    fun embed(uri: Uri, task: DownloadTask, cover: ByteArray?, credit: String? = null): Boolean {
        fun fd(mode: String) = requireNotNull(resolver.openFileDescriptor(uri, mode)).detachFd()
        val fields = com.kyant.taglib.TagLib.getMetadata(fd("r"), false)?.propertyMap ?: if (credit != null) throw DownloadFailure(DownloadError.INVALID_AUDIO) else return false
        val tags = HashMap(fields)
        if (credit != null) tags["COMMENT"] = arrayOf(credit)
        tags["TITLE"] = arrayOf(task.title)
        if (task.sourceAuthor && task.artist.isNotBlank()) tags["ARTIST"] = arrayOf(task.artist) else tags.remove("ARTIST")
        check(com.kyant.taglib.TagLib.savePropertyMap(fd("rw"), tags))
        val verify = checkNotNull(com.kyant.taglib.TagLib.getMetadata(fd("r"), false)).propertyMap
        check(verify["TITLE"]?.firstOrNull() == task.title &&
            verify["ARTIST"]?.firstOrNull().orEmpty() == if (task.sourceAuthor) task.artist else "")
        if (credit != null) check(verify["COMMENT"]?.contains(credit) == true)
        if (!task.sourceCover) return true
        if (hasPicture(uri)) return true
        val bytes = cover ?: return false
        val picture = com.kyant.taglib.Picture(bytes, "", "Front Cover", "image/jpeg")
        val saved = runCatching {
            com.kyant.taglib.TagLib.savePictures(fd("rw"), arrayOf(picture))
        }.getOrDefault(false)
        // A container writer can rebuild more than the image atom. Retain the complete
        // metadata map, particularly author and attribution, before publishing the file.
        fun retainsTags(): Boolean {
            val after = com.kyant.taglib.TagLib.getMetadata(fd("r"), false)?.propertyMap ?: return false
            return verify.all { (key, values) -> values.contentEquals(after[key]) }
        }
        if (!retainsTags()) check(com.kyant.taglib.TagLib.savePropertyMap(fd("rw"), verify) && retainsTags())
        return saved && runCatching {
            com.kyant.taglib.TagLib.getPictures(fd("r")).orEmpty().any { it.data.contentEquals(bytes) }
        }.getOrDefault(false)
    }

    fun hasPicture(uri: Uri): Boolean {
        val fd = requireNotNull(resolver.openFileDescriptor(uri, "r")).detachFd()
        if (com.kyant.taglib.TagLib.getPictures(fd).orEmpty().isNotEmpty()) return true
        // Some audio formats expose embedded artwork only through Android's extractor.
        // Album-wide MediaStore thumbnails may come from a different song and do not count.
        val reader = android.media.MediaMetadataRetriever()
        return try {
            reader.setDataSource(context, uri)
            reader.embeddedPicture?.isNotEmpty() == true
        } catch (_: RuntimeException) {
            false
        } finally {
            runCatching { reader.release() }
        }
    }

    fun publish(uri: Uri) {
        if (resolver.update(uri, ContentValues().apply { put(Audio.IS_PENDING, 0) }, null, null) != 1) {
            throw DownloadFailure(DownloadError.STORAGE)
        }
    }
}

internal class DownloadFailure(val kind: DownloadError, cause: Throwable? = null) : IOException(kind.name, cause)

/** Copy Opus packets into an Ogg container without decoding or changing their timestamps. */
internal suspend fun muxOpus(ex: MediaExtractor, track: Int, output: File, seconds: Double? = null) {
    ex.selectTrack(track)
    val mux = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
    try {
        val dest = mux.addTrack(ex.getTrackFormat(track))
        mux.start()
        var bytes = ByteBuffer.allocateDirect(64 * 1024)
        val info = MediaCodec.BufferInfo()
        var last = -1L
        while (ex.sampleTime >= 0) {
            currentCoroutineContext().ensureActive()
            val size = ex.sampleSize
            if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED != 0 || size !in 1L..1_048_576L) {
                throw DownloadFailure(DownloadError.INVALID_AUDIO)
            }
            if (size > bytes.capacity()) bytes = ByteBuffer.allocateDirect(size.toInt())
            bytes.clear()
            val n = ex.readSampleData(bytes, 0)
            if (n != size.toInt()) throw DownloadFailure(DownloadError.TRANSFER)
            last = ex.sampleTime
            val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            info.set(0, n, last, flags)
            mux.writeSampleData(dest, bytes, info)
            if (!ex.advance()) break
        }
        if (last < 0L || seconds != null && kotlin.math.abs(last / 1_000_000.0 - seconds) > 2) {
            throw DownloadFailure(DownloadError.TRANSFER)
        }
        mux.stop()
    } finally { mux.release() }
}
