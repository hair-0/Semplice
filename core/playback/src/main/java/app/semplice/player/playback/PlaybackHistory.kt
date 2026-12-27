package app.semplice.player.playback

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Entity(tableName = "playback_history")
data class HistoryEntry(
    @PrimaryKey val mediaId: String,
    val playedAt: Long,
    val title: String,
    val artist: String,
    val videoId: String?,
    val cid: String?,
)

@Dao
interface HistoryDao {
    @Query("SELECT * FROM playback_history WHERE (mediaId NOT LIKE 'plugin:%' OR mediaId LIKE 'plugin:bilibili:%' OR mediaId LIKE 'plugin:youtube:%') ORDER BY playedAt DESC, mediaId")
    fun recent(): Flow<List<HistoryEntry>>

    // Keep one alternative when the current track is already first.
    @Query("""SELECT * FROM playback_history WHERE mediaId NOT LIKE 'plugin:%'
        ORDER BY playedAt DESC, mediaId LIMIT 2""")
    fun recentLocalTracks(): Flow<List<HistoryEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(value: HistoryEntry)

    @Query("""DELETE FROM playback_history WHERE (mediaId NOT LIKE 'plugin:%' OR mediaId LIKE 'plugin:bilibili:%' OR mediaId LIKE 'plugin:youtube:%') AND mediaId NOT IN
        (SELECT mediaId FROM playback_history WHERE (mediaId NOT LIKE 'plugin:%' OR mediaId LIKE 'plugin:bilibili:%' OR mediaId LIKE 'plugin:youtube:%') ORDER BY playedAt DESC, mediaId LIMIT 50)""")
    suspend fun trim()

    @Transaction
    suspend fun record(value: HistoryEntry) {
        save(value)
        trim()
    }

    @Query("DELETE FROM playback_history WHERE mediaId = :id")
    suspend fun remove(id: String)

    @Query("DELETE FROM playback_history")
    suspend fun clear()
}

internal class PlaybackHistory(private val dao: HistoryDao, scope: CoroutineScope,
    private val recordingEnabled: suspend () -> Boolean = { true }) {
    private val pending = Channel<suspend HistoryDao.() -> Unit>(Channel.UNLIMITED)
    val recent = dao.recent()

    init {
        scope.launch {
            for (action in pending) try {
                dao.action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // History is best effort and must not interrupt a media session.
            }
        }
    }

    fun record(value: HistoryEntry) { pending.trySend { if (recordingEnabled()) this.record(value) } }
    fun remove(id: String) { pending.trySend { this.remove(id) } }
    fun clear() { pending.trySend { this.clear() } }
}
