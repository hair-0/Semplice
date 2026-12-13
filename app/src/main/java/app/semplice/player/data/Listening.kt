package app.semplice.player.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "listening_days", primaryKeys = ["roundId", "day"], indices = [Index("day")])
internal data class ListeningDay(val roundId: String, val day: Long, val mediaId: String, val title: String,
    val artist: String, val album: String, val elapsed: Long, val plays: Int)

internal data class ListeningTotal(val label: String, val elapsed: Long, val plays: Int)

@Dao internal interface ListeningDao {
    @Upsert suspend fun save(value: ListeningDay)
    @Query("""SELECT COALESCE(i.display,CASE :groupBy WHEN 'artist' THEN artist WHEN 'album' THEN album WHEN 'day' THEN CAST(day AS TEXT)
        ELSE title END) AS label, SUM(elapsed) AS elapsed, SUM(plays) AS plays FROM listening_days
        LEFT JOIN info_links l ON l.trackId=mediaId AND l.kind=UPPER(:groupBy)
        LEFT JOIN info_entities i ON i.uid=l.uid
        WHERE day BETWEEN :since AND :through GROUP BY COALESCE(l.uid,CASE :groupBy WHEN 'artist' THEN artist WHEN 'album' THEN album || char(31) || artist
        WHEN 'day' THEN CAST(day AS TEXT) ELSE mediaId END) ORDER BY elapsed DESC, label""")
    fun totals(since: Long, groupBy: String, through: Long = Long.MAX_VALUE): Flow<List<ListeningTotal>>
    @Query("DELETE FROM listening_days") suspend fun clear()
}
