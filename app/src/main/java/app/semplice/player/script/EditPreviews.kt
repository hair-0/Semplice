package app.semplice.player.script

import app.semplice.player.CoverTarget
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.data.RecordingDetails
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.library.sameContentAs
import app.semplice.player.playback.LyricBaseline
import app.semplice.player.playback.LyricLine
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A fingerprint covers word timings and translations as well as the external file. */
internal data class LyricProof(val draft: String, val sidecar: String?) {
    fun check(current: LyricBaseline) {
        if (this != current.proof()) changedPreview()
    }
}

internal fun LyricBaseline.proof(): LyricProof {
    val bytes = Json.encodeToString(lines).encodeToByteArray()
    return LyricProof(MessageDigest.getInstance("SHA-256").digest(bytes).toHexString(), sidecar)
}

internal fun changedPreview(): Nothing = throw AiFailure(AiIssue.CHANGED)

internal data class EditPreview(
    val track: Track,
    val details: RecordingDetails?,
    val cover: CoverTarget? = null,
    val lyrics: LyricProof? = null,
) {
    fun check(current: Track?, recording: RecordingDetails?) {
        if (!track.sameContentAs(current) || details != recording) changedPreview()
    }
}

private class Recent<V>(private val limit: Int) : LinkedHashMap<String, V>(limit, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?) = size > limit
}

/**
 * Owned by a single open plugin page. Listing more songs must not replace an earlier review.
 * Only a random handle crosses the script boundary. Expired handles never select the latest row.
 */
internal class EditPreviews {
    private val reviews = Recent<EditPreview>(64)
    private val tracks = Recent<Track>(512)
    private val lyrics = Recent<LyricProof>(64)

    fun remember(value: EditPreview): String = UUID.randomUUID().toString().also { reviews[it] = value }

    fun find(handle: String, id: String): EditPreview? {
        if (handle.isEmpty()) return null // Older API 1.x plugins send proposals without a handle.
        return reviews[handle]?.takeIf { it.track.id == id } ?: changedPreview()
    }

    fun observe(track: Track) { tracks[track.id] = track }
    fun observe(id: String, baseline: LyricBaseline) { lyrics[id] = baseline.proof() }
    fun observed(id: String): Track? = tracks[id]
    fun observedLyrics(id: String): LyricProof? = lyrics[id]

    fun committed(id: String) {
        reviews.values.removeAll { it.track.id == id }
        tracks.remove(id)
        lyrics.remove(id)
    }
}

internal fun proposedTags(old: TrackTags, input: JsonObject): TrackTags {
    val clean = TrackTags(input.str("title"), input.str("artist"), input.str("album")).normalized()
    return TrackTags(clean.title.ifBlank { old.title }, clean.artist.ifBlank { old.artist }, clean.album.ifBlank { old.album })
}

internal fun changedTextFields(before: TrackTags, after: TrackTags) = buildSet {
    if (after.title != before.title) add("TITLE")
    if (after.artist != before.artist) add("ARTIST")
    if (after.album != before.album) add("ALBUM")
}
/** Never reparse a translated draft as two independent sets of timed or plain lyrics. */
internal fun translatedDraft(source: List<LyricLine>, values: JsonArray): List<LyricLine> {
    require(source.size in 1..5_000 && values.size == source.size) { "LINE_MISMATCH" }
    return source.mapIndexed { index, row ->
        val entry = values[index] as? JsonPrimitive
        require(entry != null && entry.isString) { "LINE_MISMATCH" }
        val text = entry.content.trim()
        require(text.length in 1..4_000 && text.none { it == '\n' || it == '\r' || it == '\u0000' }) { "LINE_MISMATCH" }
        val voices = row.vocals
        val changed = voices?.translated != null && voices.translated.text != text
        row.copy(translation = text, vocals = if (changed) voices.copy(translated = null) else voices)
    }
}
