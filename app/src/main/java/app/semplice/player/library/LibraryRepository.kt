package app.semplice.player.library

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import app.semplice.player.data.SempliceDatabase
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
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
    private val mutableScanningFolders = MutableStateFlow(emptySet<String>())
    val scanningFolders = mutableScanningFolders.asStateFlow()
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
                    if (folder.uri !in treeGrants && folder.hasAccess) dao.setFolderAccess(folder.uri, false)
                }
                val activeFolders = folderRows.filter { it.hasAccess && it.uri in treeGrants }.mapTo(hashSetOf()) { it.uri }
                val folderRefs = dao.folderAudio().filter { it.folderUri in activeFolders }.groupBy { it.trackId }
                val overrides = dao.overrides().associateBy { it.trackId }
                val overrideUpdates = arrayListOf<MetadataOverride>()
                val volumes = index.volumes()
                val found = mutableMapOf<String, Track>()
                val scannedVolumes = mutableSetOf<String>()
                for (volume in volumes) {
                    val items = runCatching { index.readVolume(volume) }.getOrNull() ?: continue
                    scannedVolumes.add(volume)
                    for (item in items) {
                        val raw = item.copy(documentUri = previous[item.id]?.documentUri)
                        found[item.id] = applyEdit(raw, overrides[item.id], overrideUpdates)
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
                mutableScan.value = ScanState(failed = scannedVolumes.size < volumes.size)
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

    internal suspend fun addFolder(uri: Uri, expected: String? = null) = withContext(Dispatchers.IO) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && DocumentsContract.isTreeUri(uri))
        if (expected != null && uri.toString() != expected) throw WrongFolder()
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        scanLock.withLock {
            val old = dao.folder(uri.toString())
            val folder = (old ?: MusicFolder(uri.toString(), folderIndex.name(uri))).copy(hasAccess = true)
            dao.saveFolder(folder)
        }
        rescanFolder(uri.toString())
    }

    internal suspend fun removeFolder(uri: String) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            dao.removeFolder(uri)
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        refreshNow()
    }

    internal suspend fun rescanFolder(uri: String) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            val folder = dao.folder(uri) ?: return@withLock
            if (uri !in treeReadGrants()) {
                dao.setFolderAccess(uri, false)
                throw SecurityException("Folder grant missing")
            }
            mutableScanningFolders.update { it + uri }
            try {
                val known = dao.indexRows().associateBy { it.id }
                val idsByDocument = buildMap {
                    dao.folderAudio().forEach { put(it.documentKey, it.trackId) }
                    known.values.forEach { track ->
                        track.documentUri?.let { documentKey(Uri.parse(it)) }?.let { put(it, track.id) }
                        documentKey(Uri.parse(track.uri))?.let { put(it, track.id) }
                    }
                }
                val tracks = LinkedHashMap<String, Track>()
                val entries = LinkedHashMap<String, FolderAudio>()
                folderIndex.scan(Uri.parse(uri), folder.name) { doc, parent ->
                    val key = documentKey(doc) ?: return@scan
                    if (key in entries) return@scan
                    val audio = try {
                        index.readDocument(doc)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IllegalArgumentException) {
                        return@scan // A file labeled audio need not actually be playable.
                    } catch (_: IOException) {
                        return@scan
                    }
                    val id = idsByDocument[key] ?: audio.id
                    val old = known[id]
                    val source = audio.copy(id = id, documentUri = old?.documentUri,
                        dateAdded = old?.dateAdded ?: audio.dateAdded,
                        folder = audio.folder.ifBlank { parent },
                        folderKey = if (audio.folder.isNotBlank()) audio.folderKey else "tree:$uri:$parent")
                    tracks[id] = source
                    entries[key] = FolderAudio(uri, key, doc.toString(), id)
                }
                val overrides = dao.overrides().associateBy { it.trackId }
                val updates = arrayListOf<MetadataOverride>()
                val indexed = tracks.values.map { applyEdit(it, overrides[it.id], updates) }
                db.withTransaction {
                    indexed.chunked(256).forEach { dao.upsertTracks(it) }
                    updates.chunked(256).forEach { dao.saveOverrides(it) }
                    dao.clearFolderAudio(uri)
                    entries.values.chunked(256).forEach { dao.saveFolderAudio(it) }
                    dao.saveFolder(folder.copy(lastScan = System.currentTimeMillis(), hasAccess = true))
                }
            } catch (e: SecurityException) {
                dao.setFolderAccess(uri, false)
                throw e
            } finally {
                mutableScanningFolders.update { it - uri }
            }
        }
        refreshNow()
    }

    private fun treeReadGrants(): Set<String> = context.contentResolver.persistedUriPermissions
        .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }.mapTo(hashSetOf()) { it.uri.toString() }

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
