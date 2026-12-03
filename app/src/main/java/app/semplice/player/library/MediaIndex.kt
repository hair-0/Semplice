package app.semplice.player.library

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media as Audio
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import java.security.MessageDigest

internal class MediaIndex(private val context: Context) {
    private val resolver = context.contentResolver

    fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED

    fun volumes(): Set<String> = MediaStore.getExternalVolumeNames(context)

    fun readVolume(volume: String): List<Track>? =
        resolver.query(
            MediaStore.Audio.Media.getContentUri(volume), baseProjection,
            MediaStore.MediaColumns.IS_PENDING + " = 0",
            null, null,
        )?.use { cursor ->
            val reader = TrackReader(cursor, volume)
            buildList { while (cursor.moveToNext()) add(reader.row()) }
        }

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

    private fun isDocumentReadable(uri: Uri): Boolean = runCatching {
        // Query existence without reading audio bytes or fetching embedded art during an index pass.
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { it.moveToFirst() } == true
    }.getOrDefault(false)

    fun readDocument(uri: Uri): Track {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val (displayName, size) = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) to cursor.getLong(1) else null
        } ?: (null to 0L)
        val retriever = MediaMetadataRetriever()
        val tags: List<String?> = try {
            retriever.setDataSource(context, uri)
            if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != "yes" ||
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes") {
                throw IllegalArgumentException("Not an audio file")
            }
            listOf(
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION),
            )
        } finally {
            retriever.release()
        }
        val canonical = runCatching { MediaStore.getMediaUri(context, uri) }.getOrNull()
        val volume = canonical?.pathSegments?.firstOrNull()?.takeUnless { it == MediaStore.VOLUME_EXTERNAL }
        val rowId = canonical?.lastPathSegment?.toLongOrNull()
        val media = if (volume != null && rowId != null) {
            ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(volume), rowId)
        } else null
        val indexed = media?.let { runCatching { readMedia(it) }.getOrNull() }
        if (indexed != null) return indexed.copy(
            uri = if (hasAudioPermission() || indexed.ownedByApp) indexed.uri else uri.toString(),
            documentUri = uri.toString(),
        )
        val fallbackTitle = displayName?.substringBeforeLast('.')?.takeIf(String::isNotBlank) ?: "Audio"
        val key = if (volume != null && rowId != null) mediaId(volume, rowId)
            else "doc:" + MessageDigest.getInstance("SHA-256")
                .digest(uri.toString().toByteArray()).joinToString("") { "%02x".format(it) }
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

internal fun mediaId(volume: String, id: Long) = "media:$volume:$id"
private fun clean(text: String?) = text?.trim()?.takeUnless { it == MediaStore.UNKNOWN_STRING }.orEmpty()
internal fun albumKey(album: String, artist: String) = if (album.isEmpty()) "" else "${album.length}:$album$artist"
