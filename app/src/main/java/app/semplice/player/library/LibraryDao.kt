package app.semplice.player.library

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

private const val TRACKS_SQL = """
    SELECT tracks.* FROM tracks LEFT JOIN list_ranks r ON r.scope = :scope AND r.itemId = tracks.id
    WHERE available = 1
    AND (:kind != 'ALBUM' OR albumKey = :key)
    AND (:kind != 'ARTIST' OR artist = :key)
    AND (:kind != 'FOLDER' OR folderKey = :key)
    AND (:kind != 'FAVORITES' OR id IN (SELECT trackId FROM favorites))
    AND (:pattern = '' OR title LIKE :pattern ESCAPE '\' OR artist LIKE :pattern ESCAPE '\'
        OR searchKey LIKE :pattern ESCAPE '\' OR album LIKE :pattern ESCAPE '\')
    ORDER BY COALESCE(r.pinned, 0) DESC,
        CASE WHEN :sort = 'CUSTOM' AND r.position IS NULL THEN 1 ELSE 0 END,
        CASE WHEN :sort = 'CUSTOM' THEN r.position END,
        CASE WHEN :sort = 'RECENT' THEN dateAdded END DESC,
        CASE WHEN :sort = 'ARTIST' THEN artistSort END,
        titleSort, id
"""
private const val PLAYLIST_SQL = """
    SELECT t.* FROM playlist_entries AS e
    INNER JOIN tracks AS t ON t.id = e.trackId
    LEFT JOIN list_ranks r ON r.scope = :scope AND r.itemId = t.id
    WHERE e.playlistId = :playlistId AND (t.available = 1 OR t.id LIKE 'plugin:%') ORDER BY COALESCE(r.pinned, 0) DESC,
        CASE WHEN :sort = 'CUSTOM' AND r.position IS NULL THEN 1 ELSE 0 END,
        CASE WHEN :sort = 'CUSTOM' THEN COALESCE(r.position, e.position) END,
        t.titleSort, t.id
"""

@Dao
interface LibraryDao {
    @Query("SELECT * FROM tracks WHERE id > :after ORDER BY id LIMIT 256")
    suspend fun indexPage(after: String): List<Track>
    @Query("SELECT * FROM folder_audio WHERE trackId IN (:ids)")
    suspend fun refsFor(ids: List<String>): List<FolderAudio>
    @Query("DELETE FROM folder_audio WHERE trackId = :id") suspend fun clearDocumentRefs(id: String)
    @Query("DELETE FROM published_downloads WHERE trackKey = :id") suspend fun clearPublication(id: String)
    @Query("DELETE FROM playlist_entries WHERE trackId = :id") suspend fun clearPlaylistRefs(id: String)
    @Query("DELETE FROM tracks WHERE id = :id") suspend fun deleteTrack(id: String)
    @Query("SELECT * FROM folder_audio WHERE trackId = :id LIMIT 1")
    suspend fun parentRef(id: String): FolderAudio?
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
    @Upsert suspend fun hide(song: HiddenSong)
    @Query("DELETE FROM hidden_songs WHERE id = :id OR (:key != '' AND documentKey = :key)")
    suspend fun unhide(id: String, key: String)
    @Query("UPDATE tracks SET available = 0 WHERE id = :id")
    suspend fun markUnavailable(id: String)

    @Query("SELECT * FROM tracks WHERE available = 1 ORDER BY titleSort, id")
    fun indexedTitle(): PagingSource<Int, Track>

    @Query("SELECT * FROM tracks WHERE available = 1 ORDER BY artistSort, titleSort, id")
    fun indexedArtist(): PagingSource<Int, Track>

    @Query("SELECT * FROM tracks WHERE available = 1 ORDER BY dateAdded DESC, titleSort, id")
    fun indexedRecent(): PagingSource<Int, Track>

    @Query("""SELECT substr(titleSort, 1, 1) AS bucket, COUNT(*) AS count FROM tracks
        WHERE available = 1 GROUP BY bucket ORDER BY bucket""")
    fun titleBuckets(): Flow<List<AlphabetBucket>>

    @Query("""SELECT substr(artistSort, 1, 1) AS bucket, COUNT(*) AS count FROM tracks
        WHERE available = 1 GROUP BY bucket ORDER BY bucket""")
    fun artistBuckets(): Flow<List<AlphabetBucket>>

    @Query(TRACKS_SQL)
    fun tracks(kind: String, key: String, pattern: String, sort: String, scope: String): PagingSource<Int, Track>

    @Query(TRACKS_SQL)
    suspend fun tracksForQueue(kind: String, key: String, pattern: String, sort: String, scope: String): List<Track>

    @Query("SELECT id FROM (" + TRACKS_SQL + ")")
    suspend fun orderedIds(kind: String, key: String, pattern: String, sort: String, scope: String): List<String>

    @Query(PLAYLIST_SQL)
    fun playlistTracks(playlistId: Long, sort: String, scope: String): PagingSource<Int, Track>

    @Query("SELECT trackId FROM playlist_entries WHERE playlistId = :playlistId")
    fun playlistMemberIds(playlistId: Long): Flow<List<String>>

    @Query(PLAYLIST_SQL)
    suspend fun playlistTracksForQueue(playlistId: Long, sort: String = "CUSTOM", scope: String = "track:PLAYLIST:$playlistId"): List<Track>

    @Query("""
        SELECT
            CASE :kind WHEN 'ALBUM' THEN albumKey WHEN 'ARTIST' THEN artist ELSE folderKey END AS id,
            MIN(CASE :kind WHEN 'ALBUM' THEN album WHEN 'ARTIST' THEN artist ELSE folder END) AS name,
            COUNT(*) AS count, MIN(tracks.id) AS sampleTrackId
        FROM tracks WHERE available = 1
        GROUP BY CASE :kind WHEN 'ALBUM' THEN albumKey WHEN 'ARTIST' THEN artist ELSE folderKey END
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

    @Query("SELECT trackKey FROM published_downloads")
    suspend fun publishedIds(): List<String>

    @Query("SELECT * FROM tracks")
    suspend fun indexRows(): List<Track>

    @Upsert
    suspend fun upsertIndexedTracks(tracks: List<Track>)

    suspend fun upsertTracks(tracks: List<Track>) {
        upsertIndexedTracks(tracks.map { row ->
            val key = searchFields(row.title, row.artist, row.album)
            if (row.searchKey == key) row else row.copy(searchKey = key)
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
}
