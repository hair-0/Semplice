package app.semplice.player.downloads

import android.content.ContentValues
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media as Audio
import app.semplice.player.sources.AudioType
import java.io.IOException

internal enum class SharedAudioState { MISSING, PENDING, PUBLISHED }

internal class SharedAudio(private val context: Context) {
    private val resolver = context.contentResolver

    fun reserve(task: DownloadTask, type: AudioType): Uri {
        val values = ContentValues().apply {
            put(Audio.DISPLAY_NAME, audioFilename(task.title, type.extension))
            put(Audio.TITLE, task.title)
            if (task.artist.isNotEmpty()) put(Audio.ARTIST, task.artist)
            put(Audio.MIME_TYPE, type.mime)
            put(Audio.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Semplice/")
            put(Audio.IS_PENDING, 1)
        }
        return resolver.insert(Audio.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw DownloadFailure(DownloadError.STORAGE)
    }

    fun open(uri: Uri) = resolver.openOutputStream(uri, "w") ?: throw DownloadFailure(DownloadError.STORAGE)

    fun state(uri: Uri): SharedAudioState =
        resolver.query(uri, arrayOf(Audio.IS_PENDING), null, null, null)?.use {
            if (!it.moveToFirst()) SharedAudioState.MISSING
            else if (it.getInt(0) == 0) SharedAudioState.PUBLISHED
            else SharedAudioState.PENDING
        } ?: SharedAudioState.MISSING

    /** Only act on MediaStore audio rows owned by Semplice in its legacy download folder. */
    fun ownedDownloadState(uri: Uri): SharedAudioState {
        val path = uri.pathSegments
        if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY ||
            path.size != 4 || path[1] != "audio" || path[2] != "media" || path[3].toLongOrNull() == null
        ) return SharedAudioState.MISSING
        val projection = arrayOf(Audio.IS_PENDING, Audio.OWNER_PACKAGE_NAME, Audio.RELATIVE_PATH)
        return try {
            resolver.query(uri, projection, null, null, null)?.use {
                if (!it.moveToFirst() || it.getString(1) != context.packageName ||
                    it.getString(2).orEmpty().trimEnd('/') != Environment.DIRECTORY_MUSIC + "/Semplice"
                ) SharedAudioState.MISSING
                else if (it.getInt(0) == 0) SharedAudioState.PUBLISHED
                else SharedAudioState.PENDING
            } ?: SharedAudioState.MISSING
        } catch (_: SecurityException) {
            // Some MediaStore providers return a permission error for an already deleted URI.
            SharedAudioState.MISSING
        }
    }

    fun deleteOwnedPendingDownload(uri: Uri) {
        if (ownedDownloadState(uri) == SharedAudioState.PENDING) {
            try {
                resolver.delete(uri, "${Audio.IS_PENDING} = 1", null)
            } catch (error: SecurityException) {
                if (ownedDownloadState(uri) == SharedAudioState.PENDING) throw error
            }
        }
    }

    fun validate(uri: Uri) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            var hasAudio = false
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) throw DownloadFailure(DownloadError.INVALID_AUDIO)
                if (mime.startsWith("audio/")) hasAudio = true
            }
            if (!hasAudio) throw DownloadFailure(DownloadError.INVALID_AUDIO)
        } catch (_: IOException) {
            throw DownloadFailure(DownloadError.INVALID_AUDIO)
        } catch (_: IllegalArgumentException) {
            throw DownloadFailure(DownloadError.INVALID_AUDIO)
        } finally {
            extractor.release()
        }
    }

    fun publish(uri: Uri) {
        if (resolver.update(uri, ContentValues().apply { put(Audio.IS_PENDING, 0) }, null, null) != 1) {
            throw DownloadFailure(DownloadError.STORAGE)
        }
    }

    fun deletePending(uri: Uri) {
        if (state(uri) == SharedAudioState.PENDING) resolver.delete(uri, null, null)
    }
}

internal class DownloadFailure(val kind: DownloadError) : IOException(kind.name)
