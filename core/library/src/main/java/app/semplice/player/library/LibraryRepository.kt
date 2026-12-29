package app.semplice.player.library

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.data.RecordingDetails
import app.semplice.player.sempliceGraph
import app.semplice.player.data.ScanExclusion
import app.semplice.player.data.ListMode
import app.semplice.player.data.ListRank
import app.semplice.player.data.OnlineFavorite
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class FolderScanPhase { SCANNING, COMPLETE, EMPTY, PARTIAL, ACCESS_LOST, CANCELLED, FAILED }
internal data class FolderScanReport(
    val phase: FolderScanPhase, val added: Int = 0, val skipped: Int = 0, val failed: Int = 0,
)

internal class PlaylistSelectionChanged : IllegalStateException()

class LibraryRepository(
    private val context: Context,
    private val db: SempliceDatabase,
) {
    private val dao = db.library()
    internal val folderGrants by lazy { FolderGrants(context) }
    private val index = MediaIndex(context)
    private val folderIndex = FolderIndex(context.contentResolver)
    private val scanLock = Mutex()
    private val mutablePermission = MutableStateFlow(index.hasAudioPermission())
    val hasPermission = mutablePermission.asStateFlow()
    val audioPermission: String get() = MediaIndex.audioPermission
    val count = dao.count()
    val favorites = dao.favoriteIds().map(List<String>::toSet)
    val playlists = dao.playlists()
    internal fun alarmAvailable(track: String) = dao.alarmAvailable(track)
    val folders = dao.musicFolders()
    internal val folderCounts = dao.folderCounts().map { rows -> rows.associate { it.folderUri to it.count } }
    internal val removedCount = dao.hiddenCount()
    // ICU's first conversion may load large tables. Never initialize them in composition
    // or in a paging source factory, which can run more than once for a single query.
    private suspend fun patternFor(query: String): String = if (query.isBlank()) ""
        else withContext(Dispatchers.Default) { searchPattern(query) }

    private fun <T> matching(query: String, observe: (String) -> Flow<T>): Flow<T> =
        if (query.isBlank()) observe("") else flow { emitAll(observe(patternFor(query))) }

    internal fun removedSongs(query: String) = matching(query, dao::removedSongs)
    private val mutableFolderReports = MutableStateFlow(emptyMap<String, FolderScanReport>())
    internal val folderReports = mutableFolderReports.asStateFlow()
    private val mutableMetadataChanges = MutableSharedFlow<Track>(extraBufferCapacity = 8)
    internal val metadataChanges = mutableMetadataChanges.asSharedFlow()
    fun playlistMembers(playlist: Long) = dao.playlistMemberIds(playlist).map(List<String>::toSet)

    private val organization = db.organizing()
    internal val exclusions = organization.exclusions().map(::effectiveExclusions)

    internal suspend fun addExclusion(uri: Uri) = withContext(Dispatchers.IO) {
        require(treeKey(uri) != null)
        scanLock.withLock { organization.saveExclusion(ScanExclusion(uri.toString(), folderIndex.name(uri))) }
        refreshNow()
    }

    internal suspend fun setExclusion(rule: ScanExclusion, enabled: Boolean) {
        scanLock.withLock { organization.saveExclusion(rule.copy(enabled = enabled)) }
        refreshNow()
    }

    internal suspend fun removeExclusion(rule: ScanExclusion) {
        require(!rule.key.startsWith("preset:"))
        scanLock.withLock { organization.deleteExclusion(rule.key) }
        refreshNow()
    }

    /** Reconciles known source grants, never discovers songs or walks a directory. */
    suspend fun refreshNow() = withContext(Dispatchers.IO) {
        scanLock.withLock {
            val permission = index.hasAudioPermission()
            mutablePermission.value = permission
            val hidden = dao.hiddenSongs().mapTo(hashSetOf()) { it.id }
            val directGrants = context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(hashSetOf()) { it.uri.toString() }
            val published = dao.publishedIds().toHashSet()
            val grants = treeReadGrants()
            val rules = ScanRules(organization.exclusionRows(), context.contentResolver)
            val activeFolders = dao.folderRows().mapNotNull { folder ->
                val key = treeKey(Uri.parse(folder.uri))
                if (key !in grants) {
                    if (folder.hasAccess) dao.setFolderAccess(folder.uri, false)
                    null
                } else folder.uri.takeIf { folder.hasAccess }
            }.toHashSet()
            var after = ""
            while (true) {
                currentCoroutineContext().ensureActive()
                val known = dao.indexPage(after)
                if (known.isEmpty()) break
                val refs = dao.refsFor(known.map(Track::id)).filter { it.folderUri in activeFolders }.groupBy { it.trackId }
                val readableMedia = hashMapOf<Uri, Boolean>()
                fun readableAlias(uri: Uri) = readableMedia.getOrPut(uri) { index.isDocumentReadable(uri) }
                val changes = known.mapNotNull { track ->
                    val original = Uri.parse(track.uri)
                    val direct = track.documentUri?.let(Uri::parse)?.takeIf {
                        (it.toString() in directGrants || treeKey(it) in grants) && readableAlias(it)
                    }?.takeUnless {
                        rules.blocks(track.folder, it.authority, listOfNotNull(documentId(it)), it)
                    }
                    val folderDocument = refs[track.id].orEmpty().firstNotNullOfOrNull { ref ->
                        val uri = Uri.parse(ref.documentUri)
                        val ids = ancestorIds(ref.ancestorIds).ifEmpty { listOfNotNull(documentId(uri), treeKey(Uri.parse(ref.folderUri))?.second) }
                        ref.documentUri.takeUnless { rules.blocks(track.folder, uri.authority, ids, uri) }?.let(Uri::parse)
                    }
                    val location = when {
                        track.id in hidden || track.id.startsWith("plugin:") -> null
                        (track.ownedByApp || track.id in published) && original.authority == android.provider.MediaStore.AUTHORITY &&
                            readableAlias(original) -> original
                        direct != null -> direct
                        folderDocument != null -> folderDocument
                        else -> null
                    }
                    // Keep a known writable MediaStore alias only while explicitly admitted and accessible.
                    val usable = if (location != null && permission && original.authority == android.provider.MediaStore.AUTHORITY &&
                        location != original && readableAlias(original)) original else location
                    track.copy(uri = usable?.toString() ?: track.uri, available = usable != null).takeUnless { it == track }
                }
                if (changes.isNotEmpty()) db.withTransaction { dao.upsertTracks(changes) }
                after = known.last().id
            }
        }
    }

    internal fun selectionCount(selection: TrackSelection) = with(selection) {
        matching(query) { pattern ->
            when {
                filter == TrackFilter.PLAYLIST -> dao.playlistMatches(key.toLong(), pattern, scope)
                byLanguage -> dao.languageCount(filter.name, key, pattern, scope, titles, mains, subs)
                pattern.isEmpty() && filter == TrackFilter.ALL -> count
                else -> dao.matches(filter.name, key, pattern, scope)
            }
        }
    }

    fun tracks(selection: TrackSelection, initialOffset: Int? = null): Flow<PagingData<Track>> =
        matching(selection.query) { pattern -> trackPages(selection, initialOffset, pattern) }

    private fun trackPages(selection: TrackSelection, initialOffset: Int?, pattern: String): Flow<PagingData<Track>> {
        val indexable = selection.indexed
        // Room can seek to an absolute row in filtered results and playlists too. A
        // rail/locate jump needs placeholders or an offset past the first page is lost.
        val seekable = indexable || initialOffset != null
        return Pager(if (seekable) indexedConfig else pagingConfig, initialKey = initialOffset) {
            when {
                indexable && selection.order == TrackOrder.TITLE -> dao.indexedTitle()
                indexable && selection.order == TrackOrder.RECENT -> dao.indexedRecent()
                indexable -> dao.indexedArtist()
                selection.filter == TrackFilter.PLAYLIST -> dao.playlistTracks(selection.key.toLong(), selection.order.name,
                    selection.scope, pattern)
                selection.byLanguage -> with(selection) { dao.languageTracks(filter.name, key, pattern,
                    order.name, scope, titles, mains, subs) }
                else -> dao.tracks(selection.filter.name, selection.key, pattern, selection.order.name, selection.scope)
            }
        }.flow
    }

    fun alphabet(order: TrackOrder): Flow<Map<String, Int>> =
        (if (order == TrackOrder.ARTIST) dao.artistBuckets() else dao.titleBuckets()).map(::alphabetPositions)

    internal fun collectionAlphabet(selection: TrackSelection): Flow<Map<String, Int>> =
        matching(selection.query) { pattern ->
            val buckets = if (selection.filter == TrackFilter.PLAYLIST)
                dao.playlistSections(selection.key.toLong(), pattern, selection.scope)
            else dao.trackSections(selection.filter.name, selection.key, pattern, selection.scope)
            buckets.map { alphabetPositions(it) - "-" }
        }

    fun groups(filter: TrackFilter) = dao.groups(filter.name)

    suspend fun queueTracks(selection: TrackSelection): List<Track> = with(selection) {
        when {
            indexed && order == TrackOrder.TITLE -> dao.titleQueue()
            indexed && order == TrackOrder.RECENT -> dao.recentQueue()
            indexed -> dao.artistQueue()
            filter == TrackFilter.PLAYLIST -> dao.playlistTracksForQueue(key.toLong(), order.name, scope, patternFor(query))
            byLanguage -> dao.languageQueue(filter.name, key, patternFor(query), order.name, scope, titles, mains, subs)
            else -> dao.tracksForQueue(filter.name, key, patternFor(query), order.name, scope)
        }
    }

    /** Callers requesting a page never materialize IDs from the rest of the library. */
    internal suspend fun selectionIds(selection: TrackSelection, limit: Int = -1, offset: Int = 0): List<String> = with(selection) {
        require(limit >= -1 && offset >= 0)
        when {
            limit == 0 -> emptyList()
            indexed && order == TrackOrder.TITLE -> dao.titleIds(limit, offset)
            indexed && order == TrackOrder.RECENT -> dao.recentIds(limit, offset)
            indexed -> dao.artistIds(limit, offset)
            filter == TrackFilter.PLAYLIST -> dao.playlistOrder(key.toLong(), order.name, scope, patternFor(query), limit, offset)
            byLanguage -> dao.languageOrder(filter.name, key, patternFor(query), order.name, scope, titles, mains, subs, limit, offset)
            else -> dao.orderedIds(filter.name, key, patternFor(query), order.name, scope, limit, offset)
        }
    }

    suspend fun rankOf(id: String, selection: TrackSelection): Int {
        if (!selection.indexed) return selectionIds(selection).indexOf(id)
        return when (selection.order) {
            TrackOrder.TITLE -> dao.titleRank(id)
            TrackOrder.ARTIST -> dao.artistRank(id)
            TrackOrder.RECENT -> dao.recentRank(id)
            TrackOrder.CUSTOM -> null
        } ?: -1
    }

    suspend fun availableByIds(ids: List<String>): Map<String, Track> =
        ids.distinct().chunked(500).flatMap { dao.availableTracks(it) }.associateBy { it.id }

    fun observeTrack(id: String) = dao.observeTrack(id)
    internal suspend fun grantedTreeDocument(id: String): Uri? = grantedTreeDocument(id, null)
    private suspend fun grantedTreeDocument(id: String, only: Uri?): Uri? = withContext(Dispatchers.IO) {
        val granted = folderGrants.music(only).filter { only == null || treeKey(only) == treeKey(it.uri) }
            .sortedByDescending { it.isWritePermission }
        if (granted.isEmpty()) return@withContext null
        val track = dao.track(id) ?: return@withContext null
        val original = Uri.parse(track.documentUri ?: track.uri)
        val doc = if (original.authority == MediaStore.AUTHORITY) runCatching { MediaStore.getDocumentUri(context, original) }.getOrNull() else original
        if (doc != null) {
            val key = runCatching { DocumentsContract.getDocumentId(doc) }.getOrNull()
            if (key != null) for (grant in granted) {
                if (grant.uri.authority != doc.authority) continue
                val root = DocumentsContract.getTreeDocumentId(grant.uri)
                if (doc.authority == EXTERNAL_STORAGE_DOCUMENTS) {
                    val childId = externalTreeChildId(root, key) ?: continue
                    return@withContext DocumentsContract.buildDocumentUriUsingTree(grant.uri, childId)
                }
                val child = DocumentsContract.buildDocumentUriUsingTree(grant.uri, key)
                val inside = runCatching { DocumentsContract.isChildDocument(context.contentResolver,
                    DocumentsContract.buildDocumentUriUsingTree(grant.uri, root), child) }.getOrDefault(false)
                if (inside) return@withContext child
            }
        }
        val active = granted.mapNotNull { treeKey(it.uri) }.toHashSet()
        dao.folderDocuments(id).firstNotNullOfOrNull { value ->
            val child = Uri.parse(value)
            child.takeIf { treeKey(it) in active && (only == null || treeKey(it) == treeKey(only)) }
        }
    }

    internal suspend fun grantWriteFolder(id: String, tree: Uri): Uri? = withContext(Dispatchers.IO) {
        var target: Uri? = null
        folderGrants.authorizeMusic(tree, requireWrite = true) {
            target = grantedTreeDocument(id, tree)
            val track = dao.track(id)
            if (target == null || track == null || !context.sempliceGraph.fileTags.sameFile(track, requireNotNull(target))) {
                target = null
                false
            } else true
        }
        target
    }

    internal suspend fun track(id: String) = dao.track(id)
    internal suspend fun originalTags(id: String): TrackTags? =
        dao.overrideFor(id)?.originalTags() ?: dao.track(id)?.tags()

    internal data class MetadataSnapshot(
        val uri: String,
        val tags: TrackTags,
        val override: MetadataOverride?,
        val details: RecordingDetails?,
    )

    /**
     * Restore the exact original strings, including longer legacy names. A scan, a manual edit or
     * a change to recording details between checking history and applying it invalidates the undo.
     * Deleting the history entry must commit in the same Room transaction as the restored tags.
     */
    internal suspend fun restoreMetadata(id: String, expected: MetadataSnapshot, before: MetadataSnapshot,
        removeHistory: suspend () -> Unit) = withContext(Dispatchers.IO) {
        require(before.uri == expected.uri && (before.override == null || before.override.trackId == id) &&
            (before.details == null || before.details.trackId == id))
        val restored = scanLock.withLock {
            db.withTransaction {
                val current = checkNotNull(dao.track(id))
                check(expected == MetadataSnapshot(current.uri, current.tags(), dao.overrideFor(id),
                    organization.recordingDetailsNow(id)))
                if (before.override == null) dao.removeOverride(id) else dao.saveOverrides(listOf(before.override))
                if (before.details == null) organization.deleteRecordingDetails(id)
                else organization.saveRecordingDetails(before.details)
                val result = current.withTags(before.tags)
                dao.upsertTracks(listOf(result))
                removeHistory()
                result
            }
        }
        mutableMetadataChanges.emit(restored)
    }

    /** Take the scan lock before entering Room, just as a rescan does. Never hold Room while awaiting the lock. */
    internal suspend fun saveReviewedMetadata(expected: Track, previous: RecordingDetails?, tags: TrackTags,
        details: RecordingDetails): Boolean {
        require(details.trackId == expected.id)
        return storeMetadata(expected.id, tags, false, null, expected, previous, details) != null
    }

    internal suspend fun saveMetadata(id: String, tags: TrackTags?, written: Boolean = false, writtenFields: Set<String>? = null): Track? =
        storeMetadata(id, tags, written, writtenFields)

    internal suspend fun commitFile(state: FileCommit) {
        checkNotNull(storeMetadata(state.id, state.tags, true, state.fields, commit = state))
    }

    private suspend fun storeMetadata(id: String, tags: TrackTags?, written: Boolean, writtenFields: Set<String>?,
        expected: Track? = null, previous: RecordingDetails? = null, details: RecordingDetails? = null,
        commit: FileCommit? = null): Track? =
        withContext(Dispatchers.IO) {
            scanLock.withLock {
                db.withTransaction {
                    val old = dao.track(id) ?: return@withTransaction null
                    if (expected != null) {
                        if (!expected.sameContentAs(old) || !old.available || organization.recordingDetailsNow(id) != previous)
                            return@withTransaction null
                        organization.saveRecordingDetails(requireNotNull(details))
                        if (tags == old.tags()) return@withTransaction old
                    }
                    if (commit != null) {
                        check(commit.sourceUri == null || old.uri == commit.sourceUri)
                        if (commit.year != null || commit.number != null) {
                            val prior = organization.recordingDetailsNow(id)
                            organization.saveRecordingDetails(RecordingDetails(id,
                                commit.year ?: prior?.releaseYear, commit.number ?: prior?.trackNumber, prior?.source ?: "file"))
                        }
                    }
                    val updated = commit?.size?.takeIf { it > 0 }?.let { old.copy(size = it) } ?: old
                    if (written && writtenFields?.isEmpty() == true) {
                        if (updated != old) dao.upsertTracks(listOf(updated))
                        return@withTransaction updated
                    }
                    val saved = dao.overrideFor(id)
                    val original = saved?.originalTags() ?: old.tags()
                    if (tags == null) {
                        if (saved?.fileBacked == true) dao.saveOverrides(listOf(saved.copy(title = null, artist = null, album = null)))
                        else dao.removeOverride(id)
                        organization.deleteRecordingDetails(id)
                    }
                    // Recovery can run after a newer local edit. Advance its file baseline without
                    // clearing a newer display value or silently turning it into a disk edit.
                    val newer = commit?.before?.fields()?.filter { (key, before) ->
                        val current = old.tags().fields()[key]
                        before != current && tags?.fields()?.get(key) != current
                    }?.keys.orEmpty()
                    val next = if (tags == null) original else tags.normalized().let { normal ->
                        // Never trim, truncate or override fields not approved in a partial edit.
                        fun use(field: String, source: String, incoming: String, cleaned: String) = when {
                            written && writtenFields != null && field !in writtenFields -> source
                            expected != null && source == incoming -> source
                            else -> cleaned
                        }
                        TrackTags(use("TITLE", old.title, tags.title, normal.title),
                            use("ARTIST", old.artist, tags.artist, normal.artist),
                            use("ALBUM", old.album, tags.album, normal.album))
                    }.also { edit ->
                        require(edit.title.isNotBlank())
                        fun wrote(field: String) = written && (writtenFields == null || field in writtenFields)
                        fun localOverride(field: String, value: String, current: String, base: String, prior: String?) = when {
                            field in newer -> current
                            written -> if (wrote(field)) null else prior
                            expected == null -> value
                            value == current -> prior
                            else -> value.takeUnless { it == base }
                        }
                        if (!written || writtenFields == null || writtenFields.isNotEmpty()) {
                            dao.saveOverrides(listOf(MetadataOverride(id,
                                localOverride("TITLE", edit.title, old.title, original.title, saved?.title),
                                localOverride("ARTIST", edit.artist, old.artist, original.artist, saved?.artist),
                                localOverride("ALBUM", edit.album, old.album, original.album, saved?.album),
                                if (wrote("TITLE")) edit.title else original.title,
                                if (wrote("ARTIST")) edit.artist else original.artist, if (wrote("ALBUM")) edit.album else original.album,
                                written || saved?.fileBacked == true)))
                        }
                    }
                    val visible = if (newer.isEmpty()) next else TrackTags(
                        if ("TITLE" in newer) old.title else next.title,
                        if ("ARTIST" in newer) old.artist else next.artist,
                        if ("ALBUM" in newer) old.album else next.album)
                    updated.withTags(visible).also { dao.upsertTracks(listOf(it)) }
                }
            }
        }.also { changed -> if (changed != null) mutableMetadataChanges.emit(changed) }

    private fun persistAudioGrant(resolver: ContentResolver, uri: Uri) {
        val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            resolver.takePersistableUriPermission(uri, readWrite)
        } catch (_: SecurityException) {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun releaseAudioGrant(resolver: ContentResolver, uri: Uri) {
        val permission = resolver.persistedUriPermissions.firstOrNull { it.uri == uri } ?: return
        val read = if (permission.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0
        val write = if (permission.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0
        resolver.releasePersistableUriPermission(uri, read or write)
    }

    suspend fun importDocument(uri: Uri) = importDocument(uri, null)

    /** Regranting a track must never silently add a different file with a similar name. */
    internal suspend fun importDocument(uri: Uri, expectedTrackId: String?) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            require(uri.scheme == ContentResolver.SCHEME_CONTENT)
            val resolver = context.contentResolver
            val alreadyGranted = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
            persistAudioGrant(resolver, uri)
            try {
                val rules = ScanRules(organization.exclusionRows(), context.contentResolver)
                val ids = listOfNotNull(documentId(uri))
                if (rules.blocks("", uri.authority, ids, uri)) throw ExcludedAudio()
                var track = index.readDocument(uri)
                if (rules.blocks(track.folder, uri.authority, ids)) throw ExcludedAudio()
                val knownDoc = documentKey(uri)?.let { key ->
                    dao.refByDocument(key)?.trackId
                        ?: dao.admittedDocuments().firstOrNull { item -> item.documentUri?.let { documentKey(Uri.parse(it)) } == key }?.id
                }
                if (knownDoc != null) track = track.copy(id = knownDoc)
                if (expectedTrackId != null && track.id != expectedTrackId) throw WrongAudio()
                val previous = dao.track(track.id)
                db.withTransaction {
                    dao.unhide(track.id, documentKey(uri).orEmpty())
                    storeIncoming(track.copy(dateAdded = previous?.dateAdded ?: track.dateAdded))
                }
                val oldDocument = previous?.documentUri
                if (oldDocument != null && oldDocument != uri.toString()) {
                    runCatching { releaseAudioGrant(resolver, Uri.parse(oldDocument)) }
                }
            } catch (e: Exception) {
                if (!alreadyGranted) runCatching {
                    releaseAudioGrant(resolver, uri)
                }
                throw e
            }
        }
    }

    internal suspend fun authorizeFolder(uri: Uri, expected: String?): String = withContext(Dispatchers.IO) {
        val key = requireNotNull(treeKey(uri))
        if (expected != null && treeKey(Uri.parse(expected)) != key) throw WrongFolder()
        scanLock.withLock {
            val oldGrant = treeReadGrants()[key]
            val old = dao.folderRows().firstOrNull { treeKey(Uri.parse(it.uri)) == key }
            val folder = (old ?: MusicFolder(uri.toString(), folderIndex.name(oldGrant ?: uri))).copy(hasAccess = true)
            folderGrants.authorizeMusic(uri, requireWrite = false) {
                dao.saveFolder(folder)
                true
            }
            folder.uri
        }
    }

    internal suspend fun removeFolder(uri: String) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            dao.removeFolder(uri)
            val grant = treeReadGrants()[treeKey(Uri.parse(uri))]
            if (grant != null) try {
                folderGrants.removeMusic(grant)
            } catch (canceled: CancellationException) { throw canceled }
            catch (_: SecurityException) { /* Already revoked by the provider. */ }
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
                val previousInFolder = dao.folderContents(uri).associateBy { it.documentKey }
                val idsByDocument = dao.admittedDocuments().mapNotNull { track ->
                    track.documentUri?.let { documentKey(Uri.parse(it)) }?.let { it to track.id }
                }.toMap()
                val hidden = dao.hiddenSongs()
                val hiddenIds = hidden.mapTo(hashSetOf()) { it.id }
                val hiddenDocs = hidden.associateBy { it.documentKey }
                var added = 0
                val tracks = LinkedHashMap<String, Track>()
                val entries = LinkedHashMap<String, FolderAudio>()
                val seen = HashSet<String>()
                val rules = ScanRules(organization.exclusionRows(), context.contentResolver)
                folderIndex.scanTree(grant, folder.name, onIssue = { failed++ }, skip = { path, lineage ->
                    rules.blocks(path, grant.authority, lineage).also { if (it) skipped++ }
                }) { doc, parent, lineage ->
                    val docKey = documentKey(doc) ?: run { failed++; return@scanTree }
                    if (!seen.add(docKey)) return@scanTree
                    // Re-authorizing a removed folder or adding an overlapping tree may
                    // create a new usable source. Retain it without bringing the song back.
                    hiddenDocs[docKey]?.let { removed ->
                        entries[docKey] = FolderAudio(uri, docKey, doc.toString(), removed.id, Json.encodeToString(lineage))
                        skipped++
                        return@scanTree
                    }
                    val audio = try {
                        index.readDocument(doc)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: UnsupportedAudioDocument) {
                        skipped++
                        return@scanTree
                    } catch (_: Exception) {
                        currentCoroutineContext().ensureActive()
                        failed++
                        return@scanTree
                    }
                    if (rules.blocks(audio.folder, doc.authority, lineage)) { skipped++; return@scanTree }
                    val id = previousInFolder[docKey]?.trackId ?: idsByDocument[docKey] ?: dao.refByDocument(docKey)?.trackId ?: audio.id
                    if (id in hiddenIds) {
                        entries[docKey] = FolderAudio(uri, docKey, doc.toString(), id, Json.encodeToString(lineage))
                        skipped++
                        return@scanTree
                    }
                    val old = dao.track(id)
                    if (!tracks.containsKey(id) && old?.available != true) added++
                    val source = audio.copy(id = id, documentUri = old?.documentUri,
                        dateAdded = old?.dateAdded ?: audio.dateAdded,
                        folder = audio.folder.ifBlank { parent },
                        folderKey = if (audio.folder.isNotBlank()) audio.folderKey else "tree:$uri:$parent")
                    tracks[id] = source
                    entries[docKey] = FolderAudio(uri, docKey, doc.toString(), id, Json.encodeToString(lineage))
                }
                if (key !in treeReadGrants()) throw SecurityException("Folder grant was revoked")
                val overrides = tracks.keys.chunked(300).flatMap { dao.editsFor(it) }.associateBy { it.trackId }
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

    private fun treeReadGrants(): Map<Pair<String, String>, Uri> = folderGrants.music()
        .mapNotNull { grant -> treeKey(grant.uri)?.let { it to grant.uri } }.toMap()

    /** Keep the user's existing tags, visibility and folder relationships during picture repair. */
    internal suspend fun refreshEmbeddedCover(track: Track) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            val current = dao.track(track.id)?.takeIf { it.uri == track.uri } ?: return@withLock
            val indexed = index.readMedia(Uri.parse(current.uri)) ?: return@withLock
            dao.upsertTracks(listOf(current.copy(size = indexed.size, dateModified = indexed.dateModified)))
        }
    }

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

    internal suspend fun sourceDocuments(id: String) = dao.refsFor(listOf(id))

    val hiddenSongs = dao.hidden()
    internal suspend fun hideTrack(track: Track) = scanLock.withLock {
        require(!track.id.startsWith("plugin:"))
        db.withTransaction {
            val current = checkNotNull(dao.track(track.id))
            check(current.available)
            val key = documentKey(Uri.parse(current.documentUri ?: current.uri))
                ?: dao.folderDocuments(current.id).firstOrNull()?.let { documentKey(Uri.parse(it)) }.orEmpty()
            dao.hide(HiddenSong(current.id, key, current.title))
            dao.markUnavailable(current.id)
        }
    }
    // A scan must never observe an intermediate state with two identities for a renamed document.
    internal suspend fun renameSource(track: Track, tree: Uri?, move: suspend () -> Uri): Track = scanLock.withLock {
        check(track.sameContentAs(dao.track(track.id)))
        val refs = dao.refsFor(listOf(track.id))
        val media = Uri.parse(track.uri).authority == MediaStore.AUTHORITY
        if (!media || !track.ownedByApp && track.documentUri != null) {
            check(tree != null && treeKey(tree) in treeReadGrants())
        }
        val moved = move()
        if (media && refs.isEmpty() && track.documentUri == null) return@withLock track
        val document = if (moved.authority == MediaStore.AUTHORITY)
            requireNotNull(MediaStore.getDocumentUri(context, moved)) else moved
        val newId = DocumentsContract.getDocumentId(document)
        fun remap(old: Uri): Uri {
            if (old.authority != document.authority) return document
            if (!DocumentsContract.isTreeUri(old)) return document
            val child = if (document.authority == EXTERNAL_STORAGE_DOCUMENTS)
                externalTreeChildId(DocumentsContract.getTreeDocumentId(old), newId) ?: error("Outside granted tree")
                else newId
            return DocumentsContract.buildDocumentUriUsingTree(old, child)
        }
        val next = track.copy(uri = if (media) track.uri else document.toString(),
            documentUri = when {
                track.documentUri == null && refs.isNotEmpty() -> null
                tree != null -> remap(tree).toString()
                else -> null
            })
        db.withTransaction {
            val replacements = refs.map { ref ->
                val uri = remap(Uri.parse(ref.documentUri))
                val key = requireNotNull(documentKey(uri))
                check(dao.refByDocument(key)?.trackId.let { it == null || it == track.id })
                ref.copy(documentUri = uri.toString(), documentKey = key)
            }
            dao.clearDocumentRefs(track.id)
            if (replacements.isNotEmpty()) dao.saveFolderAudio(replacements)
            dao.upsertTracks(listOf(next))
        }
        next
    }.also { if (it != track) mutableMetadataChanges.emit(it) }

    internal suspend fun deletedFile(track: Track) = withContext(Dispatchers.IO) {
        scanLock.withLock {
            db.withTransaction {
                val live = dao.track(track.id) ?: return@withTransaction
                check(live.uri == track.uri && live.documentUri == track.documentUri)
                dao.markUnavailable(track.id)
                dao.clearDocumentRefs(track.id)
                dao.clearPlaylistRefs(track.id)
                dao.clearPublication(track.id)
                db.downloads().fileRemoved(track.id)
                dao.deleteFavorite(Favorite(track.id))
                dao.removeOverride(track.id)
                organization.deleteRecordingDetails(track.id)
                dao.clearRemoved(listOf(track.id))
                dao.deleteTrack(track.id)
            }
            context.sempliceGraph.covers.updateSource(track.id, null)
            track.documentUri?.let(Uri::parse)?.takeUnless(DocumentsContract::isTreeUri)?.let {
                runCatching { releaseAudioGrant(context.contentResolver, it) }
            }
        }
    }
    internal suspend fun restoreHidden(song: HiddenSong) = restoreHidden(setOf(song.id))

    /** Probe only the requested entries. Leave failures in the removed list with a repair action. */
    internal suspend fun restoreHidden(ids: Set<String>): Map<String, SourceProblem> = withContext(Dispatchers.IO) {
        scanLock.withLock {
            val resolver = context.contentResolver
            val direct = resolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(hashSetOf()) { it.uri.toString() }
            val trees = treeReadGrants()
            val active = dao.folderRows().filter { it.hasAccess && treeKey(Uri.parse(it.uri)) in trees }
                .mapTo(hashSetOf()) { it.uri }
            val rules = ScanRules(organization.exclusionRows(), resolver)
            val published = dao.publishedIds().toSet()
            val failures = mutableMapOf<String, SourceProblem>()
            ids.chunked(128).forEach { batch ->
                val refs = dao.refsFor(batch).filter { it.folderUri in active }.groupBy { it.trackId }
                val tracks = dao.removedTracks(batch).associateBy { it.id }
                val restored = mutableListOf<Track>()
                for (id in batch) {
                    currentCoroutineContext().ensureActive()
                    val track = tracks[id]
                    if (track == null || id.startsWith("plugin:")) {
                        failures[id] = SourceProblem.MISSING
                        continue
                    }
                    val original = Uri.parse(track.uri)
                    val locations = buildList {
                        if ((track.ownedByApp || id in published) && original.authority == MediaStore.AUTHORITY) {
                            add(original to emptyList<String>())
                        }
                        track.documentUri?.takeIf { it in direct }?.let {
                            val uri = Uri.parse(it)
                            add(uri to listOfNotNull(documentId(uri)))
                        }
                        refs[id].orEmpty().forEach { ref ->
                            val uri = Uri.parse(ref.documentUri)
                            add(uri to (ancestorIds(ref.ancestorIds) + listOfNotNull(documentId(uri))))
                        }
                    }
                    var problem = SourceProblem.ACCESS
                    val source = locations.firstOrNull { (uri, lineage) ->
                        val issue = if (rules.blocks(track.folder, uri.authority, lineage, uri)) SourceProblem.EXCLUDED
                            else resolver.checkAudioSource(uri)
                        if (issue != null) problem = issue
                        issue == null
                    }
                    if (source == null) failures[id] = problem
                    else restored += track.copy(uri = source.first.toString(), available = true)
                }
                if (restored.isNotEmpty()) db.withTransaction {
                    dao.upsertTracks(restored)
                    dao.clearRemoved(restored.map { it.id })
                }
            }
            failures
        }
    }

    suspend fun toggleFavorite(id: String) {
        db.withTransaction {
            val item = Favorite(id)
            if (dao.isFavorite(id)) dao.deleteFavorite(item) else dao.addFavorite(item)
        }
    }

    suspend fun createPlaylist(name: String) = dao.createPlaylist(Playlist(name = playlistName(name)))
    /** Save exactly the displayed order. Reject the entire snapshot if a member disappeared. */
    internal suspend fun createSelectionPlaylist(name: String, ids: List<String>): Long = db.withTransaction {
        require(ids.isNotEmpty())
        val target = createPlaylist(name)
        for (start in ids.indices step 500) {
            currentCoroutineContext().ensureActive()
            val page = ids.subList(start, minOf(start + 500, ids.size))
            if (dao.countAvailable(page) != page.size) throw PlaylistSelectionChanged()
            val inserted = dao.addPlaylistEntries(page.mapIndexed { offset, id ->
                PlaylistEntry(target, id, start + offset)
            })
            // A duplicate across pages is rejected by the compound primary key.
            if (inserted.any { it == -1L }) throw PlaylistSelectionChanged()
        }
        target
    }

    internal suspend fun setPlaylistStar(id: Long, star: Boolean) {
        if (star) db.withTransaction { if (dao.playlistExists(id)) dao.starPlaylist(StarredPlaylist(id)) }
        else dao.unstarPlaylists(listOf(id))
    }
    internal suspend fun managePlaylists(ids: Set<Long>, removeStarsOnly: Boolean) = db.withTransaction {
        ids.chunked(300).forEach { page ->
            if (removeStarsOnly) {
                dao.unstarPlaylists(page)
            } else {
                val scopes = page.map { "track:PLAYLIST:$it" }
                organization.clearRankScopes(scopes)
                organization.clearModes(scopes)
                organization.removeRanks(listOf("playlists:local", "playlists:starred"), page.map(Long::toString))
                dao.deletePlaylists(page)
            }
        }
    }
    suspend fun renamePlaylist(id: Long, name: String) = dao.renamePlaylist(id, playlistName(name))
    suspend fun deletePlaylist(id: Long) = managePlaylists(setOf(id), removeStarsOnly = false)
    suspend fun removeFromPlaylist(id: Long, trackId: String) = removePlaylistMembers(id, setOf(trackId))

    internal suspend fun removePlaylistMembers(id: Long, tracks: Set<String>) = db.withTransaction {
        tracks.chunked(500).forEach {
            dao.removePlaylistMembers(id, it)
            organization.removeRanks(listOf("track:PLAYLIST:$id"), it)
        }
    }
    internal suspend fun savePlayingToPlaylist(song: app.semplice.player.playback.QueueSong, playlist: Long?, name: String?) = db.withTransaction {
        val id = playlist ?: dao.createPlaylist(Playlist(name = playlistName(requireNotNull(name))))
        require(dao.playlistExists(id))
        val online = app.semplice.player.plugins.onlineMediaId(song.id)
        if (online != null) {
            val uri = Uri.Builder().scheme("semplice-plugin").authority(online.providerId).appendPath(online.sourceId).appendPath(online.trackId).build()
            dao.insertMissingTracks(listOf(Track(id = song.id, uri = uri.toString(), title = song.title, artist = song.artist,
                album = song.album, available = false)))
        } else require(dao.track(song.id) != null)
        dao.addToPlaylist(PlaylistEntry(id, song.id, dao.nextPosition(id)))
    }
    suspend fun addToPlaylist(id: Long, trackId: String) {
        db.withTransaction {
            val track = dao.track(trackId)
            check(dao.playlistExists(id) && track != null &&
                (track.available || app.semplice.player.plugins.onlineMediaId(track.id) != null))
            dao.addToPlaylist(PlaylistEntry(id, trackId, dao.nextPosition(id)))
        }
    }

    internal suspend fun addBatchToPlaylist(id: Long?, name: String?, selection: TrackSelection,
        selected: Set<String>): Pair<Int, Int> = db.withTransaction {
        val rows = selectionIds(selection).filter { it in selected }
        if (rows.isEmpty() || rows.size != selected.size) throw PlaylistSelectionChanged()
        if (id == null && rows.none { it.startsWith("plugin:") }) {
            createSelectionPlaylist(requireNotNull(name), rows)
            return@withTransaction rows.size to 0
        }
        val playlistId = id ?: createPlaylist(requireNotNull(name))
        require(dao.playlistExists(playlistId))
        val start = dao.nextPosition(playlistId)
        var added = 0
        for (page in rows.indices step 500) {
            currentCoroutineContext().ensureActive()
            val entries = rows.subList(page, minOf(page + 500, rows.size)).mapIndexed { index, track ->
                PlaylistEntry(playlistId, track, start + page + index)
            }
            added += dao.addPlaylistEntries(entries).count { it >= 0 }
        }
        added to (rows.size - added)
    }

    internal fun ranks(scope: String) = organization.ranks(scope)
    internal fun mode(scope: String) = organization.mode(scope)
    internal suspend fun setOrder(scope: String, order: TrackOrder) = organization.saveMode(ListMode(scope, order.name))
    internal suspend fun togglePin(scope: String, item: String) = db.withTransaction {
        val old = organization.rankRows(scope).firstOrNull { it.itemId == item } ?: ListRank(scope, item)
        organization.saveRanks(listOf(old.copy(pinned = !old.pinned)))
    }
    internal suspend fun reorder(scope: String, ids: List<String>) = db.withTransaction {
        val old = organization.rankRows(scope).associateBy { it.itemId }
        val distinct = ids.distinct()
        val positions = distinct.withIndex().associate { it.value to it.index }
        val updated = (old.keys + distinct).map { id ->
            (old[id] ?: ListRank(scope, id)).copy(position = positions[id])
        }
        updated.chunked(300).forEach { organization.saveRanks(it) }
        setOrder(scope, TrackOrder.CUSTOM)
    }

    internal val onlineFavorites = organization.onlineFavorites()
    internal suspend fun favoriteBatch(ids: List<String>, online: List<OnlineFavorite>) = db.withTransaction {
        ids.distinct().chunked(300).forEach { dao.addFavorites(dao.availableTracks(it).map { row -> Favorite(row.id) }) }
        online.distinctBy { it.key }.chunked(300).forEach { organization.saveOnlineFavorites(it) }
    }
    internal suspend fun removeOnlineFavorite(item: OnlineFavorite) =
        organization.deleteOnlineFavorite(item.provider, item.video, item.part)

    private fun playlistName(input: String) = input.trim().also { require(it.isNotEmpty() && it.length <= 80) }

    companion object {
        private val pagingConfig = PagingConfig(pageSize = 48, prefetchDistance = 12, maxSize = 240, enablePlaceholders = false)
        private val indexedConfig = PagingConfig(pageSize = 48, prefetchDistance = 12, maxSize = 240,
            enablePlaceholders = true, jumpThreshold = 144)
    }
}

internal class WrongFolder : IllegalArgumentException()
