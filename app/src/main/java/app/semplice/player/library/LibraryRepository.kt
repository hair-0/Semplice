package app.semplice.player.library

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.provider.MediaStore
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import app.semplice.player.data.SempliceDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ScanState(val running: Boolean = false, val failed: Boolean = false)

internal enum class FolderScanPhase { SCANNING, COMPLETE, EMPTY, PARTIAL, ACCESS_LOST, CANCELLED, FAILED }
internal data class FolderScanReport(
    val phase: FolderScanPhase, val added: Int = 0, val skipped: Int = 0, val failed: Int = 0,
)

class LibraryRepository(
    private val context: Context,
    private val db: SempliceDatabase,
    private val appScope: CoroutineScope,
) {
    private val dao = db.library()
    private val index = MediaIndex(context)
    private val folderIndex = FolderIndex(context.contentResolver)
    private val scans = Channel<Unit>(Channel.CONFLATED)
    private val scanLock = Mutex()
    private var started = false
    private val mutableScan = MutableStateFlow(ScanState())
    val scanState = mutableScan.asStateFlow()
    private val mutablePermission = MutableStateFlow(index.hasAudioPermission())
    val hasPermission = mutablePermission.asStateFlow()
    val audioPermission: String get() = MediaIndex.audioPermission
    val count = dao.count()
    val favorites = dao.favoriteIds().map(List<String>::toSet)
    val playlists = dao.playlists()
    val folders = dao.musicFolders()
    private val mutableFolderReports = MutableStateFlow(emptyMap<String, FolderScanReport>())
    internal val folderReports = mutableFolderReports.asStateFlow()
    private val mutableMetadataChanges = MutableSharedFlow<Track>(extraBufferCapacity = 8)
    internal val metadataChanges = mutableMetadataChanges.asSharedFlow()
    fun playlistMembers(playlist: Long) = dao.playlistMemberIds(playlist).map(List<String>::toSet)

    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean, uri: Uri?) { requestScan() }
    }

    @OptIn(FlowPreview::class)
    @Synchronized
    fun startObserving() {
        if (started) return
        started = true
        context.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
        appScope.launch { scans.receiveAsFlow().debounce(350).collect { refreshNow() } }
    }

    fun requestScan() {
        mutablePermission.value = index.hasAudioPermission()
        scans.trySend(Unit)
    }

    suspend fun refreshNow() = withContext(Dispatchers.IO) {
        scanLock.withLock {
            mutableScan.value = ScanState(running = true)
            try {
                val hasPermission = index.hasAudioPermission()
                mutablePermission.value = hasPermission
                val known = dao.indexRows()
                val previous = known.associateBy { it.id }
                val readableDocs = index.readableDocuments(known)
                val treeGrants = treeReadGrants()
                val folderRows = dao.folderRows()
                for (folder in folderRows) {
                    if (treeKey(Uri.parse(folder.uri)) !in treeGrants && folder.hasAccess) dao.setFolderAccess(folder.uri, false)
                }
                val activeFolders = folderRows.filter { it.hasAccess && treeKey(Uri.parse(it.uri)) in treeGrants }
                    .mapTo(hashSetOf()) { it.uri }
                val folderRefs = dao.folderAudio().filter { it.folderUri in activeFolders }.groupBy { it.trackId }
                val stableAliases = if (!hasPermission) emptyMap() else buildMap {
                    // A SAF-only file can acquire a MediaStore row later. Keep its original
                    // persistent ID, which playlists, metadata edits and the queue may reference.
                    for (track in known) {
                        if (!track.id.startsWith("doc:")) continue
                        val document = track.documentUri?.takeIf { it in readableDocs }
                            ?: folderRefs[track.id]?.firstOrNull()?.documentUri ?: continue
                        val source = Uri.parse(document)
                        if (source.authority !in MEDIA_DOCUMENT_AUTHORITIES) continue
                        val direct = Uri.parse(track.uri)
                        val identity = if (direct.authority == MediaStore.AUTHORITY) {
                            val volume = direct.pathSegments.firstOrNull() ?: continue
                            val row = direct.lastPathSegment?.toLongOrNull() ?: continue
                            volume to row
                        } else index.mediaIdentity(source) ?: continue
                        val id = mediaId(identity.first, identity.second)
                        if (id !in previous) putIfAbsent(id, track.id)
                    }
                }
                val overrides = dao.overrides().associateBy { it.trackId }
                val overrideUpdates = arrayListOf<MetadataOverride>()
                val volumes = index.volumes()
                val found = mutableMapOf<String, Track>()
                val scannedVolumes = mutableSetOf<String>()
                for (volume in volumes) {
                    val items = runCatching { index.readVolume(volume) }.getOrNull() ?: continue
                    scannedVolumes.add(volume)
                    for (item in items) {
                        val id = stableAliases[item.id] ?: item.id
                        val raw = item.copy(id = id, documentUri = previous[id]?.documentUri)
                        found[id] = applyEdit(raw, overrides[id], overrideUpdates)
                    }
                }
                val changed = found.values.filter { it != previous[it.id] }.toMutableList()
                for (old in known) {
                    if (old.id in found) continue
                    val document = old.documentUri
                    val refs = folderRefs[old.id].orEmpty()
                    val folderUri = (refs.firstOrNull { it.documentUri == old.uri } ?: refs.firstOrNull())?.documentUri
                    val updated = when {
                        document != null && document in readableDocs -> old.copy(uri = document, available = true)
                        folderUri != null -> old.copy(uri = folderUri, available = true)
                        old.volume == null || old.volume in scannedVolumes || old.volume !in volumes ||
                            (!hasPermission && !old.ownedByApp) -> old.copy(available = false)
                        else -> old // A transient provider failure isn't evidence of deletion.
                    }
                    if (old != updated) changed.add(updated)
                }
                db.withTransaction {
                    changed.chunked(256).forEach { dao.upsertTracks(it) }
                    overrideUpdates.chunked(256).forEach { dao.saveOverrides(it) }
                }
                mutableScan.value = ScanState(failed = hasPermission && scannedVolumes.size < volumes.size)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableScan.value = ScanState(failed = true)
            } finally {
                if (mutableScan.value.running) mutableScan.value = ScanState()
            }
        }
    }

    fun tracks(selection: TrackSelection, initialOffset: Int? = null): Flow<PagingData<Track>> {
        val indexable = selection.filter == TrackFilter.ALL && selection.query.isEmpty() && selection.order != TrackOrder.RECENT
        return Pager(if (indexable) indexedConfig else pagingConfig, initialKey = initialOffset.takeIf { indexable }) {
            when {
                indexable && selection.order == TrackOrder.TITLE -> dao.indexedTitle()
                indexable -> dao.indexedArtist()
                selection.filter == TrackFilter.PLAYLIST -> dao.playlistTracks(selection.key.toLong())
                else -> dao.tracks(selection.filter.name, selection.key, searchPattern(selection.query), selection.order.name)
            }
        }.flow
    }

    fun alphabet(order: TrackOrder): Flow<Map<String, Int>> =
        (if (order == TrackOrder.ARTIST) dao.artistBuckets() else dao.titleBuckets()).map(::alphabetPositions)

    fun groups(filter: TrackFilter): Flow<PagingData<LibraryGroup>> = Pager(pagingConfig) {
        dao.groups(filter.name)
    }.flow

    suspend fun queueTracks(selection: TrackSelection): List<Track> =
        if (selection.filter == TrackFilter.PLAYLIST) dao.playlistTracksForQueue(selection.key.toLong())
        else dao.tracksForQueue(selection.filter.name, selection.key, searchPattern(selection.query), selection.order.name)

    suspend fun availableByIds(ids: List<String>): Map<String, Track> =
        ids.distinct().chunked(500).flatMap { dao.availableTracks(it) }.associateBy { it.id }

    fun observeTrack(id: String) = dao.observeTrack(id)
    internal suspend fun grantedTreeDocument(id: String): Uri? = withContext(Dispatchers.IO) {
        val active = treeReadGrants()
        dao.folderDocuments(id).firstNotNullOfOrNull { value ->
            val doc = Uri.parse(value)
            doc.takeIf { treeKey(it) in active }
        }
    }
    internal suspend fun track(id: String) = dao.track(id)
    internal suspend fun originalTags(id: String): TrackTags? =
        dao.overrideFor(id)?.originalTags() ?: dao.track(id)?.tags()

    internal suspend fun saveMetadata(id: String, tags: TrackTags?, written: Boolean = false): Track? =
        withContext(Dispatchers.IO) {
            scanLock.withLock {
                db.withTransaction {
                    val old = dao.track(id) ?: return@withTransaction null
                    val saved = dao.overrideFor(id)
                    val original = saved?.originalTags() ?: old.tags()
                    if (tags == null) {
                        if (saved?.fileBacked == true) dao.saveOverrides(listOf(saved.copy(title = null, artist = null, album = null)))
                        else dao.removeOverride(id)
                    }
                    val next = if (tags == null) original else tags.normalized().also { edit ->
                        require(edit.title.isNotBlank())
                        val base = if (written) edit else original
                        dao.saveOverrides(listOf(MetadataOverride(id,
                            edit.title.takeUnless { written }, edit.artist.takeUnless { written }, edit.album.takeUnless { written },
                            base.title, base.artist, base.album, written || saved?.fileBacked == true)))
                    }
                    old.withTags(next).also { dao.upsertTracks(listOf(it)) }
                }
            }
        }.also { changed -> if (changed != null) mutableMetadataChanges.emit(changed) }

    suspend fun importDocument(uri: Uri) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            require(uri.scheme == ContentResolver.SCHEME_CONTENT)
            val resolver = context.contentResolver
            val alreadyGranted = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                var track = index.readDocument(uri)
                val knownDoc = documentKey(uri)?.let { key ->
                    dao.folderAudio().firstOrNull { it.documentKey == key }?.trackId
                        ?: dao.indexRows().firstOrNull { item -> item.documentUri?.let { documentKey(Uri.parse(it)) } == key }?.id
                }
                if (knownDoc != null) track = track.copy(id = knownDoc)
                val previous = dao.track(track.id)
                storeIncoming(track.copy(dateAdded = previous?.dateAdded ?: track.dateAdded))
                val oldDocument = previous?.documentUri
                if (oldDocument != null && oldDocument != uri.toString()) {
                    runCatching { resolver.releasePersistableUriPermission(Uri.parse(oldDocument), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                }
            } catch (e: Exception) {
                if (!alreadyGranted) runCatching {
                    resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                throw e
            }
        }
    }

    internal suspend fun authorizeFolder(uri: Uri, expected: String?): String = withContext(Dispatchers.IO) {
        val key = requireNotNull(treeKey(uri))
        if (expected != null && treeKey(Uri.parse(expected)) != key) throw WrongFolder()
        val resolver = context.contentResolver
        scanLock.withLock {
            val oldGrant = treeReadGrants()[key]
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val old = dao.folderRows().firstOrNull { treeKey(Uri.parse(it.uri)) == key }
            val folder = (old ?: MusicFolder(uri.toString(), folderIndex.name(oldGrant ?: uri))).copy(hasAccess = true)
            dao.saveFolder(folder)
            folder.uri
        }
    }

    internal suspend fun removeFolder(uri: String) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            dao.removeFolder(uri)
            val grant = treeReadGrants()[treeKey(Uri.parse(uri))]
            if (grant != null) runCatching {
                context.contentResolver.releasePersistableUriPermission(grant, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            mutableFolderReports.update { it - uri }
        }
        refreshNow()
    }

    internal suspend fun rescanFolder(uri: String) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            val folder = dao.folder(uri) ?: return@withLock
            val key = treeKey(Uri.parse(uri))
            val grant = treeReadGrants()[key]
            fun report(phase: FolderScanPhase, added: Int = 0, skipped: Int = 0, failed: Int = 0) {
                mutableFolderReports.update { it + (uri to FolderScanReport(phase, added, skipped, failed)) }
            }
            if (grant == null) {
                dao.setFolderAccess(uri, false)
                report(FolderScanPhase.ACCESS_LOST)
                return@withLock
            }
            var skipped = 0
            var failed = 0
            report(FolderScanPhase.SCANNING)
            try {
                val known = dao.indexRows().associateBy { it.id }
                val previousEntries = dao.folderAudio()
                val previousInFolder = previousEntries.filter { it.folderUri == uri }.associateBy { it.documentKey }
                val idsByDocument = buildMap {
                    previousEntries.forEach { put(it.documentKey, it.trackId) }
                    known.values.forEach { track ->
                        track.documentUri?.let { documentKey(Uri.parse(it)) }?.let { put(it, track.id) }
                        documentKey(Uri.parse(track.uri))?.let { put(it, track.id) }
                    }
                }
                val tracks = LinkedHashMap<String, Track>()
                val entries = LinkedHashMap<String, FolderAudio>()
                val seen = HashSet<String>()
                folderIndex.scan(grant, folder.name, onIssue = { failed++ }) { doc, parent ->
                    val docKey = documentKey(doc) ?: run { failed++; return@scan }
                    if (!seen.add(docKey)) return@scan
                    val audio = try {
                        index.readDocument(doc)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: UnsupportedAudioDocument) {
                        skipped++
                        return@scan
                    } catch (_: Exception) {
                        currentCoroutineContext().ensureActive()
                        failed++
                        return@scan
                    }
                    val id = idsByDocument[docKey] ?: audio.id
                    val old = known[id]
                    val source = audio.copy(id = id, documentUri = old?.documentUri,
                        dateAdded = old?.dateAdded ?: audio.dateAdded,
                        folder = audio.folder.ifBlank { parent },
                        folderKey = if (audio.folder.isNotBlank()) audio.folderKey else "tree:$uri:$parent")
                    tracks[id] = source
                    entries[docKey] = FolderAudio(uri, docKey, doc.toString(), id)
                }
                if (key !in treeReadGrants()) throw SecurityException("Folder grant was revoked")
                val added = tracks.keys.count { known[it]?.available != true }
                val overrides = dao.overrides().associateBy { it.trackId }
                val updates = arrayListOf<MetadataOverride>()
                val indexed = tracks.values.map { applyEdit(it, overrides[it.id], updates) }
                currentCoroutineContext().ensureActive()
                db.withTransaction {
                    indexed.chunked(256).forEach { dao.upsertTracks(it) }
                    updates.chunked(256).forEach { dao.saveOverrides(it) }
                    if (failed == 0) {
                        // A reachable but unreadable audio file is not a deletion.
                        for (old in previousInFolder.values) {
                            if (old.documentKey in seen) entries.putIfAbsent(old.documentKey, old)
                        }
                        dao.clearFolderAudio(uri)
                    }
                    entries.values.chunked(256).forEach { dao.saveFolderAudio(it) }
                    dao.saveFolder(folder.copy(lastScan = if (failed == 0) System.currentTimeMillis() else folder.lastScan,
                        hasAccess = true))
                }
                report(when {
                    failed > 0 -> FolderScanPhase.PARTIAL
                    seen.isEmpty() -> FolderScanPhase.EMPTY
                    else -> FolderScanPhase.COMPLETE
                }, added, skipped, failed)
            } catch (e: CancellationException) {
                report(FolderScanPhase.CANCELLED)
                throw e
            } catch (e: SecurityException) {
                dao.setFolderAccess(uri, false)
                report(FolderScanPhase.ACCESS_LOST)
            } catch (_: Exception) {
                report(FolderScanPhase.FAILED, skipped = skipped, failed = failed + 1)
            }
        }
        refreshNow()
    }

    private fun treeReadGrants(): Map<Pair<String, String>, Uri> = context.contentResolver.persistedUriPermissions
        .mapNotNull { grant -> treeKey(grant.uri)?.takeIf { grant.isReadPermission }?.let { it to grant.uri } }.toMap()

    suspend fun indexPublished(uri: Uri): Track = withContext(Dispatchers.IO) {
        scanLock.withLock {
            val track = index.readMedia(uri) ?: error("Published audio is not indexed")
            storeIncoming(track.copy(documentUri = dao.track(track.id)?.documentUri))
        }
    }

    private suspend fun storeIncoming(raw: Track): Track = db.withTransaction {
        val updates = arrayListOf<MetadataOverride>()
        val adjusted = applyEdit(raw, dao.overrideFor(raw.id), updates)
        if (updates.isNotEmpty()) dao.saveOverrides(updates)
        dao.upsertTracks(listOf(adjusted))
        adjusted
    }

    private fun applyEdit(raw: Track, edit: MetadataOverride?, updates: MutableList<MetadataOverride>): Track {
        if (edit == null) return raw
        val previous = edit.originalTags()
        // Android's media index can lag behind a successful file write. Read embedded
        // values for the few edited files where their indexed tags disagree.
        val original = if (edit.fileBacked && raw.tags() != previous) index.embeddedTags(Uri.parse(raw.uri), previous) ?: previous
            else raw.tags()
        if (previous != original) {
            updates.add(edit.copy(originalTitle = original.title, originalArtist = original.artist, originalAlbum = original.album))
        }
        return raw.withTags(TrackTags(edit.title ?: original.title, edit.artist ?: original.artist, edit.album ?: original.album))
    }

    suspend fun toggleFavorite(id: String) {
        db.withTransaction {
            val item = Favorite(id)
            if (dao.isFavorite(id)) dao.deleteFavorite(item) else dao.addFavorite(item)
        }
    }

    suspend fun createPlaylist(name: String) = dao.createPlaylist(Playlist(name = playlistName(name)))
    internal suspend fun setPlaylistStar(id: Long, star: Boolean) {
        if (star) db.withTransaction { if (dao.playlistExists(id)) dao.starPlaylist(StarredPlaylist(id)) }
        else dao.unstarPlaylists(listOf(id))
    }
    internal suspend fun managePlaylists(ids: Set<Long>, removeStarsOnly: Boolean) = db.withTransaction {
        ids.toList().chunked(300).forEach {
            if (removeStarsOnly) dao.unstarPlaylists(it) else dao.deletePlaylists(it)
        }
    }
    suspend fun renamePlaylist(id: Long, name: String) = dao.renamePlaylist(id, playlistName(name))
    suspend fun deletePlaylist(id: Long) = dao.deletePlaylist(id)
    suspend fun removeFromPlaylist(id: Long, trackId: String) = dao.removeFromPlaylist(id, trackId)
    suspend fun addToPlaylist(id: Long, trackId: String) {
        db.withTransaction {
            if (dao.playlistExists(id)) dao.addToPlaylist(PlaylistEntry(id, trackId, dao.nextPosition(id)))
        }
    }

    private fun playlistName(input: String) = input.trim().also { require(it.isNotEmpty() && it.length <= 80) }

    companion object {
        private val pagingConfig = PagingConfig(pageSize = 48, prefetchDistance = 12, maxSize = 240, enablePlaceholders = false)
        private val indexedConfig = PagingConfig(pageSize = 48, prefetchDistance = 12, maxSize = 240,
            enablePlaceholders = true, jumpThreshold = 144)
    }
}

internal class WrongFolder : IllegalArgumentException()

private val MEDIA_DOCUMENT_AUTHORITIES = setOf("com.android.externalstorage.documents",
    "com.android.providers.media.documents", "com.android.providers.downloads.documents")
