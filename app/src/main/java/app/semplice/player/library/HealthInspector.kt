package app.semplice.player.library

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.system.Os
import androidx.core.net.toUri
import app.semplice.player.data.HealthRow
import app.semplice.player.data.RecordingDetails
import app.semplice.player.data.ScanState
import app.semplice.player.playback.LyricFolderIndex
import app.semplice.player.playback.LyricsStore
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json

internal fun healthMatchKey(title: String, artist: String): String {
    fun normalize(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
    val a = normalize(artist)
    val t = normalize(title)
    return if (a in listOf("", "unknown", "unknownartist", "未知艺人", "未知艺术家") || t.isEmpty()) "" else "$a|$t"
}

internal fun missingMetadata(track: Track) = track.artist.isBlank() || track.album.isBlank() ||
    track.artist.trim().lowercase(Locale.ROOT) in setOf("<unknown>", "unknown", "unknown artist", "未知艺人", "未知艺术家")

private val transientFlags = setOf("offline", "access", "unreadable", "lost", "unindexed")

/** Rebuilding search and sort keys alone cannot change a scan result or invalidate a comparison. */
internal fun Track.healthFingerprint(): String {
    val fields = listOf(id, uri, documentUri, volume, ownedByApp.toString(), title, artist, album, folderKey,
        folder, durationMs.toString(), dateAdded.toString(), dateModified.toString(), size.toString(), available.toString())
    val bytes = Json.encodeToString(fields).encodeToByteArray()
    return MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
}

internal fun HealthRow.reusable(stamp: String, hashNeeded: Boolean): Boolean =
    this.stamp == stamp && (!hashNeeded || digest.isNotEmpty()) && flags.split('|').none { it in transientFlags }

/** Filesystem work stays outside Room transactions. The cache never substitutes for checking current access. */
internal class HealthInspector(
    private val app: Context,
    private val covers: CoverCache,
    private val lyrics: LyricsStore,
    private val documentFor: suspend (String) -> Uri?,
) {
    fun newScanIndex() = lyrics.newScanIndex()

    fun volumes(): Set<String>? = try { MediaStore.getExternalVolumeNames(app) } catch (_: RuntimeException) { null }

    suspend fun read(
        track: Track, details: RecordingDetails?, cached: HealthRow?, scan: ScanState,
        hash: Boolean, volumes: Set<String>?, index: LyricFolderIndex, allowed: () -> Boolean,
    ): HealthRow {
        val blank = HealthRow(track.id, "", "|", "", "", track.durationMs, "", scan.token)
        if (volumes != null && !track.volume.isNullOrBlank() && track.volume !in volumes &&
            track.volume !in setOf("external", "internal")) return blank.copy(flags = "|offline|")
        val uri = (track.documentUri ?: track.uri).toUri()
        return try {
            val file = app.contentResolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException()
            val (size, changed) = file.use {
                val stat = runCatching { Os.fstat(it.fileDescriptor) }.getOrNull()
                it.statSize to stat?.let { info -> listOf(info.st_ino, info.st_mtime, info.st_ctime) }
            }
            if (size >= 0 && track.size > 0 && size != track.size) return blank.copy(flags = "|unindexed|")
            if (!allowed()) throw CancellationException()
            val doc = documentFor(track.id)
            if (!allowed()) throw CancellationException()
            val companion = lyrics.companionForScan(track.id, doc, index, allowed)
            if (!allowed()) throw CancellationException()
            val stamp = listOf(track.healthFingerprint(), size, changed, covers.localStamp(track.id), lyrics.localStamp(track.id), companion,
                details?.releaseYear, details?.trackNumber, hash).joinToString(":")
            if (!scan.force && cached?.reusable(stamp, hash) == true) {
                // Group membership is recomputed at the end of every scan.
                cached.copy(scan = scan.token, flags = cached.flags.replace("|same|", "|").replace("|similar|", "|"))
            } else {
                inspect(track, uri, blank.copy(stamp = stamp), hash, details, doc, companion, allowed)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: SecurityException) { blank.copy(flags = "|access|") }
        catch (_: FileNotFoundException) {
            val missingAccess = track.documentUri != null && documentFor(track.id) == null
            blank.copy(flags = if (missingAccess) "|access|" else "|lost|")
        } catch (_: Exception) { blank.copy(flags = "|unreadable|") }
    }

    private suspend fun inspect(track: Track, uri: Uri, row: HealthRow, hash: Boolean, details: RecordingDetails?,
                                doc: Uri?, companion: Boolean?, allowed: () -> Boolean): HealthRow {
        val warnings = linkedSetOf<String>()
        if (!track.available) warnings += "unindexed"
        if (missingMetadata(track)) warnings += "metadata"
        if (covers.load(track, 96) == null) warnings += "cover"
        if (!allowed()) throw CancellationException()
        if (!lyrics.hasLyricsForScan(track.id, doc, companion)) warnings += "lyrics"
        val tags = MediaMetadataRetriever()
        var quality = ""
        try {
            tags.setDataSource(app, uri)
            fun tag(key: Int) = tags.extractMetadata(key)?.trim().orEmpty()
            val bitrate = tag(MediaMetadataRetriever.METADATA_KEY_BITRATE).toLongOrNull()?.div(1000)
            val rate = if (android.os.Build.VERSION.SDK_INT >= 31)
                tag(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE).toIntOrNull() else null
            quality = listOfNotNull(bitrate?.let { "$it kbps" }, rate?.let { "$it Hz" }).joinToString(" · ")
            if (details?.releaseYear == null && tag(MediaMetadataRetriever.METADATA_KEY_YEAR).isEmpty()) warnings += "year"
            if (details?.trackNumber == null && tag(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER).isEmpty()) warnings += "number"
            val fields = listOf(track.title to tag(MediaMetadataRetriever.METADATA_KEY_TITLE),
                track.artist to tag(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                track.album to tag(MediaMetadataRetriever.METADATA_KEY_ALBUM))
            if (fields.any { (a,b) -> a.isNotBlank() && b.isNotBlank() && !a.trim().equals(b,true) }) warnings += "conflict"
        } catch (_: RuntimeException) { warnings += "unreadable" }
        finally { runCatching { tags.release() } }
        val digest = if (hash) {
            val hashBytes = MessageDigest.getInstance("SHA-256")
            var size = 0L
            val input = app.contentResolver.openInputStream(uri) ?: throw IOException()
            input.use {
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (!allowed()) throw CancellationException()
                    val count = it.read(chunk)
                    if (count < 0) break
                    if (count == 0 || count > track.size - size) throw IOException()
                    size += count
                    hashBytes.update(chunk, 0, count)
                }
            }
            if (size != track.size) throw IOException("short read")
            hashBytes.digest().toHexString()
        } else ""
        return row.copy(flags = warnings.joinToString("|", "|", "|"), quality = quality, digest = digest,
            matchKey = healthMatchKey(track.title, track.artist))
    }
}
