package app.semplice.player.data

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.room.withTransaction
import app.semplice.player.ai.*
import app.semplice.player.info.*
import app.semplice.player.library.*
import app.semplice.player.playback.*
import app.semplice.player.plugins.onlineMediaId
import app.semplice.player.plugins.sourceTrackId
import app.semplice.player.sempliceGraph
import java.io.*
import java.util.UUID
import java.util.zip.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.buffer
import okio.source

@Serializable internal data class BackupOptions(
    val config: Boolean = true, @SerialName("playlists") val favorites: Boolean = true, val metadata: Boolean = true,
    val lyrics: Boolean = true, val art: Boolean = true, val history: Boolean = false, val ai: Boolean = false,
    @SerialName("collections") val legacyCollections: Boolean = false,
)
private fun BackupOptions.onlyLists() = BackupOptions(config = false, favorites = favorites, metadata = false,
    lyrics = false, art = art)

@Serializable internal data class SongIdentity(val id: String, val tags: TrackTags, val duration: Long,
    val fingerprint: String?, val name: String = "", val original: TrackTags? = null)
private fun SongIdentity.identifiesOffline(track: Track) = !track.available && track.id == id &&
    tags.title.isNotBlank() && tags == track.tags() && duration == track.durationMs

@Serializable internal data class BackupList(val id: Long, val name: String, val starred: Boolean, val members: List<String>)
@Serializable private data class LibraryIndex(val version: Int, val options: BackupOptions, val lists: List<BackupList>,
    val favorites: List<String>, val online: List<OnlineFavorite>, val ranks: List<ListRank>, val modes: List<ListMode>,
    val profiles: InfoBackup?, val artists: List<String>, val history: List<RecentSong>, @SerialName("study") val layers: Map<String, String>,
)
@Serializable private data class RecentSong(val id: String, val played: Long, val title: String, val artist: String, val source: String?, val part: String?)
@Serializable private data class SongData(val lyrics: String? = null, val languages: SavedLanguages? = null,
    @SerialName("study") val extras: Map<Int, LyricExtra> = emptyMap(), val edited: Boolean = false, val details: RecordingDetails? = null)
@Serializable private data class AssetUndo(val id: String, val title: String, val song: SongData? = null,
    val picture: String? = null, val credit: String? = null, val source: Boolean = false)
internal data class SongMatch(val original: SongIdentity, val candidates: List<Track>, val certain: Boolean)
internal data class RestorePreview(val source: File, val matches: List<SongMatch>, val lists: List<BackupList>,
    val options: BackupOptions, val playlistOnly: Boolean, val conflicts: Int = 0,
    val listsFromZipOnly: Boolean = false) {
    val offlineCount = matches.count { it.certain && it.candidates.singleOrNull()?.available == false }
    fun discard() { source.delete() }
}


internal inline fun ZipOutputStream.entry(name: String, block: (OutputStream) -> Unit) {
    putNextEntry(ZipEntry(name))
    block(this)
    closeEntry()
}

private inline fun <reified T> ZipOutputStream.json(name: String, data: T) =
    entry(name) { it.write(Json.encodeToString(data).encodeToByteArray()) }

private inline fun <reified T> ZipOutputStream.writeRecord(row: T) {
    val bytes = Json.encodeToString(row).encodeToByteArray()
    if (bytes.size >= 65_536) throw ArchiveSizeException()
    write(bytes)
    write(10)
}

private fun ZipFile.read(name: String, limit: Long = 12 * MIB): ByteArray? {
    val entry = getEntry(name) ?: return null
    require(entry.size in 0..limit)
    val sink = ByteArrayOutputStream()
    getInputStream(entry).use { it.copyChecked(sink, limit) }
    return sink.toByteArray().also { require(it.size.toLong() == entry.size) }
}

private inline fun <reified T> ZipFile.data(name: String, limit: Long = 12 * MIB) =
    read(name, limit)?.let { Json.decodeFromString<T>(it.decodeToString()) }

private val indexJson = Json { ignoreUnknownKeys = true }
private fun ZipFile.index() = indexJson.decodeFromString<LibraryIndex>(
    requireNotNull(read("library.json", 32 * MIB)).decodeToString()
).also {
    require(it.version in 1..2 && it.lists.size <= 10000 && it.artists.size <= 100000)
    require(it.options.favorites || it.lists.isEmpty())
    require(it.lists.all { list -> list.id > 0 && list.name.isNotBlank() && list.name.length <= 80 && list.members.size <= 100000 })
    require(it.lists.distinctBy { list -> list.id }.size == it.lists.size)
    it.profiles?.validate()
}

// Every writer terminates its records with LF. Bound each one before decoding, including
// malformed input with no newline, rather than allocating a whole 256 MiB entry as a String.
internal suspend inline fun ZipFile.rows(name: String, read: (String) -> Unit) {
    getInputStream(requireNotNull(getEntry(name))).source().buffer().use { input ->
        val caller = currentCoroutineContext()
        while (!input.exhausted()) {
            caller.ensureActive()
            read(input.readUtf8LineStrict(65536))
        }
    }
}

private suspend fun ZipFile.validate() {
    require(size() in 2..ENTRY_LIMIT)
    val seen = hashSetOf<String>()
    var total = 0L
    val sink = object : OutputStream() {
        override fun write(b: Int) {}
        override fun write(bytes: ByteArray, offset: Int, len: Int) {}
    }
    val safeName = Regex("[a-z0-9_-]{1,96}\\.[a-z0-9]{1,8}")
    val caller = currentCoroutineContext()
    for (entry in entries()) {
        caller.ensureActive()
        val name = entry.name
        require(!entry.isDirectory && seen.add(name) && name.matches(safeName))
        val cap = archiveLimit(name)
        require(entry.size in 0..cap)
        total += entry.size
        require(total <= LIBRARY_LIMIT)
        val crc = CRC32()
        CheckedInputStream(getInputStream(entry), crc).use { it.copyChecked(sink, entry.size, caller) }
        require(crc.value == entry.crc)
    }
}

internal class LibraryArchive(private val context: Context, private val config: ConfigArchive) {
    private val graph get() = context.sempliceGraph
    private val db get() = graph.db
    private val dao get() = db.aiRecords()
    private val library get() = db.library()
    private val management get() = db.organizing()
    private val layers = context.lyricLayerPreferences()
    private val credits = context.getSharedPreferences("artist-credits", Context.MODE_PRIVATE)
    private val gate get() = config.operation
    private val stage = File(context.filesDir, "library-restore")
    private val phase = MutableStateFlow<ArchiveProgress?>(null)
    val progress = phase.asStateFlow()

    private suspend fun <T> process(phaseName: ArchivePhase, block: suspend () -> T): T = gate.withLock {
        try {
            phase.value = ArchiveProgress(phaseName)
            block()
        } finally {
            phase.value = null
        }
    }

    private fun report(phaseName: ArchivePhase, done: Int, total: Int) {
        if (done % 25 == 0 || done == total) phase.value = ArchiveProgress(phaseName, done, total)
    }

    private suspend fun localData(id: String, title: String, sidecar: Boolean): SongData {
        val copy = graph.lyrics.copyForHistory(id)
        return SongData(lyrics = copy.local ?: copy.sibling.takeIf { sidecar && it?.isNotBlank() == true },
            languages = graph.languages.exportVersionData(id, title), extras = storedLyricExtras(layers, id))
    }
    private suspend fun restoreLocal(id: String, title: String, data: SongData) {
        graph.lyrics.restoreCopy(id, LyricCopy(data.lyrics, null))
        data.languages?.let { graph.languages.restoreVersionData(id, title, it) }
        check(saveLyricExtras(layers, id, data.extras))
    }

    suspend fun export(uri: Uri, choose: BackupOptions) = withContext(Dispatchers.IO) {
        process(ArchivePhase.PREPARE) {
            context.cacheDir.requireArchiveSpace()
            val temp = File.createTempFile("lib-export-", ".zip", context.cacheDir)
            try {
                LibraryZip(temp.outputStream().buffered(), context.cacheDir, currentCoroutineContext()).use {
                    buildArchive(it, choose)
                }
                if (temp.length() !in 1..LIBRARY_LIMIT) throw ArchiveSizeException()
                phase.value = ArchiveProgress(ArchivePhase.CHECK)
                ZipFile(temp).use { file ->
                    file.validate()
                    file.index()
                }
                ensureActive()
                // Never truncate the selected destination while building or checking an export.
                phase.value = ArchiveProgress(ArchivePhase.FINISH)
                withContext(NonCancellable) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { destination ->
                        temp.inputStream().use { check(it.copyChecked(destination, LIBRARY_LIMIT) == temp.length()) }
                    }
                }
            } finally {
                temp.delete()
            }
        }
    }

    private suspend fun buildArchive(zip: LibraryZip, choose: BackupOptions) {
        val lists = if (choose.favorites) library.playlists().first().map { item ->
            BackupList(item.id, item.name, item.starred, dao.playlistSongs(item.id))
        } else emptyList()
        val favorites = if (choose.favorites) library.favoriteIds().first() else emptyList()
        val artists = if (choose.art) graph.library.groups(TrackFilter.ARTIST).first()
            .map { it.id }.filter { graph.covers.hasOverride("artist-cover:$it") } else emptyList()
        val index = LibraryIndex(2, choose.copy(legacyCollections = false), lists, favorites,
            if (choose.favorites) management.onlineFavorites().first() else emptyList(),
            if (choose.favorites) dao.ranks() else emptyList(), if (choose.favorites) dao.modes() else emptyList(),
            if (choose.metadata) graph.musicInfo.backup() else null, artists,
            if (choose.history) db.history().recent().first().map { RecentSong(it.mediaId,it.playedAt,it.title,it.artist,it.videoId,it.cid) }
            else emptyList(),
            if (choose.lyrics) layers.all.filterKeys { it in lyricLayerKeys }.mapValues { it.value.toString() } else emptyMap(),
        )
        zip.json("library.json", index)
        if (choose.config) {
            val file = File.createTempFile("settings-", ".zip", context.cacheDir)
            try {
                config.exportLocked(Uri.fromFile(file))
                zip.entry("settings.zip") { stream -> file.inputStream().use { it.copyTo(stream) } }
            } finally { file.delete() }
        }
        if (choose.art) {
            artists.forEachIndexed { i, artist ->
                val cover = "artist-cover:$artist"
                graph.covers.coverBytes(cover)?.let { bytes -> zip.entry("artist-$i.png") { it.write(bytes) } }
                credits.getString(cover, null)?.let { raw -> zip.entry("credit-$i.json") { it.write(raw.toByteArray()) } }
            }
            lists.forEachIndexed { i, list ->
                graph.covers.coverBytes("playlist-cover:${list.id}")?.let { bytes -> zip.entry("playlist-$i.png") { it.write(bytes) } }
            }
        }
        val overrides = library.overrides().associateBy { it.trackId }
        val details = if (choose.metadata) dao.details().associateBy { it.trackId } else emptyMap()
        val songs = File.createTempFile("lib-index-", ".jsonl", context.cacheDir)
        val total = dao.localCount()
        try {
            songs.bufferedWriter().use { writer ->
                var offset = 0
                val pending = lists.flatMapTo(hashSetOf()) { it.members }
                fun append(row: SongIdentity) {
                    val line = Json.encodeToString(row)
                    if (offset >= SONG_LIMIT || line.length >= 20_000 || row.tags.title.length >= 4096 ||
                        row.duration < 0 || row.id.isBlank()) throw ArchiveSizeException()
                    if (offset % 100 == 0) {
                        context.cacheDir.requireArchiveSpace()
                        if (songs.length() > archiveLimit("songs.jsonl")) throw ArchiveSizeException()
                    }
                    writer.appendLine(line)
                }
                while (true) {
                    val page = dao.songs(offset)
                    if (page.isEmpty()) break
                    for (song in page) {
                        currentCoroutineContext().ensureActive()
                        val edit = overrides[song.id]
                        val identity = SongIdentity(song.id, song.tags(), song.durationMs,
                            context.fingerprint(song), original = edit?.originalTags())
                        append(identity)
                        pending.remove(song.id)
                        if (choose.lyrics || choose.metadata) {
                            var data = if (choose.lyrics) localData(song.id, song.title, true) else SongData()
                            if (data.languages?.let { it.mode == null && it.versions.isEmpty() && it.titles.isEmpty() } == true)
                                data = data.copy(languages = null)
                            if (choose.metadata) data = data.copy(edited = edit != null, details = details[song.id])
                            if (data.lyrics != null || data.languages?.let { it.mode != null || it.versions.isNotEmpty() || it.titles.isNotEmpty() } == true ||
                                data.edited || data.details != null || data.extras.isNotEmpty()) zip.json("song-$offset.json", data)
                        }
                        if (choose.art) {
                            graph.covers.coverBytes(song.id)?.let { bytes -> zip.entry("cover-$offset.png") { it.write(bytes) } }
                            graph.covers.coverBytes(song.id, true)?.let { bytes -> zip.entry("source-$offset.jpg") { it.write(bytes) } }
                        }
                        offset++
                        report(ArchivePhase.EXPORT, offset, total)
                    }
                }
                // Missing storage permission or an unplugged card must not erase
                // playlist identities. Keep the labels, never the private URI.
                for (page in pending.chunked(500)) {
                    for (member in dao.playlistTracksById(page)) {
                        currentCoroutineContext().ensureActive()
                        if (member.id.startsWith("plugin:") && onlineMediaId(member.id) == null) continue
                        append(SongIdentity(member.id, member.tags(), member.durationMs, null,
                            original = overrides[member.id]?.originalTags()))
                        offset++
                    }
                }
            }
            zip.entry("songs.jsonl") { stream -> songs.inputStream().use { it.copyTo(stream) } }
        } finally { songs.delete() }
        if (choose.history) {
            zip.putNextEntry(ZipEntry("listening.jsonl"))
            var offset = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val rows = dao.listening(offset)
                if (rows.isEmpty()) break
                rows.forEach { zip.writeRecord(it) }
                offset += rows.size
            }
            zip.closeEntry()
        }
        if (choose.ai) {
            zip.putNextEntry(ZipEntry("usage.jsonl"))
            var offset = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val rows = dao.page(offset)
                if (rows.isEmpty()) break
                rows.forEach { zip.writeRecord(it) }
                offset += rows.size
            }
            zip.closeEntry()
            // A portable ledger is read-only. Never trust file-write or undo instructions from an archive.
            zip.json("changes.json", dao.allChanges())
        }
    }

    suspend fun recover() = withContext(Dispatchers.IO) { gate.withLock { recoverLocked() } }

    private suspend fun recoverLocked() {
        val stale = System.currentTimeMillis() - 86_400_000L
        context.cacheDir.listFiles().orEmpty().filter {
            it.isFile && it.name.startsWith("lib-") && it.extension in setOf("preview", "zip", "jsonl") &&
                it.lastModified() < stale
        }.forEach { it.delete() }
        val marker = File(stage, "active")
        if (marker.exists() && dao.completed() != marker.readText()) {
            stage.listFiles().orEmpty().filter { it.extension == "undo" }.sortedByDescending { it.name }.forEach { file ->
                val undo = Json.decodeFromString<AssetUndo>(AtomicFile(file).openRead().bufferedReader().use { it.readText() })
                if (undo.song != null) restoreLocal(undo.id, undo.title, undo.song)
                else if (undo.source) graph.covers.updateSource(undo.id, undo.picture?.bytes64())
                else {
                    if (undo.picture == null) graph.covers.clearOverride(undo.id)
                    else graph.covers.setOverride(undo.id, undo.picture.bytes64())
                    credits.edit().putString(undo.id, undo.credit).apply()
                }
            }
        }
        if (stage.exists()) stage.deleteRecursively()
    }
    suspend fun exportPlaylist(uri: Uri, playlist: Long) = withContext(Dispatchers.IO) {
        val order = management.mode("track:PLAYLIST:$playlist").first()?.order ?: TrackOrder.CUSTOM.name
        val songs = library.playlistTracksForQueue(playlist, order).filter { it.available && !it.id.startsWith("plugin:") }
        require(songs.isNotEmpty())
        fun String.safe() = replace('\n', ' ').replace('\r', ' ')
        requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { out ->
            out.appendLine("#EXTM3U")
            for (song in songs) {
                ensureActive()
                val name = graph.fileTags.info(song).name.safe()
                val label = if (song.artist.isBlank()) song.title else song.artist + " - " + song.title
                out.appendLine("#EXTINF:${song.durationMs / 1000},${label.safe()}")
                // Export a portable relative name. Never expose private content URIs.
                out.appendLine("./" + name.substringAfterLast('/'))
            }
        }
    }

    suspend fun inspect(uri: Uri, listName: String? = null, listsFromZipOnly: Boolean = false): RestorePreview = withContext(Dispatchers.IO) {
        process(ArchivePhase.CHECK) {
            context.cacheDir.requireArchiveSpace()
            val source = File.createTempFile("lib-", ".preview", context.cacheDir)
            var retained = false
            try {
                requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                    source.outputStream().use {
                        input.copyChecked(it, if (listName == null) LIBRARY_LIMIT else 8 * MIB,
                            currentCoroutineContext(), context.cacheDir)
                    }
                }
                val songs = mutableListOf<SongIdentity>()
                val lists: List<BackupList>
                val settings: BackupOptions
                if (listName == null) {
                    ZipFile(source).use { zip ->
                        zip.validate()
                        val archive = zip.index()
                        lists = archive.lists
                        val wanted = if (listsFromZipOnly) lists.flatMapTo(hashSetOf()) { it.members } else null
                        settings = if (listsFromZipOnly) archive.options.onlyLists() else archive.options
                        val ids = mutableSetOf<String>()
                        zip.rows("songs.jsonl") { line ->
                            require(line.length < 20000 && ids.size < SONG_LIMIT)
                            val row = Json.decodeFromString<SongIdentity>(line)
                            require(row.id.isNotBlank() && ids.add(row.id) && row.duration >= 0 && row.tags.title.length < 4096)
                            if (wanted == null || row.id in wanted) songs.add(row)
                        }
                    }
                } else {
                    require(!listsFromZipOnly)
                    songs.addAll(parseM3u(source.readText()).distinctBy { Triple(it.name, it.tags, it.duration) })
                    lists = listOf(BackupList(0, listName.trim().ifBlank { "M3U" }.take(80), false, songs.map { it.id }))
                    settings = BackupOptions(false, true, false, false, false)
                }
                val current = if (songs.isEmpty()) emptyList() else graph.library.queueTracks(TrackSelection())
                    .filterNot { it.id.startsWith("plugin:") }
                val names = if (listName != null) current.associate { it.id to graph.fileTags.info(it).name } else emptyMap()
                val lookup = MatchIndex(current, names)
                val unavailable = mutableMapOf<String, Track>()
                if (listName == null) {
                    for (page in lists.flatMapTo(hashSetOf()) { it.members }.chunked(500)) {
                        for (member in dao.playlistTracksById(page)) {
                            if (!member.available && !member.id.startsWith("plugin:")) unavailable[member.id] = member
                        }
                    }
                }
                val caller = currentCoroutineContext()
                val matches = songs.mapIndexed { index, row ->
                    caller.ensureActive()
                    report(ArchivePhase.MATCH, index + 1, songs.size)
                    val offline = unavailable[row.id]?.takeIf { row.identifiesOffline(it) }
                    when {
                        onlineMediaId(row.id) != null -> SongMatch(row, emptyList(), true)
                        offline != null -> SongMatch(row, listOf(offline), true)
                        else -> lookup.match(row) { track -> caller.ensureActive(); context.fingerprint(track) }
                    }
                }
                val old = library.playlists().first().mapTo(hashSetOf()) { it.name }
                val clashes = lists.count { it.name in old }
                val claimed = matches.mapNotNull { if (it.certain) it.candidates.singleOrNull()?.id else null }.groupingBy { it }.eachCount()
                val unique = matches.map {
                    if ((claimed[it.candidates.singleOrNull()?.id] ?: 0) > 1) it.copy(certain = false) else it
                }
                retained = true
                RestorePreview(source, unique, lists, settings, listName != null, clashes, listsFromZipOnly)
            } finally { if (!retained) source.delete() }
        }
    }

    private fun rememberUndo(entry: AssetUndo, sequence: Int) {
        stage.requireArchiveSpace()
        val file = AtomicFile(File(stage, sequence.toString().padStart(10, '0') + ".undo"))
        val out = file.startWrite()
        try {
            out.write(Json.encodeToString(entry).toByteArray())
            file.finishWrite(out)
        } catch (failure: Exception) { file.failWrite(out); throw failure }
    }

    private suspend fun addLists(lists: List<BackupList>, ids: Map<String, String>): Map<Long, Long> {
        val existing = library.playlists().first().groupBy { it.name }
        val names = existing.keys.toMutableSet()
        val remap = mutableMapOf<Long, Long>()
        for (list in lists) {
            val members = list.members.mapNotNull(ids::get).distinct()
            val base = list.name.trim()
            var name = base
            var suffixNumber = 2
            // Repeated imports also recognise earlier automatically renamed copies.
            while (name in names) {
                if (existing[name].orEmpty().any { dao.playlistSongs(it.id) == members }) break
                val suffix = " (${suffixNumber++})"
                name = base.take(80 - suffix.length).trimEnd() + suffix
            }
            if (!names.add(name)) continue
            val id = library.createPlaylist(Playlist(name = name))
            remap[list.id] = id
            if (list.starred) library.starPlaylist(StarredPlaylist(id))
            members.mapIndexed { position, song -> PlaylistEntry(id, song, position) }.chunked(500).forEach {
                library.addPlaylistEntries(it)
            }
        }
        return remap
    }

    private suspend fun importTables(zip: ZipFile, index: LibraryIndex, ids: Map<String,String>, lists: Map<Long,Long>,
                                     listsOnly: Boolean) {
        fun track(key: String) = ids[key] ?: key.takeIf { onlineMediaId(it) != null }
        fun scope(value: String): String? = if (value.startsWith("track:PLAYLIST:")) {
            lists[value.substringAfterLast(':').toLongOrNull()]?.let { "track:PLAYLIST:$it" }
        } else value
        if (index.options.favorites) {
            if (!listsOnly) {
                val favorites = index.favorites.mapNotNull { ids[it]?.let(::Favorite) }
                favorites.chunked(500).forEach { library.addFavorites(it) }
                val rows = index.online.filter { sourceTrackId(it.provider, it.video, it.part) != null }
                    .map { it.copy(artwork = null) }
                management.saveOnlineFavorites(rows)
            }
            management.saveRanks(index.ranks.mapNotNull { row ->
                if (listsOnly && !row.scope.startsWith("playlists:") && !row.scope.startsWith("track:PLAYLIST:")) return@mapNotNull null
                val key = if (row.scope.startsWith("playlists:")) lists[row.itemId.toLongOrNull()]?.toString()
                    else if (row.scope.startsWith("track:")) ids[row.itemId] else row.itemId
                if (key == null) null else row.copy(scope = scope(row.scope) ?: return@mapNotNull null, itemId = key)
            })
            index.modes.filter { !listsOnly || it.scope.startsWith("track:PLAYLIST:") }
                .forEach { mode -> scope(mode.scope)?.let { management.saveMode(mode.copy(scope = it)) } }
        }
        if (index.options.history) {
            index.history.forEach { row ->
                track(row.id)?.let { db.history().save(HistoryEntry(it,row.played,row.title,row.artist,row.source,row.part)) }
            }
            db.history().trim()
            zip.rows("listening.jsonl") { line ->
                val event = Json.decodeFromString<ListeningDay>(line)
                require(event.plays >= 0 && event.elapsed >= 0)
                track(event.mediaId)?.let { db.listening().save(event.copy(mediaId = it)) }
            }
        }
        if (index.options.ai) {
            zip.rows("usage.jsonl") { line ->
                val event = Json.decodeFromString<AiUsage>(line)
                require(event.id.length in 1..100 && event.task.length <= 60 && event.model.length <= 200 &&
                    event.provider.length <= 80 && event.elapsed in 0L..86_400_000L && event.audioMs in 0L..86_400_000L &&
                    event.failure.orEmpty().length <= 60 && listOfNotNull(event.input, event.output, event.cached).all { it in 0L..3_000_000_000L } &&
                    (event.cost == null || event.cost.isFinite() && event.cost >= 0))
                dao.log(event)
            }
            val previous = dao.allChanges().mapTo(mutableSetOf()) { it.at to it.afterHash }
            zip.data<List<AiHistory>>("changes.json").orEmpty().forEach { row ->
                if (row.kind == "ASSIST" || row.kind == "ARCHIVED" && row.source.endsWith("ASSIST · Playlist")) return@forEach
                if (previous.add(row.at to row.afterHash)) {
                    require(row.title.length <= 300 && row.model.length <= 200 && row.source.length <= 250)
                    dao.record(row.copy(seq = 0, batch = "", track = ids[row.track].orEmpty(), kind = "ARCHIVED",
                        file = false, size = 0, source = row.kind.take(20) + " · " + row.source.take(220)))
                }
            }
        }
        if (index.options.metadata && !index.options.config) index.profiles?.let { graph.musicInfo.restore(it) }
    }

    suspend fun findLocal(query: String): List<Track> =
        db.features().findLocal(searchPattern(query.trim().take(200)))

    suspend fun restore(
        preview: RestorePreview,
        choices: Map<String, String>,
        replace: Boolean,
        manual: Map<String, Track> = emptyMap(),
    ) = withContext(Dispatchers.IO) {
        process(ArchivePhase.PREPARE) {
            recoverLocked()
            context.cacheDir.requireArchiveSpace()
            val matches = preview.matches
            val remap = mutableMapOf<String, String>()
            val original = mutableMapOf<String, Track>()
            for (match in matches) {
                val id = match.original.id
                if (onlineMediaId(id) != null) { remap[id] = id; continue }
                val song = if (match.certain) match.candidates.single() else {
                    val selected = choices[id] ?: continue
                    match.candidates.find { it.id == selected } ?: requireNotNull(manual[id]?.takeIf { it.id == selected })
                }
                require(!song.id.startsWith("plugin:") &&
                    (song.available || match.certain && match.original.identifiesOffline(song)))
                remap[id] = song.id
                original[song.id] = song
            }
            require(remap.values.toSet().size == remap.size)
            if (preview.playlistOnly) {
                require(remap.isNotEmpty())
                db.withTransaction {
                    original.values.forEach { check(it.sameContentAs(library.track(it.id))) { "stale" } }
                    addLists(preview.lists, remap)
                }
                return@process
            }
            ZipFile(preview.source).use { zip ->
                zip.validate()
                val rawIndex = zip.index()
                val index = if (preview.listsFromZipOnly) rawIndex.copy(options = rawIndex.options.onlyLists()) else rawIndex
                val listTracks = index.lists.flatMapTo(hashSetOf()) { it.members }
                val token = UUID.randomUUID().toString()
                check(stage.mkdirs())
                File(stage, "active").writeText(token)
                var count = 0
                var success = false
                suspend fun cover(key: String, entry: String, credit: PhotoCredit? = null, source: Boolean = false) {
                    val bytes = zip.read(entry, 6 * MIB) ?: return
                    val old = graph.covers.coverBytes(key, source)
                    if (old != null && (!replace || old.contentEquals(bytes))) return
                    if (source) {
                        val probe = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, probe)
                        require(probe.outWidth in 1..32768 && probe.outHeight in 1..32768)
                        rememberUndo(AssetUndo(key, "", picture = old?.encoded(), source = true), count++)
                        graph.covers.updateSource(key, bytes)
                        return
                    }
                    rememberUndo(AssetUndo(key, "", picture = old?.encoded(), credit = credits.getString(key, null)), count++)
                    if (credit != null) {
                        val url = credit.source.toHttpUrlOrNull()
                        require(url?.isHttps == true && url.host == "commons.wikimedia.org" && url.port == 443)
                        credits.edit().putString(key, Json.encodeToString(credit)).apply()
                    } else credits.edit().remove(key).apply()
                    graph.covers.setOverride(key, bytes)
                }
                val changes = mutableListOf<Pair<Track,RecordingDetails?>>()
                val remote = mutableListOf<Track>()
                try {
                    for ((i, match) in matches.withIndex()) {
                        ensureActive()
                        report(ArchivePhase.RESTORE, i + 1, matches.size)
                        val old = match.original
                        val id = remap[old.id] ?: continue
                        val online = onlineMediaId(id)
                        if (online != null) {
                            if (id !in listTracks) continue
                            val uri = Uri.Builder().scheme("semplice-plugin").authority(online.providerId)
                                .appendPath(online.sourceId).appendPath(online.trackId).build()
                            remote.add(Track(id = id, uri = uri.toString(), title = old.tags.title, artist = old.tags.artist,
                                album = old.tags.album, durationMs = old.duration, available = false))
                            continue
                        }
                        val song = requireNotNull(original[id])
                        check(song.sameContentAs(library.track(id))) { "stale" }
                        // Restore only the playlist link for a known offline file.
                        // Never apply metadata, lyrics or art to an unreadable target.
                        if (!song.available) continue
                        if (match.certain && old.fingerprint != null) check(context.fingerprint(song) == old.fingerprint) { "stale" }
                        if (preview.listsFromZipOnly) continue
                        if (index.options.art) graph.covers.editCover(id) {
                            cover(id, "cover-$i.png")
                            cover(id, "source-$i.jpg", source = true)
                        }
                        val record = zip.data<SongData>("song-$i.json") ?: continue
                        val data = record.copy(extras = record.extras.retainedLyricExtras())
                        val applyEdit = index.options.metadata && data.edited && (replace || library.overrideFor(id) == null)
                        val next = if (applyEdit) song.withTags(old.tags.normalized()) else song
                        if (applyEdit || (data.details != null && index.options.metadata))
                            changes += next to data.details?.copy(trackId = id)
                        if (index.options.lyrics && (data.lyrics != null || data.languages != null || data.extras.isNotEmpty())) {
                            val local = localData(id, next.title, false)
                            val languages = local.languages
                            val existing = local.lyrics != null || local.extras.isNotEmpty() || languages?.mode != null ||
                                languages?.titles?.isNotEmpty() == true || languages?.versions?.isNotEmpty() == true
                            if (!replace && existing) continue
                            rememberUndo(AssetUndo(id, next.title, local), count++)
                            restoreLocal(id, next.title, data.copy(
                                lyrics = data.lyrics ?: local.lyrics,
                                extras = data.extras.ifEmpty { local.extras }))
                        }
                    }
                    if (!preview.listsFromZipOnly && index.options.art) index.artists.forEachIndexed { i, key ->
                        cover("artist-cover:$key", "artist-$i.png", zip.data<PhotoCredit>("credit-$i.json", 8192))
                    }
                    val preferences = if (index.options.config) File(stage, "settings.zip").also { target ->
                        zip.getInputStream(requireNotNull(zip.getEntry("settings.zip"))).use { input ->
                            target.outputStream().use { input.copyChecked(it, 260 * MIB, currentCoroutineContext(), context.cacheDir) }
                        }
                    } else null
                    // Applying a locale can recreate the Activity. Finish the commit even if that
                    // cancels the caller. Cancellation during inspection/staging still rolls back.
                    ensureActive()
                    phase.value = ArchiveProgress(ArchivePhase.FINISH)
                    withContext(NonCancellable) {
                        db.withTransaction {
                            remote.chunked(250).forEach { library.insertMissingTracks(it) }
                            for (song in original.values) if (!song.available) {
                                check(song.sameContentAs(library.track(song.id))) { "stale" }
                            }
                            for ((song, details) in changes) {
                                val raw = requireNotNull(original[song.id])
                                check(raw.sameContentAs(library.track(song.id))) { "stale" }
                                if (song.tags() != raw.tags()) {
                                    val prior = library.overrideFor(song.id)?.originalTags() ?: raw.tags()
                                    library.saveOverrides(listOf(MetadataOverride(song.id, song.title, song.artist, song.album,
                                        prior.title, prior.artist, prior.album, false)))
                                    library.upsertTracks(listOf(song))
                                }
                                if (details != null && (replace || management.recordingDetailsNow(song.id) == null)) management.saveRecordingDetails(details)
                            }
                            val playlists = if (index.options.favorites) addLists(index.lists, remap) else emptyMap()
                            if (index.options.art) index.lists.forEachIndexed { i, list ->
                                playlists[list.id]?.let { cover("playlist-cover:$it", "playlist-$i.png") }
                            }
                            importTables(zip, index, remap, playlists, preview.listsFromZipOnly)
                            dao.mark(RestoreMarker(token = token))
                            if (preferences != null) config.restoreLocked(Uri.fromFile(preferences))
                        }
                        success = true
                    }
                    if (index.options.lyrics) {
                        val edit = layers.edit()
                        for (key in listOf("lead","translated","kana","roman","back")) {
                            index.layers[key]?.toBooleanStrictOrNull()?.let { edit.putBoolean(key, it) }
                        }
                        index.layers["percent"]?.toIntOrNull()?.let { edit.putInt("percent", it.coerceIn(50, 110)) }
                        edit.apply()
                    }
                } finally {
                    withContext(NonCancellable) {
                        if (success) stage.deleteRecursively() else recoverLocked()
                    }
                }
            }
        }
    }

}
