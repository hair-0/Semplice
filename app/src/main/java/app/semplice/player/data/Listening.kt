package app.semplice.player.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "listening_days", primaryKeys = ["roundId", "day"], indices = [Index("day")])
internal data class ListeningDay(val roundId: String, val day: Long, val mediaId: String, val title: String,
    val artist: String, val album: String, val elapsed: Long, val plays: Int)

internal data class ListeningTotal(val label: String, val elapsed: Long, val plays: Int)

@Dao internal interface ListeningDao {
    @Upsert suspend fun save(value: ListeningDay)
    @Query("""SELECT CASE :groupBy WHEN 'artist' THEN artist WHEN 'album' THEN album WHEN 'day' THEN CAST(day AS TEXT)
        ELSE title END AS label, SUM(elapsed) AS elapsed, SUM(plays) AS plays FROM listening_days
        WHERE day >= :since GROUP BY CASE :groupBy WHEN 'artist' THEN artist WHEN 'album' THEN album
        WHEN 'day' THEN CAST(day AS TEXT) ELSE mediaId END ORDER BY elapsed DESC, label""")
    fun totals(since: Long, groupBy: String): Flow<List<ListeningTotal>>
    @Query("DELETE FROM listening_days") suspend fun clear()
}
