package app.semplice.player.sources

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "music_sources")
data class MusicSource(@PrimaryKey val id: String, val name: String, val installedAt: Long)

@Entity(
    tableName = "source_tracks",
    primaryKeys = ["sourceId", "id"],
    foreignKeys = [
        ForeignKey(entity = MusicSource::class, parentColumns = ["id"], childColumns = ["sourceId"],
            onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("sourceId", "title")],
)
data class CatalogTrack(
    val sourceId: String,
    val id: String,
    val title: String,
    val artist: String,
    val downloadUrl: String,
    val mimeType: String,
)

data class CatalogItem(
    val sourceId: String,
    val sourceName: String,
    val id: String,
    val title: String,
    val artist: String,
    val downloadUrl: String,
    val mimeType: String,
)
data class SourceSummary(val id: String, val name: String, val count: Int)

@Dao
interface CatalogDao {
    @Query("""
        SELECT s.id, s.name, COUNT(t.id) AS count FROM music_sources s
        LEFT JOIN source_tracks t ON s.id = t.sourceId
        GROUP BY s.id ORDER BY s.name COLLATE NOCASE
    """)
    fun sources(): Flow<List<SourceSummary>>

    @Query("""
        SELECT t.*, s.name AS sourceName FROM source_tracks t
        INNER JOIN music_sources s ON s.id = t.sourceId
        WHERE (:sourceId = '' OR t.sourceId = :sourceId)
            AND (:pattern = '' OR t.title LIKE :pattern ESCAPE '\' OR t.artist LIKE :pattern ESCAPE '\')
        ORDER BY t.title COLLATE NOCASE, t.sourceId, t.id
    """)
    fun search(sourceId: String, pattern: String): PagingSource<Int, CatalogItem>

    @Upsert
    suspend fun saveSource(source: MusicSource)

    @Insert
    suspend fun saveTracks(tracks: List<CatalogTrack>)

    @Query("DELETE FROM source_tracks WHERE sourceId = :id")
    suspend fun clearTracks(id: String)

    @Query("DELETE FROM music_sources WHERE id = :id")
    suspend fun remove(id: String)
}
