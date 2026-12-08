package app.semplice.player.ai

import app.semplice.player.library.Track
import java.text.Normalizer
import kotlin.math.abs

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

internal fun reliableMatch(track: Track, matches: List<MusicCandidate>): MusicCandidate? {
    val exact = matches.filter { recordingScore(track, it) >= 12 && key(lookupTitle(track)) == key(it.tags.title) }
    return exact.firstOrNull()?.takeIf { exact.map { key(it.tags.artist) to key(it.tags.album) }.distinct().size == 1 }
}
