package app.semplice.player.library

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

private const val ALARM_LOCAL =
    "t.available = 1 AND t.uri GLOB 'content://?*' AND t.id NOT LIKE 'plugin:%'"

private const val INDEXED_TITLE = "FROM tracks WHERE available = 1 ORDER BY titleSort, id"
private const val INDEXED_ARTIST = "FROM tracks WHERE available = 1 ORDER BY artistSort, titleSort, id"
private const val INDEXED_RECENT = "FROM tracks WHERE available = 1 ORDER BY dateAdded DESC, titleSort, id"

private const val TRACKS_FROM = """
    FROM tracks LEFT JOIN list_ranks r ON r.scope = :scope AND r.itemId = tracks.id
    WHERE available = 1
    AND (:kind != 'ALBUM' OR COALESCE((SELECT uid FROM info_links WHERE trackId=tracks.id AND kind='ALBUM'),albumKey) = :key)
    AND (:kind != 'ARTIST' OR COALESCE((SELECT uid FROM info_links WHERE trackId=tracks.id AND kind='ARTIST'),artist) = :key)
    AND (:kind != 'FOLDER' OR folderKey = :key)
    AND (:kind != 'FAVORITES' OR id IN (SELECT trackId FROM favorites))
    AND (:pattern = '' OR title LIKE :pattern ESCAPE '\' OR artist LIKE :pattern ESCAPE '\'
        OR searchKey LIKE :pattern ESCAPE '\' OR album LIKE :pattern ESCAPE '\'
        OR EXISTS (SELECT 1 FROM info_links l JOIN info_entities i ON i.uid=l.uid
            WHERE l.trackId=tracks.id AND i.aliases LIKE :pattern ESCAPE '\'))
"""
private const val TRACK_ORDER = """
    ORDER BY COALESCE(r.pinned, 0) DESC,
        CASE WHEN :sort = 'CUSTOM' AND r.position IS NULL THEN 1 ELSE 0 END,
        CASE WHEN :sort = 'CUSTOM' THEN r.position END,
        CASE WHEN :sort = 'RECENT' THEN dateAdded END DESC,
        CASE WHEN :sort = 'ARTIST' THEN artistSort END,
        titleSort, id
"""
private const val TRACKS_SQL = "SELECT tracks.* " + TRACKS_FROM + TRACK_ORDER
private const val BY_LANGUAGE = """
    AND tracks.id IN (SELECT trackId FROM track_languages
        WHERE (:titles = '' OR instr(:titles, '|' || titleTag || '|') > 0 OR instr(:titles, '|' || extraTag || '|') > 0)
        AND (:mains = '' OR instr(:mains, '|' || lyricTag || '|') > 0)
        AND (:subs = '' OR instr(:subs, '|' || subTag || '|') > 0))
"""
private const val LANGUAGE_SQL = "SELECT tracks.* " + TRACKS_FROM + BY_LANGUAGE + TRACK_ORDER
private const val PLAYLIST_FROM = """
    FROM playlist_entries AS e
    INNER JOIN tracks AS t ON t.id = e.trackId
    LEFT JOIN list_ranks r ON r.scope = :scope AND r.itemId = t.id
    WHERE e.playlistId = :playlistId AND (t.available = 1 OR t.id LIKE 'plugin:%')
    AND (:pattern = '' OR t.title LIKE :pattern ESCAPE '\' OR t.artist LIKE :pattern ESCAPE '\'
        OR t.searchKey LIKE :pattern ESCAPE '\' OR t.album LIKE :pattern ESCAPE '\'
        OR EXISTS (SELECT 1 FROM info_links l JOIN info_entities i ON i.uid=l.uid
            WHERE l.trackId=t.id AND i.aliases LIKE :pattern ESCAPE '\'))
"""
private const val PLAYLIST_ORDER = """
    ORDER BY COALESCE(r.pinned, 0) DESC,
        CASE WHEN :sort = 'CUSTOM' AND r.position IS NULL THEN 1 ELSE 0 END,
        CASE WHEN :sort = 'CUSTOM' THEN COALESCE(r.position, e.position) END,
        t.titleSort, t.id
"""

private const val PLAYLIST_SQL = "SELECT t.* " + PLAYLIST_FROM + PLAYLIST_ORDER
private const val ID_PAGE = " LIMIT :limit OFFSET :offset"

// Use exactly the same tie breakers as the full-library index, including the final ID.
// A missing or unavailable target returns null rather than the first position.
private const val RANK_TITLE = """
    SELECT (SELECT count(*) FROM tracks t WHERE t.available=1
        AND (t.titleSort,t.id)<(a.titleSort,a.id))
    FROM tracks a WHERE a.id=:id AND a.available=1
"""
private const val RANK_ARTIST = """
    SELECT (SELECT count(*) FROM tracks t WHERE t.available=1
        AND (t.artistSort,t.titleSort,t.id)<(a.artistSort,a.titleSort,a.id))
    FROM tracks a WHERE a.id=:id AND a.available=1
"""
private const val RANK_RECENT = """
    SELECT (SELECT count(*) FROM tracks t WHERE t.available=1 AND t.dateAdded>a.dateAdded) +
        (SELECT count(*) FROM tracks t WHERE t.available=1 AND t.dateAdded=a.dateAdded
        AND (t.titleSort,t.id)<(a.titleSort,a.id))
    FROM tracks a WHERE a.id=:id AND a.available=1
"""

// Pinned items form a prefix. Count them for offsets, without assigning them a letter.
private const val COLLECTION_BUCKETS = """
    SELECT CASE WHEN r.pinned = 1 THEN '-' ELSE substr(titleSort, 1, 1) END AS bucket,
        COUNT(*) AS count
"""

@Dao
interface LibraryDao {
    @Query(RANK_TITLE) suspend fun titleRank(id: String): Int?
    @Query(RANK_ARTIST) suspend fun artistRank(id: String): Int?
    @Query(RANK_RECENT) suspend fun recentRank(id: String): Int?

    @Query("SELECT * FROM tracks WHERE id > :after ORDER BY id LIMIT 256")
    suspend fun indexPage(after: String): List<Track>
    @Query("SELECT * FROM folder_audio WHERE trackId IN (:ids)")
    suspend fun refsFor(ids: List<String>): List<FolderAudio>
    @Query("DELETE FROM folder_audio WHERE trackId = :id") suspend fun clearDocumentRefs(id: String)
    @Query("DELETE FROM published_downloads WHERE trackKey = :id") suspend fun clearPublication(id: String)
    @Query("DELETE FROM playlist_entries WHERE trackId = :id") suspend fun clearPlaylistRefs(id: String)
    @Query("DELETE FROM tracks WHERE id = :id") suspend fun deleteTrack(id: String)
    @Query("""SELECT a.folderUri, COUNT(DISTINCT a.trackId) AS count FROM folder_audio a
        JOIN tracks t ON t.id = a.trackId WHERE t.available = 1 GROUP BY a.folderUri""")
    fun folderCounts(): Flow<List<FolderCount>>
    @Query("SELECT * FROM folder_audio WHERE folderUri = :folder")
    suspend fun folderContents(folder: String): List<FolderAudio>
    @Query("SELECT * FROM folder_audio WHERE documentKey = :key LIMIT 1")
    suspend fun refByDocument(key: String): FolderAudio?
    @Query("SELECT id, documentUri FROM tracks WHERE documentUri IS NOT NULL")
    suspend fun admittedDocuments(): List<AdmittedDocument>
    @Query("SELECT * FROM metadata_overrides WHERE trackId IN (:ids)")
    suspend fun editsFor(ids: List<String>): List<MetadataOverride>
    @Query("SELECT * FROM hidden_songs")
    suspend fun hiddenSongs(): List<HiddenSong>
    @Query("SELECT * FROM hidden_songs ORDER BY title COLLATE NOCASE")
    fun hidden(): Flow<List<HiddenSong>>
    @Query("SELECT COUNT(*) FROM hidden_songs")
    fun hiddenCount(): Flow<Int>
    @Query("""SELECT h.id, h.title, COALESCE(t.artist, '') AS artist, COALESCE(t.folder, '') AS folder
        FROM hidden_songs h LEFT JOIN tracks t ON t.id = h.id
        WHERE :pattern = '' OR h.title LIKE :pattern ESCAPE '\' OR t.searchKey LIKE :pattern ESCAPE '\'
            OR t.folder LIKE :pattern ESCAPE '\'
        ORDER BY t.titleSort, h.title COLLATE NOCASE, h.id""")
    fun removedSongs(pattern: String): Flow<List<RemovedSong>>
    @Query("SELECT t.* FROM tracks t INNER JOIN hidden_songs h ON t.id = h.id WHERE t.id IN (:ids)")
    suspend fun removedTracks(ids: List<String>): List<Track>
    @Query("DELETE FROM hidden_songs WHERE id IN (:ids)")
    suspend fun clearRemoved(ids: List<String>)
    @Upsert suspend fun hide(song: HiddenSong)
    @Query("DELETE FROM hidden_songs WHERE id = :id OR (:key != '' AND documentKey = :key)")
    suspend fun unhide(id: String, key: String)
    @Query("UPDATE tracks SET available = 0 WHERE id = :id")
    suspend fun markUnavailable(id: String)

    @Query("SELECT * " + INDEXED_TITLE)
    fun indexedTitle(): PagingSource<Int, Track>
    @Query("SELECT * " + INDEXED_TITLE)
    suspend fun titleQueue(): List<Track>
    @Query("SELECT id " + INDEXED_TITLE + ID_PAGE)
    suspend fun titleIds(limit: Int = -1, offset: Int = 0): List<String>

    @Query("SELECT * " + INDEXED_ARTIST)
    fun indexedArtist(): PagingSource<Int, Track>
    @Query("SELECT * " + INDEXED_ARTIST)
    suspend fun artistQueue(): List<Track>
    @Query("SELECT id " + INDEXED_ARTIST + ID_PAGE)
    suspend fun artistIds(limit: Int = -1, offset: Int = 0): List<String>

    @Query("SELECT * " + INDEXED_RECENT)
    fun indexedRecent(): PagingSource<Int, Track>
    @Query("SELECT * " + INDEXED_RECENT)
    suspend fun recentQueue(): List<Track>
    @Query("SELECT id " + INDEXED_RECENT + ID_PAGE)
    suspend fun recentIds(limit: Int = -1, offset: Int = 0): List<String>

    @Query("""SELECT substr(titleSort, 1, 1) AS bucket, COUNT(*) AS count FROM tracks
        WHERE available = 1 GROUP BY bucket ORDER BY bucket""")
    fun titleBuckets(): Flow<List<AlphabetBucket>>

    @Query("""SELECT substr(artistSort, 1, 1) AS bucket, COUNT(*) AS count FROM tracks
        WHERE available = 1 GROUP BY bucket ORDER BY bucket""")
    fun artistBuckets(): Flow<List<AlphabetBucket>>

    @Query(LANGUAGE_SQL)
    fun languageTracks(kind: String, key: String, pattern: String, sort: String, scope: String,
        titles: String, mains: String, subs: String): PagingSource<Int, Track>

    @Query(LANGUAGE_SQL)
    suspend fun languageQueue(kind: String, key: String, pattern: String, sort: String, scope: String,
        titles: String, mains: String, subs: String): List<Track>

    @Query("SELECT tracks.id " + TRACKS_FROM + BY_LANGUAGE + TRACK_ORDER + ID_PAGE)
    suspend fun languageOrder(kind: String, key: String, pattern: String, sort: String, scope: String,
        titles: String, mains: String, subs: String,
        limit: Int = -1, offset: Int = 0): List<String>

    @Query("SELECT COUNT(*) " + TRACKS_FROM + BY_LANGUAGE)
    fun languageCount(kind: String, key: String, pattern: String, scope: String,
        titles: String, mains: String, subs: String): Flow<Int>

    @Query("SELECT COUNT(*) " + TRACKS_FROM)
    fun matches(kind: String, key: String, pattern: String, scope: String): Flow<Int>

    @Query(TRACKS_SQL)
    fun tracks(kind: String, key: String, pattern: String, sort: String, scope: String): PagingSource<Int, Track>

    @Query(TRACKS_SQL)
    suspend fun tracksForQueue(kind: String, key: String, pattern: String, sort: String, scope: String): List<Track>

    @Query("SELECT tracks.id " + TRACKS_FROM + TRACK_ORDER + ID_PAGE)
    suspend fun orderedIds(kind: String, key: String, pattern: String, sort: String, scope: String,
        limit: Int = -1, offset: Int = 0): List<String>

    @Query("SELECT t.id " + PLAYLIST_FROM + PLAYLIST_ORDER + ID_PAGE)
    suspend fun playlistOrder(playlistId: Long, sort: String, scope: String, pattern: String,
        limit: Int = -1, offset: Int = 0): List<String>
    @Query("SELECT COUNT(*) " + PLAYLIST_FROM)
    fun playlistMatches(playlistId: Long, pattern: String, scope: String): Flow<Int>

    @Query(PLAYLIST_SQL)
    fun playlistTracks(playlistId: Long, sort: String, scope: String, pattern: String = ""): PagingSource<Int, Track>

    @Query(COLLECTION_BUCKETS + TRACKS_FROM + "GROUP BY bucket ORDER BY bucket")
    fun trackSections(kind: String, key: String, pattern: String, scope: String): Flow<List<AlphabetBucket>>

    @Query(COLLECTION_BUCKETS + PLAYLIST_FROM + "GROUP BY bucket ORDER BY bucket")
    fun playlistSections(playlistId: Long, pattern: String, scope: String): Flow<List<AlphabetBucket>>

    @Query("SELECT trackId FROM playlist_entries WHERE playlistId = :playlistId")
    fun playlistMemberIds(playlistId: Long): Flow<List<String>>

    @Query(PLAYLIST_SQL)
    suspend fun playlistTracksForQueue(playlistId: Long, sort: String = "CUSTOM", scope: String = "track:PLAYLIST:$playlistId",
        pattern: String = ""): List<Track>

    @Query("""
        SELECT
            COALESCE(l.uid, CASE :kind WHEN 'ALBUM' THEN albumKey WHEN 'ARTIST' THEN artist ELSE folderKey END) AS id,
            MIN(COALESCE(i.display, CASE :kind WHEN 'ALBUM' THEN album WHEN 'ARTIST' THEN artist ELSE folder END)) AS name,
            COUNT(*) AS count, MIN(tracks.id) AS sampleTrackId
        FROM tracks LEFT JOIN info_links l ON l.trackId=tracks.id AND l.kind=:kind
        LEFT JOIN info_entities i ON i.uid=l.uid WHERE available = 1
        GROUP BY 1
        ORDER BY name COLLATE NOCASE, id
    """)
    fun groups(kind: String): Flow<List<LibraryGroup>>

    @Query("SELECT COUNT(*) FROM tracks WHERE available = 1")
    fun count(): Flow<Int>

    @Query("SELECT * FROM tracks WHERE id = :id")
    fun observeTrack(id: String): Flow<Track?>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun track(id: String): Track?

    @Query("SELECT * FROM tracks WHERE available = 1 AND id IN (:ids)")
    suspend fun availableTracks(ids: List<String>): List<Track>

    @Query("SELECT COUNT(*) FROM tracks WHERE available = 1 AND id IN (:ids)")
    suspend fun countAvailable(ids: List<String>): Int

    @Query("SELECT trackKey FROM published_downloads")
    suspend fun publishedIds(): List<String>

    @Query("SELECT * FROM tracks")
    suspend fun indexRows(): List<Track>

    @Upsert
    suspend fun upsertIndexedTracks(tracks: List<Track>)

    suspend fun upsertTracks(tracks: List<Track>) {
        upsertIndexedTracks(tracks.map { row ->
            val key = searchFields(row.title, row.artist, row.album)
            if (row.searchKey == key && row.titleSort.isNotEmpty() && row.artistSort.isNotEmpty()) row
            else row.copy(searchKey = key, titleSort = alphabetSortKey(row.title), artistSort = alphabetSortKey(row.artist))
        })
    }

    @Query("SELECT * FROM metadata_overrides")
    suspend fun overrides(): List<MetadataOverride>

    @Query("SELECT * FROM metadata_overrides WHERE trackId = :trackId")
    suspend fun overrideFor(trackId: String): MetadataOverride?

    @Upsert
    suspend fun saveOverrides(values: List<MetadataOverride>)

    @Query("DELETE FROM metadata_overrides WHERE trackId = :trackId")
    suspend fun removeOverride(trackId: String)

    @Query("SELECT * FROM music_folders ORDER BY name COLLATE NOCASE, uri")
    fun musicFolders(): Flow<List<MusicFolder>>

    @Query("SELECT * FROM music_folders")
    suspend fun folderRows(): List<MusicFolder>

    @Query("SELECT * FROM music_folders WHERE uri = :uri")
    suspend fun folder(uri: String): MusicFolder?

    @Upsert
    suspend fun saveFolder(folder: MusicFolder)

    @Query("UPDATE music_folders SET hasAccess = :granted WHERE uri = :uri AND hasAccess != :granted")
    suspend fun setFolderAccess(uri: String, granted: Boolean)

    @Query("DELETE FROM music_folders WHERE uri = :uri")
    suspend fun removeFolder(uri: String)

    @Query("SELECT * FROM folder_audio ORDER BY folderUri, documentKey")
    suspend fun folderAudio(): List<FolderAudio>

    @Query("""SELECT a.documentUri FROM folder_audio a JOIN music_folders f ON a.folderUri = f.uri
        WHERE a.trackId = :id AND f.hasAccess = 1 ORDER BY a.folderUri""")
    suspend fun folderDocuments(id: String): List<String>

    @Query("DELETE FROM folder_audio WHERE folderUri = :uri")
    suspend fun clearFolderAudio(uri: String)

    @Upsert
    suspend fun saveFolderAudio(entries: List<FolderAudio>)

    @Query("SELECT trackId FROM favorites")
    fun favoriteIds(): Flow<List<String>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE trackId = :id)")
    suspend fun isFavorite(id: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE trackId=:id)")
    fun observeFavorite(id: String): Flow<Boolean>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addFavorite(favorite: Favorite)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addFavorites(favorites: List<Favorite>)

    @Delete
    suspend fun deleteFavorite(favorite: Favorite)

    @Query("""
        SELECT p.id, p.name, COUNT(t.id) AS count, (s.playlistId IS NOT NULL) AS starred,
            (SELECT song.id FROM playlist_entries cover
                JOIN tracks song ON song.id = cover.trackId AND (song.available = 1 OR song.id LIKE 'plugin:%')
                WHERE cover.playlistId = p.id ORDER BY cover.position LIMIT 1) AS coverTrackId
        FROM playlists p
        LEFT JOIN playlist_entries e ON p.id = e.playlistId
        LEFT JOIN tracks t ON e.trackId = t.id AND (t.available = 1 OR t.id LIKE 'plugin:%')
        LEFT JOIN starred_playlists s ON s.playlistId = p.id
        GROUP BY p.id ORDER BY p.name COLLATE NOCASE, p.id
    """)
    fun playlists(): Flow<List<PlaylistSummary>>

    @Query("""SELECT p.* FROM starred_playlists s JOIN playlists p ON p.id = s.playlistId
        WHERE EXISTS (SELECT 1 FROM playlist_entries e JOIN tracks t ON t.id = e.trackId
            WHERE e.playlistId = p.id AND (t.available = 1 OR t.id LIKE 'plugin:%'))
        ORDER BY p.name COLLATE NOCASE, p.id LIMIT 1""")
    fun firstStarredPlaylist(): Flow<Playlist?>

    @Query("""SELECT p.id, p.name, COUNT(t.id) AS count FROM playlists p
        LEFT JOIN playlist_entries e ON e.playlistId=p.id
        LEFT JOIN tracks t ON t.id=e.trackId AND """ + ALARM_LOCAL + """
        GROUP BY p.id ORDER BY p.name COLLATE NOCASE, p.id""")
    fun alarmPlaylists(): Flow<List<AlarmPlaylist>>

    @Query("""SELECT EXISTS(SELECT 1 FROM tracks t WHERE t.id=:track AND """ + ALARM_LOCAL + """)
        OR EXISTS(SELECT 1 FROM playlist_entries e JOIN tracks t ON e.trackId=t.id
            WHERE e.playlistId=:playlist AND """ + ALARM_LOCAL + ")")
    fun alarmAvailable(track: String?, playlist: Long?): Flow<Boolean>

    @Insert
    suspend fun createPlaylist(playlist: Playlist): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun starPlaylist(item: StarredPlaylist)

    @Query("DELETE FROM starred_playlists WHERE playlistId IN (:ids)")
    suspend fun unstarPlaylists(ids: List<Long>)

    @Query("DELETE FROM playlists WHERE id IN (:ids)")
    suspend fun deletePlaylists(ids: List<Long>)

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    suspend fun renamePlaylist(id: Long, name: String)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM playlists WHERE id = :id)")
    suspend fun playlistExists(id: Long): Boolean

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM playlist_entries WHERE playlistId = :id")
    suspend fun nextPosition(id: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addToPlaylist(entry: PlaylistEntry)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addPlaylistEntries(entries: List<PlaylistEntry>): List<Long>

    @Query("DELETE FROM playlist_entries WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeFromPlaylist(playlistId: Long, trackId: String)

    @Query("DELETE FROM playlist_entries WHERE playlistId = :playlistId AND trackId IN (:trackIds)")
    suspend fun removePlaylistMembers(playlistId: Long, trackIds: List<String>)
}
