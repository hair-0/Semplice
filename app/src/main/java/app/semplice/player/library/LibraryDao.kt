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
    SELECT * FROM tracks WHERE available = 1
    AND (:kind != 'ALBUM' OR albumKey = :key)
    AND (:kind != 'ARTIST' OR artist = :key)
    AND (:kind != 'FOLDER' OR folderKey = :key)
    AND (:kind != 'FAVORITES' OR id IN (SELECT trackId FROM favorites))
    AND (:pattern = '' OR title LIKE :pattern ESCAPE '\' OR artist LIKE :pattern ESCAPE '\'
        OR album LIKE :pattern ESCAPE '\')
    ORDER BY CASE WHEN :sort = 'RECENT' THEN dateAdded END DESC,
        CASE WHEN :sort = 'ARTIST' THEN artist END COLLATE NOCASE,
        title COLLATE NOCASE, id
"""
private const val PLAYLIST_SQL = """
    SELECT t.* FROM playlist_entries AS e
    INNER JOIN tracks AS t ON t.id = e.trackId
    WHERE e.playlistId = :playlistId AND t.available = 1 ORDER BY e.position
"""

@Dao
interface LibraryDao {
    @Query(TRACKS_SQL)
    fun tracks(kind: String, key: String, pattern: String, sort: String): PagingSource<Int, Track>

    @Query(TRACKS_SQL)
    suspend fun tracksForQueue(kind: String, key: String, pattern: String, sort: String): List<Track>

    @Query(PLAYLIST_SQL)
    fun playlistTracks(playlistId: Long): PagingSource<Int, Track>

    @Query("SELECT trackId FROM playlist_entries WHERE playlistId = :playlistId")
    fun playlistMemberIds(playlistId: Long): Flow<List<String>>

    @Query(PLAYLIST_SQL)
    suspend fun playlistTracksForQueue(playlistId: Long): List<Track>

    @Query("""
        SELECT
            CASE :kind WHEN 'ALBUM' THEN albumKey WHEN 'ARTIST' THEN artist ELSE folderKey END AS id,
            MIN(CASE :kind WHEN 'ALBUM' THEN album WHEN 'ARTIST' THEN artist ELSE folder END) AS name,
            COUNT(*) AS count
        FROM tracks WHERE available = 1
        GROUP BY CASE :kind WHEN 'ALBUM' THEN albumKey WHEN 'ARTIST' THEN artist ELSE folderKey END
        ORDER BY name COLLATE NOCASE, id
    """)
    fun groups(kind: String): PagingSource<Int, LibraryGroup>

    @Query("SELECT COUNT(*) FROM tracks WHERE available = 1")
    fun count(): Flow<Int>

    @Query("SELECT * FROM tracks WHERE id = :id")
    fun observeTrack(id: String): Flow<Track?>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun track(id: String): Track?

    @Query("SELECT * FROM tracks WHERE available = 1 AND id IN (:ids)")
    suspend fun availableTracks(ids: List<String>): List<Track>

    @Query("SELECT * FROM tracks")
    suspend fun indexRows(): List<Track>

    @Upsert
    suspend fun upsertTracks(tracks: List<Track>)

    @Query("SELECT trackId FROM favorites")
    fun favoriteIds(): Flow<List<String>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE trackId = :id)")
    suspend fun isFavorite(id: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addFavorite(favorite: Favorite)

    @Delete
    suspend fun deleteFavorite(favorite: Favorite)

    @Query("""
        SELECT p.id, p.name, COUNT(t.id) AS count FROM playlists p
        LEFT JOIN playlist_entries e ON p.id = e.playlistId
        LEFT JOIN tracks t ON e.trackId = t.id AND t.available = 1
        GROUP BY p.id ORDER BY p.name COLLATE NOCASE, p.id
    """)
    fun playlists(): Flow<List<PlaylistSummary>>

    @Insert
    suspend fun createPlaylist(playlist: Playlist): Long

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

    @Query("DELETE FROM playlist_entries WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeFromPlaylist(playlistId: Long, trackId: String)
}
