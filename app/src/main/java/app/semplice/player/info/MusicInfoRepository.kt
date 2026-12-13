package app.semplice.player.info

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.data.SettingsRepository
import app.semplice.player.library.Track
import app.semplice.player.library.searchScript
import com.kyant.taglib.TagLib
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal fun hashInfo(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).toHexString()

internal data class InfoSignature(val id: String, val title: String, val artist: String, val album: String, val durationMs: Long) {
    fun signature() = hashInfo(listOf(title, artist, album, durationMs.toString()).joinToString("\u0000"))
}

// Only user decisions are portable. Never export the audio URI, lookup history, network grant or downloaded profiles.
@Serializable internal data class InfoBackup(val entities: List<InfoEntity>, val decisions: List<InfoLink>) {
    fun validate() {
        val names = entities.associateBy { it.uid }
        require(names.size == entities.size)
        entities.forEach {
            require(musicId.matches(it.uid) && it.kind == it.uid.substringBefore(':').uppercase() &&
                it.display.isNotBlank() && it.display.length <= 500 && it.aliases.length <= 12000)
        }
        val key = Regex("pending:[0-9a-f]{64}:[0-9a-f]{64}")
        require(decisions.distinctBy { it.kind to it.trackId }.size == decisions.size)
        decisions.forEach {
            require(it.manual && key.matches(it.trackId) && names[it.uid]?.kind == it.kind)
            require(it.excluded.isEmpty() || (musicId.matches(it.excluded) &&
                it.excluded.substringBefore(':') == it.uid.substringBefore(':') && it.excluded != it.uid))
            require(it.edition.isEmpty() || (it.kind == ALBUM && brainzId.matches(it.edition)))
        }
    }
}

internal data class InfoResult(val page: InfoPage?, val savedAt: Long = 0, val stale: Boolean = false, val failed: Boolean = false)
internal data class InfoUndo(
    val kind: String, val before: List<InfoLink>, val after: List<InfoLink>, val previous: InfoEntity?,
)

internal fun rawGroup(track: Track, kind: String) = if (kind == ARTIST) track.artist else track.albumKey
internal fun rawName(track: Track, kind: String) = if (kind == ARTIST) track.artist else track.album

internal fun rawIdentity(kind: String, name: String) =
    InfoEntry(kind.lowercase() + ":local:" + UUID.randomUUID(), name.trim().take(300))
internal fun infoAliases(values: List<String>): String = values.asSequence().map { searchScript(it.trim()) }
    .filter(String::isNotBlank).distinct().take(100).joinToString("\n").take(12000)

internal fun taggedIdentity(track: Track, role: String, artistIds: List<String>, group: String, edition: String): Pair<InfoEntry, InfoLink>? {
    // Do not collapse a collaboration into just one of its artists or confuse a release with a release group.
    val release = edition.trim().lowercase().takeIf { role == ALBUM && brainzId.matches(it) }.orEmpty()
    val label = rawName(track, role).trim().take(300).ifBlank { return null }
    val reference = when {
        role == ARTIST -> {
            val id = artistIds.map { it.trim().lowercase() }.distinct().singleOrNull()?.takeIf(brainzId::matches) ?: return null
            "artist:mb:$id"
        }
        brainzId.matches(group.trim()) -> "album:mb:" + group.trim().lowercase()
        release.isNotEmpty() -> "album:release:$release"
        else -> return null
    }
    return InfoEntry(reference,label,edition = release) to InfoLink(track.id,role,reference,false,edition = release)
}

internal class MusicInfoRepository(
    private val context: Context, private val db: SempliceDatabase, private val settings: SettingsRepository,
    private val provider: MusicInfoProvider = PublicMusicInfo { settings.settings.first().let { it.infoEnabled && it.infoNetwork == "ALLOW" } },
) {
    val dao = db.info()
    val portraits = ArtistPhotos(context, dao, provider) {
        settings.settings.first().let { it.infoEnabled && it.infoNetwork == "ALLOW" }
    }
    private val gate = Mutex()
    private val mutableUndo = MutableStateFlow<InfoUndo?>(null)
    val undo = mutableUndo.asStateFlow()

    fun indexIn(scope: CoroutineScope) = scope.launch(Dispatchers.IO) {
        settings.settings.map { it.infoEnabled }.distinctUntilChanged().collectLatest { enabled ->
            if (!enabled) return@collectLatest
            dao.pending().onEach { batch ->
                if (batch.isEmpty()) {
                    db.withTransaction {
                        dao.pruneLinks()
                        dao.pruneScans()
                        if (mutableUndo.value == null) dao.pruneNames()
                        rebind()
                    }
                    return@onEach
                }
                val recognized = batch.flatMap { track ->
                    currentCoroutineContext().ensureActive()
                    val uri = Uri.parse(track.uri)
                    if (uri.authority !in setOf("media","com.android.externalstorage.documents","com.android.providers.media.documents","com.android.providers.downloads.documents"))
                        return@flatMap emptyList()
                    val tags = try {
                        context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                            TagLib.getMetadata(fd.detachFd(), false)?.propertyMap
                        }
                    } catch (c: CancellationException) { throw c } catch (_: Exception) { null } ?: return@flatMap emptyList()
                    // Picard writes TXXX labels with spaces in ID3 and upper-case underscored fields in Vorbis.
                    val fields = tags.entries.filter { it.key.startsWith("MusicBrainz",ignoreCase=true) }
                        .groupBy { it.key.uppercase().filter(Char::isLetterOrDigit) }
                    fun ids(field: String) = fields[field].orEmpty().flatMap { tag ->
                        tag.value.flatMap { it.split(';','/') }
                    }.map { it.trim() }.filter(String::isNotBlank).distinct()
                    val artists = ids("MUSICBRAINZARTISTID")
                    val group = ids("MUSICBRAINZRELEASEGROUPID").singleOrNull().orEmpty()
                    val release = ids("MUSICBRAINZALBUMID").singleOrNull().orEmpty()
                    listOfNotNull(taggedIdentity(track,ARTIST,artists,group,release), taggedIdentity(track,ALBUM,artists,group,release))
                }
                db.withTransaction {
                    for ((entry, link) in recognized) {
                        if (dao.link(link.trackId, link.kind)?.manual == true) continue
                        saveEntity(entry, emptyList())
                        dao.put(listOf(link))
                    }
                    dao.indexed(batch.map { InfoScan(it.id,it.dateModified,it.size) })
                }
                yield()
            }.retryWhen { failure, attempt ->
                if (failure !is Exception || failure is CancellationException) false
                else {
                    // Keep optional indexing out of the playback failure path. Resubscribe after transient database errors.
                    delay(1000L * (1 + attempt.coerceAtMost(29)))
                    true
                }
            }.collect()
        }
    }

    private suspend fun saveEntity(item: InfoEntry, aliases: List<String>) {
        val old = dao.entity(item.uid)
        val label = old?.display ?: item.name.take(500)
        val all = listOf(label,item.name) + aliases + item.aliases + old?.aliases.orEmpty().lines()
        val next = InfoEntity(item.uid,item.kind,label,infoAliases(all))
        if (next != old) dao.save(next)
    }

    /** A confirmed association never touches file tags or replaces a Track id. */
    suspend fun bind(tracks: List<Track>, item: InfoEntry, excluded: String = "") = db.withTransaction {
        require(item.name.isNotBlank() && musicId.matches(item.uid) && tracks.isNotEmpty())
        val kind = item.kind
        val selected = tracks.distinctBy { it.id }
        val ids = selected.map { it.id }
        require(ids.none { it.startsWith("plugin:") })
        val live = ids.chunked(400).flatMap { db.library().availableTracks(it) }.associateBy { it.id }
        // Room may rebuild derived search/sort fields without changing the file or the tags being confirmed.
        require(selected.all { track ->
            live[track.id]?.let { stored ->
                stored.copy(searchKey = track.searchKey, titleSort = track.titleSort, artistSort = track.artistSort) == track
            } == true
        }) { "The selected track changed before confirmation" }
        val before = ids.chunked(400).flatMap { dao.links(kind, it) }
        val previousEditions = before.filter { it.uid == item.uid }.associate { it.trackId to it.edition }
        val after = ids.map { id ->
            val edition = if (kind == ALBUM)
                previousEditions[id]?.takeIf(brainzId::matches) ?: item.edition.takeIf(brainzId::matches).orEmpty()
            else ""
            InfoLink(id, kind, item.uid, true, excluded, edition)
        }
        val sourceKeys = selected.map { rawGroup(it, kind) }.toHashSet().apply { addAll(before.map { it.uid }) }
        val ranks = db.organizing().rankRows("groups:$kind")
        if (ranks.none { it.itemId == item.uid }) {
            val oldRanks = ranks.filter { it.itemId in sourceKeys }
            if (oldRanks.isNotEmpty()) db.organizing().saveRanks(listOf(app.semplice.player.data.ListRank(
                "groups:$kind",item.uid,oldRanks.any { it.pinned },oldRanks.mapNotNull { it.position }.minOrNull())))
        }
        val previous = dao.entity(item.uid)
        saveEntity(item, selected.map { rawName(it,kind) }.distinct())
        dao.put(after)
        mutableUndo.value = InfoUndo(kind,before,after,previous)
    }

    suspend fun split(track: Track, kind: String, excluded: String) =
        bind(listOf(track), rawIdentity(kind,rawName(track,kind).ifBlank { track.title }), excluded)

    suspend fun undoLast() = db.withTransaction {
        val change = mutableUndo.value ?: return@withTransaction
        change.after.chunked(400).forEach { chunk ->
            val ids = chunk.map { it.trackId }
            require(dao.links(change.kind, ids).toSet() == chunk.toSet())
            dao.remove(change.kind,ids)
        }
        dao.put(change.before)
        change.previous?.let { dao.save(it) }
        dao.pruneNames()
        mutableUndo.value = null
    }

    suspend fun backup(): InfoBackup = db.withTransaction {
        val manual = dao.manual()
        val ids = if (manual.isEmpty()) emptyMap() else dao.signatures().associateBy { it.id }
        val decisions = manual.mapNotNull { link ->
            if (link.trackId.startsWith("pending:")) link else ids[link.trackId]?.let { sig ->
                link.copy(trackId = "pending:" + sig.signature() + ":" + hashInfo(sig.id))
            }
        }
        InfoBackup(dao.savedEntities(), decisions).also { it.validate() }
    }

    private suspend fun rebind() {
        val pending = dao.unbound()
        if (pending.isEmpty()) return
        val bySignature = dao.signatures().groupBy(InfoSignature::signature)
        val ambiguous = pending.groupingBy { it.trackId.substringBeforeLast(':') to it.kind }.eachCount()
        for (link in pending) {
            val candidates = bySignature[link.trackId.split(':')[1]].orEmpty()
            val track = candidates.firstOrNull { hashInfo(it.id) == link.trackId.substringAfterLast(':') }
                ?: candidates.singleOrNull()?.takeIf { ambiguous[link.trackId.substringBeforeLast(':') to link.kind] == 1 }
                ?: continue
            if (dao.link(track.id,link.kind)?.manual == true) continue
            dao.put(listOf(link.copy(trackId=track.id)))
            dao.remove(link.kind,listOf(link.trackId))
        }
    }

    suspend fun restore(backup: InfoBackup) = db.withTransaction {
        backup.validate()
        dao.resetManual()
        backup.entities.forEach { dao.save(it) }
        dao.put(backup.decisions)
        rebind()
        dao.pruneNames()
        dao.invalidate()
        mutableUndo.value = null
    }

    suspend fun portraitCandidates(uid: String): List<PortraitBytes> = withContext(Dispatchers.IO) {
        if (settings.settings.first().let { it.infoEnabled && it.infoNetwork == "ALLOW" }) provider.portraits(uid) else emptyList()
    }
    suspend fun clear() = gate.withLock { dao.clearCache(); portraits.clear() }
    suspend fun load(key: String, refresh: Boolean, allow: Boolean, call: suspend MusicInfoProvider.() -> InfoPage): InfoResult =
        withContext(Dispatchers.IO) {
            gate.withLock {
                val id = hashInfo(key)
                val cached = dao.cached(id)
                val old = cached?.let { runCatching { Json.decodeFromString<InfoPage>(it.payload) }.getOrNull() }
                val fresh = old != null && System.currentTimeMillis() - cached.savedAt in 0L until 86_400_000L
                if (!allow || (!refresh && fresh)) return@withLock InfoResult(old,cached?.savedAt ?: 0L, !fresh)
                try {
                    val page = call(provider)
                    val now = System.currentTimeMillis()
                    val encoded = Json.encodeToString(page)
                    if (encoded.length <= 450_000) {
                        dao.cache(InfoCache(id,now,encoded))
                        dao.trim()
                    }
                    val entry = page.item
                    if (entry != null && dao.entity(entry.uid) != null) db.withTransaction { saveEntity(entry, emptyList()) }
                    InfoResult(page,now)
                } catch (c: CancellationException) { throw c }
                catch (_: Exception) { InfoResult(old,cached?.savedAt ?: 0L, old != null, true) }
            }
        }
}
