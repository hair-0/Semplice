package app.semplice.player.sources

import java.net.URI
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
data class SourceManifest(
    val schemaVersion: Int,
    val id: String,
    val name: String,
    val tracks: List<SourceTrack>,
)

@Serializable
data class SourceTrack(
    val id: String,
    val title: String,
    val downloadUrl: String,
    val mimeType: String,
    val artist: String? = null,
)

enum class ManifestError { INVALID_JSON, VERSION, SOURCE, TRACK, DUPLICATE, URL, AUDIO_TYPE, TOO_LARGE }

class SourceFormatException(val error: ManifestError) : IllegalArgumentException(error.name)

object SourceManifestParser {
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_TRACKS = 5000
    private val idPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(input: String): SourceManifest {
        if (input.toByteArray(Charsets.UTF_8).size > MAX_BYTES) fail(ManifestError.TOO_LARGE)
        val manifest = try {
            json.decodeFromString<SourceManifest>(input.removePrefix("\uFEFF"))
        } catch (_: SerializationException) {
            fail(ManifestError.INVALID_JSON)
        }
        if (manifest.schemaVersion != 1) fail(ManifestError.VERSION)
        if (!idPattern.matches(manifest.id) || manifest.name.isBlank() || manifest.name.length > 100) {
            fail(ManifestError.SOURCE)
        }
        if (manifest.tracks.size > MAX_TRACKS) fail(ManifestError.TOO_LARGE)
        val ids = hashSetOf<String>()
        val tracks = manifest.tracks.map { track ->
            if (!idPattern.matches(track.id) || track.title.isBlank() || track.title.length > 200 ||
                (track.artist?.length ?: 0) > 200
            ) fail(ManifestError.TRACK)
            if (!ids.add(track.id)) fail(ManifestError.DUPLICATE)
            val type = AudioType.resolve(track.mimeType) ?: fail(ManifestError.AUDIO_TYPE)
            track.copy(
                title = track.title.trim(),
                artist = track.artist?.trim()?.takeIf(String::isNotEmpty),
                downloadUrl = requireHttps(track.downloadUrl),
                mimeType = type.mime,
            )
        }
        return manifest.copy(name = manifest.name.trim(), tracks = tracks)
    }

    private fun fail(error: ManifestError): Nothing = throw SourceFormatException(error)
}

internal fun requireHttps(input: String): String {
    val value = input.trim()
    val uri = if (value.length <= 4096) runCatching { URI(value) }.getOrNull() else null
    if (uri == null || !uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank() ||
        uri.rawUserInfo != null || uri.rawFragment != null || uri.port == 0 || uri.port > 65535
    ) throw SourceFormatException(ManifestError.URL)
    return uri.toASCIIString()
}

enum class AudioType(val mime: String, val extension: String, private vararg val aliases: String) {
    MP3("audio/mpeg", "mp3", "audio/mp3", "audio/x-mp3"),
    FLAC("audio/flac", "flac", "audio/x-flac"),
    WEBM("audio/webm", "webm"),
    M4A("audio/mp4", "m4a", "audio/m4a", "audio/x-m4a"),
    AAC("audio/aac", "aac", "audio/aacp", "audio/x-aac"),
    WAV("audio/wav", "wav", "audio/x-wav", "audio/wave", "audio/vnd.wave"),
    OGG("audio/ogg", "ogg", "application/ogg", "audio/vorbis", "audio/x-ogg"),
    OPUS("audio/opus", "opus");

    fun matchesResponse(contentType: String?): Boolean {
        val type = normalized(contentType)
        if (type.isEmpty() || type == "application/octet-stream") return true
        val actual = resolve(type)
        return actual == this || (this in oggFamily && actual in oggFamily)
    }

    companion object {
        private val oggFamily = setOf(OGG, OPUS)
        private fun normalized(contentType: String?) =
            contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)

        fun resolve(contentType: String): AudioType? {
            val type = normalized(contentType)
            return entries.firstOrNull { it.mime == type || type in it.aliases }
        }
    }
}
