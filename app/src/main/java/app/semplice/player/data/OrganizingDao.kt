package app.semplice.player.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "scan_exclusions")
data class ScanExclusion(@PrimaryKey val key: String, val label: String, val enabled: Boolean = true)

@Entity(tableName = "list_ranks", primaryKeys = ["scope", "itemId"])
@kotlinx.serialization.Serializable
data class ListRank(val scope: String, val itemId: String, val pinned: Boolean = false, val position: Int? = null)

@Entity(tableName = "list_modes")
@kotlinx.serialization.Serializable
data class ListMode(@PrimaryKey val scope: String, val order: String)

@Entity(tableName = "online_favorites", primaryKeys = ["provider", "video", "part"])
@kotlinx.serialization.Serializable
data class OnlineFavorite(val provider: String, val video: String, val part: String, val title: String,
    val artist: String, val album: String, val artwork: String?) {
    val key: String get() = "$provider:$video:$part"
}

@Entity(tableName = "search_history", primaryKeys = ["provider", "key"])
data class SearchRecord(val provider: String, val key: String, val text: String, val searchedAt: Long)

@Entity(tableName = "published_downloads", primaryKeys = ["sourceId", "trackId"])
data class PublishedDownload(
    val sourceId: String, val trackId: String, val trackKey: String,
    @androidx.room.ColumnInfo(defaultValue = "'UNKNOWN'") val coverState: String = "UNKNOWN",
    val coverUrl: String? = null, val coverToken: String? = null,
)

@Entity(tableName = "recording_details")
@kotlinx.serialization.Serializable
data class RecordingDetails(@PrimaryKey val trackId: String, val releaseYear: Int?, val trackNumber: Int?,
    val source: String)

@Dao
interface OrganizingDao {
    @Query("SELECT * FROM recording_details WHERE trackId = :id")
    fun recordingDetails(id: String): Flow<RecordingDetails?>
    @Query("SELECT * FROM recording_details WHERE trackId = :id")
    suspend fun recordingDetailsNow(id: String): RecordingDetails?
    @Query("SELECT * FROM recording_details WHERE trackId IN (:ids)")
    suspend fun recordingDetailsFor(ids: List<String>): List<RecordingDetails>
    @Upsert suspend fun saveRecordingDetails(item: RecordingDetails)
    @Query("DELETE FROM recording_details WHERE trackId = :id")
    suspend fun deleteRecordingDetails(id: String)
    @Query("SELECT * FROM scan_exclusions") fun exclusions(): Flow<List<ScanExclusion>>
    @Query("SELECT * FROM scan_exclusions") suspend fun exclusionRows(): List<ScanExclusion>
    @Upsert suspend fun saveExclusion(item: ScanExclusion)
    @Query("DELETE FROM scan_exclusions WHERE `key` = :key") suspend fun deleteExclusion(key: String)

    @Query("SELECT * FROM list_ranks WHERE scope = :scope") fun ranks(scope: String): Flow<List<ListRank>>
    @Query("SELECT * FROM list_ranks WHERE scope = :scope") suspend fun rankRows(scope: String): List<ListRank>
    @Query("SELECT * FROM list_modes WHERE scope = :scope") fun mode(scope: String): Flow<ListMode?>
    @Upsert suspend fun saveMode(mode: ListMode)
    @Upsert suspend fun saveRanks(ranks: List<ListRank>)
    @Query("DELETE FROM list_ranks WHERE scope IN (:scopes)")
    suspend fun clearRankScopes(scopes: List<String>)
    @Query("DELETE FROM list_ranks WHERE scope IN (:scopes) AND itemId IN (:ids)")
    suspend fun removeRanks(scopes: List<String>, ids: List<String>)
    @Query("DELETE FROM list_modes WHERE scope IN (:scopes)")
    suspend fun clearModes(scopes: List<String>)

    @Query("SELECT * FROM online_favorites WHERE provider IN ('bilibili','youtube')")
    fun onlineFavorites(): Flow<List<OnlineFavorite>>
    @Query("SELECT EXISTS(SELECT 1 FROM online_favorites WHERE provider=:provider AND video=:video AND part=:part)")
    fun observeOnlineFavorite(provider: String, video: String, part: String): Flow<Boolean>
    @Upsert suspend fun saveOnlineFavorites(rows: List<OnlineFavorite>)
    @Query("DELETE FROM online_favorites WHERE provider = :provider AND video = :video AND part = :part")
    suspend fun deleteOnlineFavorite(provider: String, video: String, part: String)

    @Query("SELECT * FROM search_history WHERE provider = :provider ORDER BY searchedAt DESC, `key` LIMIT 200")
    fun searchHistory(provider: String): Flow<List<SearchRecord>>
    @Upsert suspend fun saveSearch(record: SearchRecord)
    @Query("DELETE FROM search_history WHERE provider = :provider AND `key` IN (:keys)")
    suspend fun deleteSearches(provider: String, keys: List<String>)
    @Query("DELETE FROM search_history") suspend fun clearSearchHistory()
    @Query("SELECT COUNT(*) FROM search_history WHERE provider IN ('bilibili','youtube')") fun searchHistoryCount(): Flow<Int>
    @Query("""DELETE FROM search_history WHERE provider = :provider AND `key` NOT IN
        (SELECT `key` FROM search_history WHERE provider = :provider ORDER BY searchedAt DESC, `key` LIMIT 200)""")
    suspend fun pruneSearches(provider: String)

    @Query("SELECT trackKey FROM published_downloads WHERE sourceId = :source AND trackId = :id")
    suspend fun publishedTrack(source: String, id: String): String?
    @Upsert suspend fun savePublished(item: PublishedDownload)
    // Optimistic update: scanning must never recreate a publication deleted in another screen.
    @Query("""UPDATE published_downloads SET coverState=:state, coverUrl=:url, coverToken=:token
        WHERE sourceId=:source AND trackId=:id AND trackKey=:local AND coverState=:previous
        AND coverToken IS :oldToken""")
    suspend fun updateCover(source: String, id: String, local: String, previous: String, oldToken: String?,
        state: String, url: String?, token: String?): Int
    @Query("SELECT * FROM published_downloads WHERE sourceId=:source AND trackId=:id")
    suspend fun publication(source: String, id: String): PublishedDownload?
    @Query("SELECT * FROM published_downloads WHERE sourceId IN ('plugin:bilibili','plugin:youtube')")
    fun coverPublications(): Flow<List<PublishedDownload>>
    @Query("SELECT * FROM published_downloads WHERE coverState='PENDING' AND coverToken IS NOT NULL")
    suspend fun pendingCovers(): List<PublishedDownload>
    @Query("""UPDATE published_downloads SET coverState=:state, coverToken=NULL
        WHERE coverToken=:token AND coverState='PENDING'""")
    suspend fun finishCover(token: String, state: String)
}
