package app.semplice.player.ai

import app.semplice.player.library.Track
import java.text.Normalizer
import kotlin.math.abs
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val audioSuffix = Regex("""\.(?:mp3|m4a|flac|wav|aac|opus|ogg)$""", RegexOption.IGNORE_CASE)
private val trackPrefix = Regex("""^\s*(?:\d{1,3}[.、_-]\s*|\d{1,3}\s+-\s+|\d{1,2}\s+(?=.+? - ))""")
private val qualitySuffix = Regex("""(?i)\s*[\[(【](?:FLAC|MP3|HQ|SQ|无损|Hi-Res|Official (?:Audio|Video))[\])】]\s*""")
private val edition = Regex("""(?i)\b(live|remix|remaster(?:ed)?|cover|instrumental|karaoke|acoustic)\b|现场|現場|翻唱|伴奏""")

internal fun lookupTitle(track: Track): String {
    val clean = track.title.replace(audioSuffix, "").replace(trackPrefix, "").replace(qualitySuffix, "").trim()
    val suffix = clean.substringAfter(" - ", "")
    val namedArtist = track.artist.isBlank() || track.artist.equals("<unknown>", true) ||
        key(clean.substringBefore(" - ")) == key(track.artist)
    return (if (namedArtist && suffix.isNotBlank() && !edition.containsMatchIn(suffix)) suffix else clean)
        .ifBlank { track.title }.take(250)
}

internal fun lookupArtist(track: Track): String = track.artist.takeUnless {
    it.isBlank() || it.equals("<unknown>", true) || it.equals("Unknown Artist", true)
}.orEmpty().ifBlank { track.title.replace(trackPrefix, "").substringBefore(" - ", "").trim() }.take(250)

private fun key(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
    .lowercase(java.util.Locale.ROOT).filter(Char::isLetterOrDigit)

internal fun recordingScore(track: Track, item: MusicCandidate): Int {
    val title = lookupTitle(track)
    val artist = lookupArtist(track)
    if (edition.findAll(title).map { it.value.lowercase() }.toSet() !=
        edition.findAll(item.tags.title + " " + item.version + " " + item.tags.album).map { it.value.lowercase() }.toSet()) return 0
    var score = if (key(title) == key(item.tags.title)) 5 else 0
    if (artist.isNotBlank() && key(artist) == key(item.tags.artist)) score += 4
    if (track.durationMs > 0 && item.duration > 0) {
        val delta = abs(track.durationMs - item.duration)
        if (delta <= 3000) score += 3 else if (delta > 10000) score -= 5
    }
    if (track.album.isNotBlank() && key(track.album) == key(item.tags.album)) score += 2
    return score
}

internal fun MusicCandidate.sources(): Set<String> =
    evidenceHosts + listOfNotNull(source.toHttpUrlOrNull()?.host?.removePrefix("www."))

internal fun reliableMatch(track: Track, matches: List<MusicCandidate>): MusicCandidate? {
    val title = key(lookupTitle(track))
    val ranked = matches.filter { key(it.tags.title) == title }
        .groupBy { key(it.tags.artist) to key(it.tags.album) }
        .map { (_, rows) ->
            val best = rows.maxBy { recordingScore(track, it) }
            val corroborated = rows.filter { it.duration > 0 && abs(track.durationMs - it.duration) <= 3000 && recordingScore(track, it) >= 8 }
                .flatMapTo(mutableSetOf()) { it.sources() }.size >= 2
            Triple(best, recordingScore(track, best), corroborated)
        }.sortedByDescending { it.second }
    val best = ranked.firstOrNull() ?: return null
    val artist = key(lookupArtist(track))
    if (artist.isNotEmpty() && artist != key(best.first.tags.artist)) return null
    if (track.album.isNotBlank() && key(track.album) != key(best.first.tags.album)) return null
    val tied = matches.filter {
        key(it.tags.title) == title && key(it.tags.album) == key(best.first.tags.album) &&
            key(it.tags.artist) == key(best.first.tags.artist) && recordingScore(track, it) >= best.second - 1
    }
    if (conflictingEditions(tied)) return null
    val sufficient = best.second >= 12 || (best.second >= 8 && best.third &&
        track.durationMs > 0 && best.first.duration > 0 && abs(track.durationMs - best.first.duration) <= 3000)
    return best.first.takeIf { sufficient && (ranked.getOrNull(1)?.second ?: 0) < best.second - 1 }
}

/** Never collapse distinct releases just because artist, duration and display tags happen to match. */
internal val MusicCandidate.editionKey: String
    get() = if (releaseId != null && recordingId != null)
        listOf(source.toHttpUrlOrNull()?.host ?: source, releaseId, recordingId,
            trackNumber, year, version, region).joinToString("\u001f")
    else listOf(source, releaseId, recordingId, version, year, trackNumber, region,
        (change as? AiChange.Cover)?.release).joinToString("\u001f")

internal fun rankedEditions(track: Track, choices: List<MusicCandidate>): List<MusicCandidate> =
    choices.sortedByDescending { recordingScore(track, it) }.distinctBy { it.editionKey }.take(32)

internal fun MusicCandidate.preserveMissingTags(track: Track): MusicCandidate {
    val edit = change as? AiChange.Metadata ?: return this
    // Keep the source evidence unchanged so blank artist / album names cannot increase the match score.
    return copy(change = edit.copy(tags = edit.tags.copy(
        title = edit.tags.title.ifBlank { track.title },
        artist = edit.tags.artist.ifBlank { track.artist },
        album = edit.tags.album.ifBlank { track.album })))
}

private fun conflictingEditions(rows: List<MusicCandidate>): Boolean {
    if (rows.size < 2) return false
    // External catalogue IDs are comparable only within the issuing catalogue.
    if (rows.groupBy { it.source.toHttpUrlOrNull()?.host }.values.any { sameOrigin ->
            sameOrigin.mapNotNull { it.releaseId }.distinct().size > 1 ||
                sameOrigin.mapNotNull { it.recordingId }.distinct().size > 1
        }) return true
    return rows.mapNotNull { it.year }.distinct().size > 1 ||
        rows.mapNotNull { it.trackNumber }.distinct().size > 1 ||
        rows.map { key(it.version) }.distinct().size > 1 ||
        rows.mapNotNull { it.region.ifBlank { null } }.distinct().size > 1 ||
        rows.mapNotNull { (it.change as? AiChange.Cover)?.release }.distinct().size > 1
}
