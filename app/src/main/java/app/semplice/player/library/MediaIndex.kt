package app.semplice.player.library

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media as Audio
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import java.security.MessageDigest
import java.io.FileNotFoundException
import java.io.IOException

internal class MediaIndex(private val context: Context) {
    private val resolver = context.contentResolver

    fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED

    fun readMedia(uri: Uri): Track? {
        val volume = uri.pathSegments.firstOrNull() ?: return null
        return resolver.query(uri, baseProjection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) TrackReader(cursor, volume).row() else null
        }
    }

    fun embeddedTags(uri: Uri, fallback: TrackTags): TrackTags? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            TrackTags(
                clean(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)).ifBlank { fallback.title },
                clean(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)),
                clean(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)),
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun readableDocuments(rows: Collection<Track>): Set<String> {
        val grants = resolver.persistedUriPermissions
            .filter { it.isReadPermission }.map { it.uri.toString() }.toHashSet()
        return rows.mapNotNull { it.documentUri }.filterTo(hashSetOf()) { uri ->
            uri in grants && isDocumentReadable(Uri.parse(uri))
        }
    }

    fun isDocumentReadable(uri: Uri): Boolean = runCatching {
        // Query existence without reading audio bytes or fetching embedded art during an index pass.
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use {
                it.moveToFirst() || it.extras.getBoolean(android.provider.DocumentsContract.EXTRA_LOADING) ||
                    it.extras.containsKey(android.provider.DocumentsContract.EXTRA_ERROR)
            } ?: true
    }.getOrElse { it !is SecurityException && it !is java.io.FileNotFoundException }

    fun readDocument(uri: Uri): Track {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val (displayName, size) = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val length = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    (if (name >= 0) cursor.getString(name) else null) to (if (length >= 0) cursor.getLong(length) else 0L)
                } else null
            }
        } catch (e: SecurityException) {
            throw e
        } catch (_: IllegalArgumentException) {
            null // The audio stream is still usable when a provider omits this projection.
        } ?: (null to 0L)
        val tags: List<String?> = (resolver.openAssetFileDescriptor(uri, "r") ?: throw FileNotFoundException()).use { asset ->
            val retriever = MediaMetadataRetriever()
            val info = try {
                if (asset.declaredLength >= 0) retriever.setDataSource(asset.fileDescriptor, asset.startOffset, asset.declaredLength)
                else retriever.setDataSource(asset.fileDescriptor)
                if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes" &&
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes"
                ) {
                    listOf(
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION),
                    )
                } else null
            } catch (e: SecurityException) {
                throw e
            } catch (_: RuntimeException) {
                null
            } finally {
                runCatching { retriever.release() }
            }
            info ?: run {
                // Some providers omit tags or mislabel containers. Inspect tracks, not just the file extension.
                val extractor = MediaExtractor()
                try {
                    if (asset.declaredLength >= 0) extractor.setDataSource(asset.fileDescriptor, asset.startOffset, asset.declaredLength)
                    else extractor.setDataSource(asset.fileDescriptor)
                    val formats = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                    val audio = formats.firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                    if (audio == null || formats.any { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }) {
                        throw UnsupportedAudioDocument()
                    }
                    val duration = if (audio.containsKey(MediaFormat.KEY_DURATION)) audio.getLong(MediaFormat.KEY_DURATION) / 1_000 else 0
                    listOf(null, null, null, duration.toString())
                } catch (e: IOException) {
                    // An opened, seekable but undecodable file is a skipped candidate. Streaming I/O is inconclusive.
                    if (e is UnsupportedAudioDocument || asset.parcelFileDescriptor.statSize < 0) throw e
                    throw UnsupportedAudioDocument(e)
                } finally {
                    runCatching { extractor.release() }
                }
            }
        }
        val identity = mediaIdentity(uri)
        val volume = identity?.first
        val rowId = identity?.second
        val media = if (volume != null && rowId != null) {
            ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(volume), rowId)
        } else null
        val indexed = media?.let { runCatching { readMedia(it) }.getOrNull() }
        if (indexed != null) return indexed.copy(
            uri = if (hasAudioPermission() || indexed.ownedByApp) indexed.uri else uri.toString(),
            documentUri = uri.toString(),
        ).let { result ->
            // The system row may still describe the previous version of a freshly edited file.
            if (tags.take(3).all { it == null }) result else result.withTags(TrackTags(
                clean(tags[0]).ifBlank { result.title }, clean(tags[1]), clean(tags[2])))
        }
        val fallbackTitle = displayName?.substringBeforeLast('.')?.takeIf(String::isNotBlank) ?: "Audio"
        val key = if (volume != null && rowId != null) mediaId(volume, rowId)
            else "doc:" + MessageDigest.getInstance("SHA-256")
                .digest((documentKey(uri) ?: uri.toString()).toByteArray()).joinToString("") { "%02x".format(it) }
        val artist = clean(tags[1])
        val album = clean(tags[2])
        return Track(
            id = key, volume = volume, uri = uri.toString(), documentUri = uri.toString(),
            title = clean(tags[0]).ifBlank { fallbackTitle }, artist = artist, album = album,
            albumKey = albumKey(album, artist), folderKey = "documents",
            durationMs = tags[3]?.toLongOrNull()?.coerceAtLeast(0) ?: 0,
            dateAdded = System.currentTimeMillis() / 1000L,
            size = size,
        )
    }

    fun mediaIdentity(uri: Uri): Pair<String, Long>? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        val canonical = if (uri.authority == MediaStore.AUTHORITY) uri
            else runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull() ?: return null
        val parts = canonical.pathSegments
        // MediaStore's Files and Audio collections share row ids, playlists and albums do not.
        if (!(parts.size == 4 && parts[1] == "audio" && parts[2] == "media" ||
                parts.size == 3 && parts[1] == "file")) return null
        if (canonical.authority != MediaStore.AUTHORITY) return null
        val rowId = canonical.lastPathSegment?.toLongOrNull() ?: return null
        val sourceVolume = canonical.pathSegments.firstOrNull() ?: return null
        val volume = if (sourceVolume != MediaStore.VOLUME_EXTERNAL) sourceVolume
        else runCatching {
            resolver.query(canonical, arrayOf(MediaStore.MediaColumns.VOLUME_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        return volume?.takeIf(String::isNotBlank)?.let { it to rowId }
    }

    private inner class TrackReader(private val cursor: Cursor, private val volume: String) {
        private val columns = baseProjection.associateWith { cursor.getColumnIndexOrThrow(it) }
        private fun text(column: String) = cursor.getString(columns.getValue(column))
        private fun long(column: String) = cursor.getLong(columns.getValue(column))

        fun row(): Track {
            val id = long(Audio._ID)
            val artist = clean(text(Audio.ARTIST))
            val album = clean(text(Audio.ALBUM))
            val folder = text(Audio.RELATIVE_PATH).orEmpty().trimEnd('/')
            val fallback = text(Audio.DISPLAY_NAME)?.substringBeforeLast('.').orEmpty()
            return Track(
                id = mediaId(volume, id),
                uri = ContentUris.withAppendedId(Audio.getContentUri(volume), id).toString(),
                volume = volume,
                ownedByApp = text(Audio.OWNER_PACKAGE_NAME) == context.packageName,
                title = clean(text(Audio.TITLE)).ifBlank { fallback },
                artist = artist,
                album = album,
                albumKey = albumKey(album, artist),
                folderKey = "$volume:$folder",
                folder = folder,
                durationMs = long(Audio.DURATION).coerceAtLeast(0),
                dateAdded = long(Audio.DATE_ADDED),
                dateModified = long(Audio.DATE_MODIFIED),
                size = long(Audio.SIZE),
            )
        }
    }

    companion object {
        val audioPermission: String
            get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
                else Manifest.permission.READ_EXTERNAL_STORAGE

        private val baseProjection = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.OWNER_PACKAGE_NAME,
        )
    }
}

internal class UnsupportedAudioDocument(cause: Throwable? = null) : IOException("Not a supported audio file", cause)

internal fun mediaId(volume: String, id: Long) = "media:$volume:$id"
private fun clean(text: String?) = text?.trim()?.takeUnless { it == MediaStore.UNKNOWN_STRING }.orEmpty()
internal fun albumKey(album: String, artist: String) = if (album.isEmpty()) "" else "${album.length}:$album$artist"
