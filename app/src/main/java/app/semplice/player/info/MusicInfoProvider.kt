package app.semplice.player.info

import app.semplice.player.BuildConfig
import app.semplice.player.ai.objectValue
import app.semplice.player.ai.objects
import app.semplice.player.ai.text
import app.semplice.player.plugins.consume
import java.io.IOException
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable internal data class InfoEntry(
    val uid: String, val name: String, val context: String = "", val artist: String = "",
    val date: String = "", val type: String = "", val edition: String = "", val collaboration: Boolean = false,
    val reissue: Boolean = false, val store: String = "", val aliases: List<String> = emptyList(),
) {
    val kind get() = if (uid.startsWith("artist:")) ARTIST else ALBUM
    val mb get() = uid.contains(":mb:") || uid.startsWith("album:release:")
    val id get() = uid.substringAfterLast(':')
}

@Serializable internal data class InfoPage(
    val item: InfoEntry? = null, val about: String = "", val official: String = "",
    val rows: List<InfoEntry> = emptyList(), val tracks: List<String> = emptyList(),
    val partial: Boolean = false, val wiki: String = "",
)

internal interface MusicInfoProvider {
    suspend fun search(kind: String, name: String, artist: String): InfoPage
    suspend fun details(item: InfoEntry): InfoPage
    suspend fun portrait(uid: String): PortraitBytes? = null
    suspend fun portraits(uid: String): List<PortraitBytes> = listOfNotNull(portrait(uid))
}

internal object BrainzGate {
    private val lock = Mutex()
    private var last = 0L
    suspend fun <T> request(call: suspend () -> T): T = lock.withLock {
        val now = System.nanoTime() / 1_000_000
        if (last != 0L) delay((1050 - (now - last)).coerceAtLeast(0))
        last = System.nanoTime() / 1_000_000
        call()
    }
}

internal val brainzId = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)
internal val musicId = Regex("(?:(?:artist|album):(?:mb|local)|album:release):[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}|(artist|album):apple:[A-Z]{2}:[1-9][0-9]{0,18}")

internal fun InfoEntry.sourceUrl(): String = when {
    !musicId.matches(uid) || uid.contains(":local:") -> ""
    uid.startsWith("album:release:") -> "https://musicbrainz.org/release/$id"
    mb -> "https://musicbrainz.org/" + (if (kind == ARTIST) "artist/" else "release-group/") + id
    else -> "https://music.apple.com/" + uid.split(':')[2].lowercase(Locale.ROOT) +
        (if (kind == ARTIST) "/artist/" else "/album/") + id
}

private fun JsonObject.sub(key: String) = this[key].objectValue() ?: JsonObject(emptyMap())
internal fun wikidataPortrait(wiki: JsonObject): String? = portraitFiles(wiki).firstOrNull()
private fun portraitFiles(wiki: JsonObject): List<String> = wiki.sub("claims")["P18"].objects()
    .filter { it.text("rank") != "deprecated" }.sortedByDescending { it.text("rank") == "preferred" }
    .mapNotNull { claim ->
        val snap = claim.sub("mainsnak")
        snap.sub("datavalue").text("value").takeIf {
            snap.text("datatype") == "commonsMedia" && it.length in 1..220 &&
                it.none { ch -> ch in "|/#" || ch.isISOControl() }
        }
    }
private fun JsonObject.aliases() = this["aliases"].objects().map { it.text("name").trim().take(200) }
    .filter(String::isNotEmpty).distinct().take(80)
private fun JsonObject.credits() = this["artist-credit"].objects().joinToString("") {
    it.text("name").ifBlank { it.sub("artist").text("name") } + it.text("joinphrase")
}.trim().take(400)
private fun JsonObject.related(type: String) = this["relations"].objects().firstOrNull { it.text("type") == type }
    ?.sub("url")?.text("resource")?.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty()
    }?.toString().orEmpty()

internal fun musicSearchRows(json: JsonObject, kind: String): List<InfoEntry> {
    val artist = kind == ARTIST
    return json[if (artist) "artists" else "release-groups"].objects().mapNotNull { row ->
        val id = row.text("id").takeIf(brainzId::matches) ?: return@mapNotNull null
        val title = row.text(if (artist) "name" else "title").trim().take(300).ifEmpty { return@mapNotNull null }
        InfoEntry((if (artist) "artist:mb:" else "album:mb:") + id, title,
            listOf(row.text("disambiguation"), row.text("type"), row.text("country"), row.sub("life-span").text("begin"))
                .filter(String::isNotBlank).joinToString(" · ").take(300),
            row.credits(), row.text("first-release-date"), row.text("primary-type"), aliases = row.aliases())
    }
}

internal fun musicReleases(
    rows: List<JsonObject>, artistId: String, firstDates: Map<String,String> = emptyMap(),
): List<InfoEntry> =
    rows.mapNotNull { row ->
        val group = row.sub("release-group")
        val id = group.text("id").takeIf(brainzId::matches) ?: return@mapNotNull null
        val release = row.text("id").takeIf(brainzId::matches) ?: return@mapNotNull null
        val title = row.text("title").trim().take(300).ifBlank { return@mapNotNull null }
        val credits = row["artist-credit"].objects()
        if (credits.isNotEmpty() && credits.none { it.sub("artist").text("id") == artistId }) return@mapNotNull null
        val date = row.text("date")
        val first = group.text("first-release-date").ifBlank { firstDates[id].orEmpty() }
        val reissue = first.length >= 4 && date.length >= 4 && date.take(4) > first.take(4)
        val type = group.text("primary-type")
        val collaboration = credits.size > 1
        if (!collaboration && !reissue && type.isNotBlank() && type !in setOf("Album","Single","EP"))
            return@mapNotNull null
        val context = listOf(row.text("country"),row.text("disambiguation")).filter(String::isNotBlank).joinToString(" · ")
        InfoEntry("album:mb:$id", title, context.take(300), row.credits(), date,
            type, release, collaboration, reissue)
    }.sortedByDescending { it.date }.distinctBy { it.uid to it.date.take(4) }

internal fun albumTracks(record: JsonObject): List<String> =
    record["media"].objects().flatMapIndexed { disc, medium ->
        medium["tracks"].objects().mapIndexedNotNull { i, track ->
            val audio = track.sub("recording")
            val name = track.text("title").ifBlank { audio.text("title") }.ifBlank { return@mapIndexedNotNull null }
            val by = track.credits().ifBlank { audio.credits() }
            val index = track.text("number").ifBlank { (i+1).toString() }
            val prefix = if (record["media"].objects().size > 1) (disc+1).toString() + "." else ""
            prefix + index + "  " + name.take(500) + (if (by.isBlank()) "" else " · $by")
        }
    }

/** Fixed public endpoints only. External links are shown to the user, never fetched as an API. */
internal class PublicMusicInfo(private val client: OkHttpClient = OkHttpClient(), private val allowed: suspend () -> Boolean) : MusicInfoProvider {
    private val http = client.newBuilder().callTimeout(14, TimeUnit.SECONDS).retryOnConnectionFailure(false)
        .followRedirects(false).followSslRedirects(false).build()
    private class Busy(val seconds: Long) : IOException("Busy")
    private suspend fun get(url: String, vararg params: Pair<String,String>): JsonObject {
        currentCoroutineContext().ensureActive()
        if (!allowed()) throw CancellationException("Offline")
        val target = url.toHttpUrl().newBuilder().apply { params.forEach { (key,v) -> addQueryParameter(key, v) } }.build()
        return http.consume(Request.Builder().url(target).header("Accept", "application/json")
            .header("User-Agent", "Semplice/" + BuildConfig.VERSION_NAME + " (https://github.com/hair-0/Semplice)").build()) {
            if (it.code == 503) {
                val seconds = it.header("Retry-After")?.let { value -> value.toLongOrNull() ?: Long.MAX_VALUE } ?: 2L
                throw Busy(seconds)
            }
            if (!it.isSuccessful || it.body.source().request(4_194_305L)) throw IOException("Catalogue unavailable")
            Json.parseToJsonElement(it.body.string()).objectValue() ?: throw IOException("Malformed catalogue")
        }
    }
    private suspend fun mb(path: String, vararg params: Pair<String,String>): JsonObject {
        suspend fun request() = BrainzGate.request {
            get("https://musicbrainz.org/ws/2/$path", "fmt" to "json", *params)
        }
        return try { request() } catch (busy: Busy) {
            if (busy.seconds !in 0L..5L) throw busy
            delay(busy.seconds * 1000)
            request() // One retry for server overload. Consent is checked again after the delay.
        }
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try { block() }
        catch (c: CancellationException) { throw c } catch (_: Exception) { null }

    override suspend fun search(kind: String, name: String, artist: String) = coroutineScope {
        val isArtist = kind == ARTIST
        fun quoted(value: String) = "\"" + value.take(200).replace("\\","\\\\").replace("\"","\\\"") + "\""
        val market = when {
            (name + artist).any { it in 'ぁ'..'ヿ' } -> "JP"
            (name + artist).any { it in '㐀'..'鿿' } -> "HK"
            else -> "US"
        }
        val apple = async { optional {
            val term = if (isArtist) name else "$artist $name"
            get("https://itunes.apple.com/search", "term" to term.take(400), "country" to market, "media" to "music",
                "entity" to if (isArtist) "musicArtist" else "album", "limit" to "8")["results"].objects()
                .mapNotNull { appleRow(it, market, isArtist) }
        } }
        val brainz = optional {
            val field = if (isArtist) "artist" else "release-group"
            val query = if (isArtist) "(artist:" + quoted(name) + " OR alias:" + quoted(name) + ")"
                else "releasegroup:" + quoted(name) + (if (artist.isBlank()) "" else " AND artist:" + quoted(artist))
            musicSearchRows(mb(field, "query" to query, "limit" to "10"), kind)
        }
        val other = apple.await()
        if (brainz == null && other == null) throw IOException("No catalogues")
        InfoPage(rows = (brainz.orEmpty()+other.orEmpty()).distinctBy { it.uid }, partial = brainz == null || other == null)
    }

    override suspend fun portrait(uid: String) = lookupPictures(uid, 1).firstOrNull()
    override suspend fun portraits(uid: String) = lookupPictures(uid, 3)
    private suspend fun lookupPictures(uid: String, limit: Int): List<PortraitBytes> {
        if (!uid.startsWith("artist:mb:") || !musicId.matches(uid)) return emptyList()
        val data = mb("artist/" + uid.substringAfterLast(':'), "inc" to "url-rels")
        val id = data.related("wikidata").substringAfterLast('/').takeIf { it.matches(Regex("Q[1-9][0-9]*")) } ?: return emptyList()
        // A full artist entity can contain thousands of unrelated statements and localizations.
        val wiki = get("https://www.wikidata.org/w/api.php", "action" to "wbgetclaims", "format" to "json",
            "entity" to id, "property" to "P18")
        return portraitFiles(wiki).distinct().take(limit).mapNotNull { file -> optional { commonsPhoto(file) } }
    }

    private suspend fun commonsPhoto(filename: String): PortraitBytes? {
        val reply = get("https://commons.wikimedia.org/w/api.php", "action" to "query", "format" to "json",
            "formatversion" to "2", "titles" to "File:$filename", "prop" to "imageinfo", "iiprop" to "url|extmetadata",
            "iiurlwidth" to "500", "iiextmetadatafilter" to "Artist|LicenseShortName")
        val file = reply.sub("query")["pages"].objects().singleOrNull() ?: return null
        val image = file["imageinfo"].objects().firstOrNull() ?: return null
        val source = image.text("descriptionurl").toHttpUrlOrNull()?.takeIf { it.isHttps && it.host == "commons.wikimedia.org" }
            ?: return null
        val thumb = image.text("thumburl").ifBlank { image.text("url") }.toHttpUrlOrNull()
            ?.takeIf { it.isHttps && it.port == 443 && it.host == "upload.wikimedia.org" && it.encodedPath.startsWith("/wikipedia/commons/") }
            ?: return null
        val fields = image.sub("extmetadata")
        val author = android.text.Html.fromHtml(fields.sub("Artist").text("value").take(4096),
            android.text.Html.FROM_HTML_MODE_COMPACT).toString().trim().take(256)
        val license = fields.sub("LicenseShortName").text("value").take(80)
        if (license.isBlank()) return null
        if (!allowed()) throw CancellationException("Offline")
        val bytes = http.consume(Request.Builder().url(thumb)
            .header("User-Agent", "Semplice/" + BuildConfig.VERSION_NAME + " (https://github.com/hair-0/Semplice)").build()) {
            if (!it.isSuccessful || it.body.contentType()?.type != "image" || it.body.source().request(1_048_577))
                throw IOException("Portrait unavailable")
            it.body.bytes()
        }
        return PortraitBytes(bytes, PhotoCredit(author, license, source.toString()))
    }

    override suspend fun details(item: InfoEntry): InfoPage {
        require(musicId.matches(item.uid) && !item.uid.contains(":local:"))
        if (!item.mb) return appleDetails(item)
        if (item.kind == ALBUM) return album(item)
        val data = mb("artist/" + item.id, "inc" to "aliases+url-rels+genres")
        val wikiId = data.related("wikidata").substringAfterLast('/').takeIf { it.matches(Regex("Q[1-9][0-9]*")) }
        val wiki = wikiId?.let { id -> optional {
            get("https://www.wikidata.org/wiki/Special:EntityData/$id.json").sub("entities").sub(id)
        } }
        val languages = listOf(Locale.getDefault().language, "zh", "ja", "en").distinct()
        val extra = languages.flatMap { lang ->
            listOfNotNull(wiki?.sub("labels")?.sub(lang)?.text("value")) +
                wiki?.sub("aliases")?.get(lang).objects().map { it.text("value") }
        }.filter(String::isNotBlank)
        val desc = languages.firstNotNullOfOrNull { lang -> wiki?.sub("descriptions")?.sub(lang)?.text("value")?.takeIf(String::isNotBlank) }
        val details = listOfNotNull(desc, data.text("disambiguation"), data.text("type"), data.sub("area").text("name"),
            data.sub("life-span").text("begin"), data["genres"].objects().take(5).joinToString(" · ") { it.text("name") })
            .filter(String::isNotBlank).distinct().joinToString(" · ")
        val end = LocalDate.now()
        val query = "arid:" + item.id + " AND status:official AND date:[" + end.minusYears(3) + " TO " + end + "]"
        var incomplete = false
        val rows = mutableListOf<JsonObject>()
        for (page in 0 until 3) {
            val response = optional { mb("release","query" to query, "limit" to "100", "offset" to (page*100).toString()) }
            if (response == null) { incomplete = true; break }
            val found = response["releases"].objects()
            rows += found
            if (found.size < 100 || rows.size >= (response.text("count").toIntOrNull() ?: Int.MAX_VALUE)) break
            if (page == 2) incomplete = true
        }
        // The search index omits first-release-date. Browse the same artist in batches rather
        // than issuing one lookup per album. A later issue may also be a regional release.
        val dates = mutableMapOf<String,String>()
        val missing = rows.mapNotNull { row ->
            val group = row.sub("release-group")
            group.text("id").takeIf { brainzId.matches(it) && group.text("first-release-date").isBlank() }
        }.toMutableSet()
        for (page in 0 until 3) {
            if (missing.isEmpty()) break
            val response = optional {
                mb("release-group", "artist" to item.id, "type" to "album|single|ep",
                    "release-group-status" to "website-default", "limit" to "100", "offset" to (page * 100).toString())
            }
            if (response == null) { incomplete = true; break }
            val groups = response["release-groups"].objects()
            for (group in groups) {
                val id = group.text("id")
                if (missing.remove(id)) dates[id] = group.text("first-release-date")
            }
            if (groups.size < 100 || (page + 1) * 100 >= (response.text("release-group-count").toIntOrNull() ?: Int.MAX_VALUE)) break
            if (page == 2 && missing.isNotEmpty()) incomplete = true
        }
        return InfoPage(item.copy(name = data.text("name").ifBlank { item.name },
            aliases = (data.aliases() + extra + item.aliases).distinct().take(80)),
            details, data.related("official homepage"), musicReleases(rows, item.id, dates),
            partial = incomplete, wiki = if (wiki != null) "https://www.wikidata.org/wiki/$wikiId" else "")
    }

    private suspend fun album(item: InfoEntry): InfoPage {
        suspend fun record(id: String) = mb("release/$id","inc" to "recordings+artist-credits+release-groups+labels")
        val seed = if (item.uid.startsWith("album:release:")) record(item.id) else null
        val groupId = seed?.sub("release-group")?.text("id")?.takeIf(brainzId::matches)
            ?: if (seed == null) item.id else throw IOException("Missing release group")
        val group = mb("release-group/$groupId","inc" to "artist-credits+aliases+releases")
        val editions = group["releases"].objects().mapNotNull { row ->
            val id = row.text("id").takeIf(brainzId::matches) ?: return@mapNotNull null
            item.copy(uid = "album:mb:$groupId", name = row.text("title").ifBlank { item.name }, artist = group.credits(),
                context = row.text("country"), date = row.text("date"), edition = id,
                reissue = group.text("first-release-date").length >= 4 && row.text("date").take(4) > group.text("first-release-date").take(4))
        }.sortedBy { it.date }
        val selected = seed?.let { item.id } ?: item.edition.takeIf(brainzId::matches) ?: editions.firstOrNull()?.edition
        val record = seed ?: selected?.let { id -> optional { record(id) } }
            ?.takeIf { it.sub("release-group").text("id") == groupId }
        val meta = record?.let { r ->
            listOf(r.text("date"), r.text("country"),r["label-info"].objects().firstOrNull()?.sub("label")?.text("name").orEmpty())
                .filter(String::isNotBlank).joinToString(" · ")
        }
        val name = group.text("title").ifBlank { item.name }
        return InfoPage(item.copy(name = name, artist = group.credits(), aliases = group.aliases(),
            date = group.text("first-release-date"), type = group.text("primary-type"), edition = selected.orEmpty()),
            about = listOfNotNull(group.text("disambiguation"), meta).filter(String::isNotBlank).joinToString(" · "),
            rows = editions, tracks = record?.let(::albumTracks).orEmpty(), partial = record == null)
    }

    private fun appleRow(row: JsonObject, market: String, artist: Boolean): InfoEntry? {
        val key = row.text(if (artist) "artistId" else "collectionId").toLongOrNull()?.takeIf { it > 0 } ?: return null
        val name = row.text(if (artist) "artistName" else "collectionName").take(300).ifBlank { return null }
        return InfoEntry((if (artist) "artist" else "album") + ":apple:$market:$key", name, row.text("primaryGenreName"),
            if (artist) "" else row.text("artistName"), row.text("releaseDate").take(10),
            if (!artist && row.text("trackCount") == "1") "Single" else "", store = market)
    }
    private suspend fun appleDetails(item: InfoEntry): InfoPage {
        val artist = item.kind == ARTIST
        val market = item.uid.split(':')[2]
        val rows = get("https://itunes.apple.com/lookup", "id" to item.id, "country" to market,
            "entity" to if (artist) "album" else "song", "limit" to "200", "sort" to "recent")["results"].objects()
        val main = rows.firstOrNull()?.let { appleRow(it, market, artist) }?.takeIf { it.uid == item.uid }
            ?: throw IOException("Missing item")
        val children = rows.drop(1)
        return if (artist) InfoPage(main, main.context, rows = children.mapNotNull { appleRow(it, market,false) }
            .distinctBy { it.uid }.sortedByDescending { it.date }, partial = children.size >= 200)
        else InfoPage(main, main.context, tracks = children.mapNotNull { row ->
            if (row.text("collectionId") != item.id || row.text("trackName").isBlank()) null
            else row.text("trackNumber") + "  " + row.text("trackName") + " · " + row.text("artistName")
        }, partial = children.size < (rows.first().text("trackCount").toIntOrNull() ?: 0))
    }
}
