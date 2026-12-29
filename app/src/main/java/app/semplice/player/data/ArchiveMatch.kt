package app.semplice.player.data

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.library.tags
import java.io.DataInputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException

internal fun parseM3u(text: String): List<SongIdentity> {
    val result = mutableListOf<SongIdentity>()
    val remote = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    var label = ""
    var ms = 0L
    for (raw in text.removePrefix("\uFEFF").lineSequence()) {
        val row = raw.trim()
        if (row.startsWith("#EXTINF:", true)) {
            ms = row.substringAfter(':').substringBefore(',').toDoubleOrNull()?.takeIf { it in 0.0..86400.0 }
                ?.let { (it * 1000).toLong() } ?: 0L
            label = row.substringAfter(',', "").take(500)
        } else if (row.isNotBlank() && !row.startsWith('#')) {
            // A playlist is a local matching hint, never a request to open a URL.
            if (remote.containsMatchIn(row) && !row.startsWith("file://", ignoreCase = true)) {
                label = ""
                ms = 0L
                continue
            }
            val file = row.substringAfterLast('/').substringAfterLast('\\').take(512)
            val title = label.substringAfter(" - ").ifBlank { file.substringBeforeLast('.') }
            val artist = label.substringBefore(" - ", "")
            result += SongIdentity("m3u:${result.size}", TrackTags(title, artist, ""), ms, null, file)
            label = ""; ms = 0L
            require(result.size <= 100_000)
        }
    }
    require(result.isNotEmpty())
    return result
}

private fun norm(value: String) = value.lowercase().trim()
private fun key(tags: TrackTags) = norm(tags.title) + "\u0000" + norm(tags.artist)
internal class MatchIndex(local: List<Track>, val files: Map<String, String> = emptyMap()) {
    private val byTags = local.groupBy { key(it.tags()) }
    private val byTitle = local.groupBy { norm(it.title) }
    private val byName = local.groupBy { norm(files[it.id].orEmpty()) }
    private val bySize = local.groupBy { it.size }
    private val hashes = mutableMapOf<String, String?>()
    private val hashedSizes = mutableMapOf<Long, Map<String, List<Track>>>()

    fun match(row: SongIdentity, read: (Track) -> String?): SongMatch {
        val tags = row.original ?: row.tags
        val names = if (tags.artist.isNotBlank()) byTags[key(tags)] else byTitle[norm(tags.title)]
        val byFile = if (row.name.isNotBlank()) byName[norm(row.name)] else null
        val candidates = (names.orEmpty().asSequence() + byFile.orEmpty().asSequence())
            .filter { row.duration <= 0 || kotlin.math.abs(it.durationMs - row.duration) <= 1500 }
            .distinctBy { it.id }.take(50).toList()
        val sample = row.fingerprint
        if (sample != null) {
            fun hash(track: Track): String? {
                if (track.id !in hashes) hashes[track.id] = read(track)
                return hashes[track.id]
            }
            // A compilation or many duplicates can have the same byte length. Group once per length.
            val length = sample.substringBefore(':').toLongOrNull()
            val sameSize = if (length == null || length <= 0) null else hashedSizes.getOrPut(length) {
                bySize[length].orEmpty().groupBy { hash(it).orEmpty() }
            }[sample]
            val matches = (sameSize.orEmpty().asSequence() + candidates.asSequence().filter { hash(it) == sample })
                .distinctBy { it.id }.take(50).toList()
            if (matches.isNotEmpty()) return SongMatch(row, matches, matches.size == 1)
        }
        val only = candidates.singleOrNull()
        val sameFile = only != null && row.name.isNotEmpty() && norm(files[only.id].orEmpty()) == norm(row.name)
        val sameTags = only != null && tags.artist.isNotBlank() && key(tags) == key(only.tags())
        // A different file with the same tags is a review candidate, never an automatic match.
        val certain = sample == null &&
            (sameFile && (tags.artist.isBlank() || sameTags) || sameTags && row.duration > 0)
        return SongMatch(row, candidates, certain)
    }
}

internal fun Context.fingerprint(track: Track): String? = try {
    contentResolver.openFileDescriptor(track.uri.toUri(), "r")?.let { parcel ->
        ParcelFileDescriptor.AutoCloseInputStream(parcel).use { input ->
            val total = input.channel.size()
            require(total > 0)
            val md = MessageDigest.getInstance("SHA-256")
            val bytes = ByteArray(32768)
            for (offset in listOf(0L, total / 2, (total - bytes.size).coerceAtLeast(0)).distinct()) {
                input.channel.position(offset)
                val count = minOf(total - offset, bytes.size.toLong()).toInt()
                DataInputStream(input).readFully(bytes, 0, count)
                md.update(bytes, 0, count)
            }
            "$total:" + md.digest().toHexString()
        }
    }
} catch (e: CancellationException) { throw e } catch (_: Exception) { null }
