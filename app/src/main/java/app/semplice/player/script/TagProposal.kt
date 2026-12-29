package app.semplice.player.script

import app.semplice.player.data.RecordingDetails
import app.semplice.player.library.EmbeddedMetadata
import app.semplice.player.library.MetadataOverride
import app.semplice.player.library.TrackTags
import app.semplice.player.library.pendingFields
import kotlinx.serialization.json.JsonObject

private val textKeys = mapOf("title" to "TITLE", "artist" to "ARTIST", "album" to "ALBUM")

// The database may contain a scanner fallback (e.g. a filename) or a local override.
// Only an explicit proposal or pending local edit is evidence the user wants a file tag.
internal fun proposedFileFields(previous: TrackTags, draft: TrackTags, local: MetadataOverride?,
    file: EmbeddedMetadata, input: JsonObject): Set<String> {
    val approved = textKeys.filterKeys { input.str(it).isNotBlank() }.values.toSet()
    return file.differs(draft, pendingFields(draft, previous, local).intersect(approved))
}

// Retain a full release date or a track total if the proposed year or number is already present.
internal fun EmbeddedMetadata.year() = first("DATE").trim().take(4).toIntOrNull()
internal fun EmbeddedMetadata.number() = first("TRACKNUMBER").substringBefore('/').trim().toIntOrNull()

internal fun pendingTagNames(tags: TrackTags, local: MetadataOverride?, details: RecordingDetails?,
    file: EmbeddedMetadata?): List<String> {
    val edited = pendingFields(tags, tags, local)
    val pending = file?.differs(tags, edited) ?: edited
    return buildList {
        textKeys.forEach { (name, field) -> if (field in pending) add(name) }
        if (details?.releaseYear != null && details.releaseYear != file?.year()) add("year")
        if (details?.trackNumber != null && details.trackNumber != file?.number()) add("trackNumber")
    }
}
