package app.semplice.player.ai

import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.playback.parseLyrics
import app.semplice.player.plugins.consume
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

internal enum class AiTask { LYRICS, COVER, METADATA }

internal sealed interface AiChange {
    data class Lyrics(val text: String) : AiChange
    data class Cover(val release: String) : AiChange
    data class Metadata(val tags: TrackTags, val releaseYear: Int? = null, val trackNumber: Int? = null) : AiChange
}
internal data class MusicCandidate(val tags: TrackTags, val duration: Long, val source: String,
    val change: AiChange, val version: String = "", val evidenceHosts: Set<String> = emptySet())

internal interface MusicLookup {
    suspend fun candidates(track: Track, task: AiTask): List<MusicCandidate>
    suspend fun cover(release: String): ByteArray
}

private val uuid = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

internal class PublicMusicLookup(client: OkHttpClient = OkHttpClient()) : MusicLookup {
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(20, TimeUnit.SECONDS).build()
    private val brainz = Mutex()
    private var brainzRequestAt = 0L

    override suspend fun candidates(track: Track, task: AiTask): List<MusicCandidate> = when (task) {
        AiTask.LYRICS -> lyrics(track)
        AiTask.METADATA, AiTask.COVER -> catalog(track, task)
    }

    private suspend fun catalog(track: Track, task: AiTask): List<MusicCandidate> = coroutineScope {
        val title = lookupTitle(track)
        val artist = lookupArtist(track)
        val term = listOf(artist, title).filter(String::isNotBlank).joinToString(" ")
        val chinese = term.any { it.code in 0x3400..0x9fff }
        val country = if (term.any { it.code in 0x3040..0x30ff }) "JP" else if (chinese) "HK" else "US"
        val collect: suspend (suspend () -> List<MusicCandidate>) -> Result<List<MusicCandidate>> = { query ->
            try { Result.success(query()) } catch (e: CancellationException) { throw e }
            catch (e: IOException) { Result.failure(e) }
        }
        val apple = async { collect {
            apple(term, country, task).ifEmpty { apple(title, if (country == "HK") "CN" else "GB", task) }
        } }
        val mb = async { collect {
            musicbrainz(track.copy(title = title, artist = artist)).mapNotNull { row ->
                if (task == AiTask.METADATA) row.item
                else row.release?.let { row.item.copy(source = "https://coverartarchive.org/release/$it", change = AiChange.Cover(it)) }
            }
        } }
        val results = mutableListOf(apple.await(), mb.await())
        if (reliableMatch(track, results.flatMap { it.getOrNull().orEmpty() }) == null) {
            results.add(collect { deezer(term, task) })
        }
        if (results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
        results.flatMap { it.getOrNull().orEmpty() }.sortedByDescending { recordingScore(track, it) }
            .groupBy { Triple(it.tags, it.duration / 1000, it.version) }
            .values.take(16).map { rows -> rows.first().copy(evidenceHosts = rows.flatMapTo(mutableSetOf()) { it.sources() }) }
    }

    private suspend fun deezer(term: String, task: AiTask): List<MusicCandidate> {
        val endpoint = "https://api.deezer.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", term).addQueryParameter("limit", "16").build()
        return json(endpoint).objectValue()?.get("data").objects().mapNotNull { row ->
            val id = row.text("id").toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            val album = row["album"].objectValue() ?: return@mapNotNull null
            val tags = TrackTags(row.text("title"), row["artist"].objectValue()?.text("name").orEmpty(), album.text("title"))
            if (tags.title.isBlank()) return@mapNotNull null
            val change = if (task == AiTask.METADATA) AiChange.Metadata(tags) else {
                val art = album.text("cover_big").takeIf(::catalogArt) ?: return@mapNotNull null
                AiChange.Cover(art)
            }
            MusicCandidate(tags, (row.text("duration").toLongOrNull() ?: 0) * 1000, "https://www.deezer.com/track/$id", change)
        }
    }

    private suspend fun apple(term: String, country: String, task: AiTask): List<MusicCandidate> {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder().addQueryParameter("term", term)
            .addQueryParameter("entity", "song").addQueryParameter("country", country)
            .addQueryParameter("limit", "20").build()
        return json(url).objectValue()?.get("results").objects().mapNotNull { row ->
            val tags = TrackTags(row.text("trackName"), row.text("artistName"), row.text("collectionName"))
            val source = row.text("trackViewUrl")
            if (tags.title.isBlank() || !source.startsWith("https://music.apple.com/")) return@mapNotNull null
            val change = if (task == AiTask.METADATA) AiChange.Metadata(tags,
                row.text("releaseDate").take(4).toIntOrNull(), row.text("trackNumber").toIntOrNull()) else {
                val art = row.text("artworkUrl100").replace("100x100bb", "600x600bb")
                if (!catalogArt(art)) return@mapNotNull null
                AiChange.Cover(art)
            }
            MusicCandidate(tags, row.text("trackTimeMillis").toLongOrNull() ?: 0, source, change)
        }
    }

    private fun catalogArt(value: String): Boolean {
        val url = runCatching { value.toHttpUrl() }.getOrNull() ?: return false
        return url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() && (url.host.endsWith(".mzstatic.com") || url.host == "cdn-images.dzcdn.net" || url.host.endsWith(".dzcdn.net"))
    }

    private suspend fun lyrics(track: Track): List<MusicCandidate> {
        val endpoint = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", track.title)
            .apply { if (track.artist.isNotBlank()) addQueryParameter("artist_name", track.artist) }.build()
        return (json(endpoint) ?: return emptyList()).objects().take(12).mapNotNull { row ->
            val id = row.text("id").toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            val title = row.text("trackName").take(250)
            val lyrics = row.text("syncedLyrics").ifBlank { row.text("plainLyrics") }
            if (title.isBlank() || lyrics.length > 170_000 || parseLyrics(lyrics).isEmpty()) return@mapNotNull null
            MusicCandidate(TrackTags(title, row.text("artistName").take(250), row.text("albumName").take(250)),
                (row.text("duration").toDoubleOrNull()?.times(1000)?.toLong() ?: 0L).coerceAtLeast(0),
                "https://lrclib.net/api/get/$id", AiChange.Lyrics(lyrics))
        }
    }

    private data class Release(val item: MusicCandidate, val release: String?)

    private suspend fun musicbrainz(track: Track): List<Release> {
        val response = brainz.withLock {
            val now = System.nanoTime() / 1_000_000
            if (brainzRequestAt > 0 && now - brainzRequestAt < 1050) delay(1050L - (now - brainzRequestAt))
            brainzRequestAt = System.nanoTime() / 1_000_000
            val title = lookupTitle(track).take(250).replace("\\", "\\\\").replace("\"", "\\\"")
            val artist = lookupArtist(track).replace('"', ' ')
            val query = if (artist.isEmpty()) "recording:\"$title\"" else "recording:\"$title\" AND artist:\"$artist\""
            json("https://musicbrainz.org/ws/2/recording".toHttpUrl().newBuilder()
                .addQueryParameter("query", query).addQueryParameter("fmt", "json")
                .addQueryParameter("limit", "8").build())
        }
        return response.objectValue()?.get("recordings").objects().flatMap { recording ->
            val id = recording.text("id").takeIf(uuid::matches) ?: return@flatMap emptyList()
            val title = recording.text("title").take(250).takeIf(String::isNotBlank) ?: return@flatMap emptyList()
            val names = recording["artist-credit"].objects().joinToString("") {
                it.text("name").ifBlank { it["artist"].objectValue()?.text("name").orEmpty() } + it.text("joinphrase")
            }.trim().take(250)
            val duration = recording.text("length").toLongOrNull()?.coerceAtLeast(0) ?: 0L
            val releases = recording["releases"].objects().take(3).ifEmpty { listOf(JsonObject(emptyMap())) }
            releases.map { release ->
                val album = release.text("title").take(250)
                val releaseId = release.text("id").takeIf(uuid::matches)
                val tags = TrackTags(title, names, album)
                val year = release.text("date").take(4).toIntOrNull()?.takeIf { it in 1000..9999 }
                val trackNumber = release["media"].objects().flatMap { it["tracks"].objects() }.firstOrNull {
                    it["recording"].objectValue()?.text("id") == id
                }?.text("position")?.toIntOrNull()?.takeIf { it > 0 }
                val page = if (releaseId != null) "https://musicbrainz.org/release/$releaseId"
                    else "https://musicbrainz.org/recording/$id"
                val variant = listOf(recording.text("disambiguation"), release.text("disambiguation"))
                    .filter(String::isNotBlank).joinToString(" / ").take(250)
                Release(MusicCandidate(tags, duration, page, AiChange.Metadata(tags, year, trackNumber), variant), releaseId)
            }
        }.take(20)
    }

    private suspend fun hasFront(release: String): Boolean =
        json("https://coverartarchive.org/release/$release".toHttpUrl()).objectValue()?.get("images").objects()
            .any { it.text("front") == "true" && it.text("approved") != "false" }

    override suspend fun cover(release: String): ByteArray {
        if (catalogArt(release)) return get(release.toHttpUrl(), 4_194_304L, "image/*") ?: throw AiFailure(AiIssue.SOURCE)
        if (!uuid.matches(release)) throw AiFailure(AiIssue.PROTOCOL)
        return get("https://coverartarchive.org/release/$release/front-500".toHttpUrl(),
            maxBytes = 4_194_304L, accept = "image/*") ?: throw AiFailure(AiIssue.SOURCE)
    }

    private suspend fun json(url: HttpUrl): JsonElement? {
        val bytes = get(url, 3_145_728L, "application/json") ?: return null
        return runCatching { Json.parseToJsonElement(bytes.decodeToString()) }.getOrElse { throw AiFailure(AiIssue.SOURCE) }
    }

    private data class Fetch(val bytes: ByteArray? = null, val redirect: HttpUrl? = null)
    private suspend fun get(url: HttpUrl, maxBytes: Long, accept: String): ByteArray? {
        var current = url
        repeat(5) {
            val request = Request.Builder().url(current).header("Accept", accept)
                .header("User-Agent", "Semplice/0.1 (https://github.com/hair-0/Semplice)").build()
            val response = try {
                http.consume(request) {
                    when (it.code) {
                        404 -> Fetch()
                        429, 503 -> throw AiFailure(AiIssue.RATE_LIMIT)
                        301, 302, 303, 307, 308 -> {
                            val next = it.header("Location")?.let(current::resolve) ?: throw AiFailure(AiIssue.SOURCE)
                            // The archive's published redirects may be written as http. Only connect over TLS.
                            val allowed = next.host == "coverartarchive.org" || next.host == "archive.org" ||
                                next.host.endsWith(".archive.org")
                            if (!allowed || url.host != "coverartarchive.org" || next.username.isNotEmpty() ||
                                next.password.isNotEmpty()) throw AiFailure(AiIssue.SOURCE)
                            Fetch(redirect = next.newBuilder().scheme("https").port(443).build())
                        }
                        in 200..299 -> {
                            val source = it.body.source()
                            if (source.request(maxBytes + 1)) throw AiFailure(AiIssue.SOURCE)
                            if (accept.startsWith("image/") && it.body.contentType()?.type != "image") {
                                throw AiFailure(AiIssue.SOURCE)
                            }
                            Fetch(bytes = source.readByteArray())
                        }
                        else -> throw AiFailure(AiIssue.SOURCE)
                    }
                }
            } catch (e: AiFailure) {
                throw e
            } catch (_: IOException) {
                throw AiFailure(AiIssue.SOURCE)
            }
            current = response.redirect ?: return response.bytes
        }
        throw AiFailure(AiIssue.SOURCE)
    }
}
