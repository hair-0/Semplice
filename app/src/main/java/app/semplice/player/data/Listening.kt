package app.semplice.player.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "listening_days", primaryKeys = ["roundId", "day"], indices = [Index("day"), Index("mediaId", "day")])
@kotlinx.serialization.Serializable
internal data class ListeningDay(val roundId: String, val day: Long, val mediaId: String, val title: String,
    val artist: String, val album: String, val elapsed: Long, val plays: Int)

internal data class ListeningTotal(val label: String, val elapsed: Long, val plays: Int,
    val groupKey: String = "", val sampleTrackId: String? = null)

@Dao internal interface ListeningDao {
    @Upsert suspend fun save(value: ListeningDay)
    @Query("""SELECT MIN(d.roundId) AS roundId,d.day,d.mediaId, COALESCE(t.title,d.title) AS title,
        COALESCE(t.artist,d.artist) AS artist, COALESCE(t.album,d.album) AS album,SUM(d.elapsed) AS elapsed, SUM(d.plays) AS plays
        FROM listening_days d LEFT JOIN tracks t ON d.mediaId=t.id WHERE d.day>=:since
        GROUP BY d.day,d.mediaId ORDER BY d.day DESC,elapsed DESC LIMIT 5000""")
    suspend fun byTrackDay(since:Long):List<ListeningDay>
    fun totals(since: Long, groupBy: String, through: Long = Long.MAX_VALUE): Flow<List<ListeningTotal>> =
        if (groupBy == "day") daily(since, through) else rankings(since, groupBy, through)

    @Query("""SELECT CAST(day AS TEXT) AS label, CAST(day AS TEXT) AS groupKey, NULL AS sampleTrackId,
        SUM(elapsed) AS elapsed, SUM(plays) AS plays FROM listening_days
        WHERE day BETWEEN :since AND :through GROUP BY day ORDER BY day""")
    fun daily(since: Long, through: Long): Flow<List<ListeningTotal>>

    // Aggregate before joining. Only missing tracks need the latest snapshot across all dates.
    // The (mediaId, day) index resolves ties by rowid without grouping the whole history again.
    @Query("""WITH totals AS (
        SELECT mediaId, SUM(elapsed) AS elapsed, SUM(plays) AS plays FROM listening_days
        WHERE day BETWEEN :since AND :through GROUP BY mediaId
    ), currentNames AS (
        SELECT h.mediaId, h.elapsed, h.plays, t.id AS live,
            COALESCE(t.title,s.title) AS title, COALESCE(t.artist,s.artist) AS artist, COALESCE(t.album,s.album) AS album
        FROM totals h LEFT JOIN tracks t ON t.id=h.mediaId AND t.available=1
        LEFT JOIN listening_days s ON s.rowid=CASE WHEN t.id IS NULL THEN (
            SELECT d.rowid FROM listening_days d WHERE d.mediaId=h.mediaId ORDER BY d.day DESC, d.rowid DESC LIMIT 1
        ) END
    )
    SELECT MIN(COALESCE(i.display,CASE :groupBy WHEN 'artist' THEN c.artist WHEN 'album' THEN c.album ELSE c.title END)) AS label,
        SUM(c.elapsed) AS elapsed, SUM(c.plays) AS plays, COALESCE(MIN(c.live),MIN(c.mediaId)) AS sampleTrackId,
        COALESCE(l.uid,CASE :groupBy WHEN 'artist' THEN c.artist WHEN 'album' THEN c.album || char(31) || c.artist
            ELSE c.mediaId END) AS groupKey
    FROM currentNames c LEFT JOIN info_links l ON l.trackId=c.mediaId AND l.kind=UPPER(:groupBy)
    LEFT JOIN info_entities i ON i.uid=l.uid GROUP BY groupKey
    ORDER BY CASE WHEN :plays THEN SUM(c.plays) ELSE SUM(c.elapsed) END DESC, label, groupKey
    LIMIT :pageSize OFFSET :pageOffset""")
    fun rankings(since: Long, groupBy: String, through: Long, plays: Boolean = false,
        pageSize: Int = -1, pageOffset: Int = 0): Flow<List<ListeningTotal>>

    @Query("SELECT COUNT(DISTINCT mediaId) FROM listening_days WHERE day BETWEEN :since AND :through")
    suspend fun trackCount(since: Long, through: Long): Long
    @Query("DELETE FROM listening_days") suspend fun clear()
}
