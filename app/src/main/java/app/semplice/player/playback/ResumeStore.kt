package app.semplice.player.playback

import android.util.Log
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

@Entity(tableName = "playback_resume")
data class ResumeRow(
    @PrimaryKey val id: Int = 0,
    val queueJson: String,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeatMode: Int,
)

@Dao
interface ResumeDao {
    @Query("SELECT * FROM playback_resume WHERE id = 0")
    suspend fun load(): ResumeRow?

    @Query("SELECT * FROM playback_resume WHERE id = 1")
    suspend fun mixed(): ResumeRow?
    @Query("DELETE FROM playback_resume WHERE id = 1") suspend fun clearMixed()
    @Query("UPDATE playback_resume SET `index` = :index, positionMs = :position, shuffle = :shuffle, repeatMode = :repeat WHERE id = 1")
    suspend fun mixedProgress(index: Int, position: Long, shuffle: Boolean, repeat: Int)
    @Upsert
    suspend fun save(row: ResumeRow)

    @Query("""
        UPDATE playback_resume SET `index` = :index, positionMs = :positionMs, shuffle = :shuffle, repeatMode = :repeatMode
        WHERE id = 0
    """)
    suspend fun progress(index: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int)
}

data class PlaybackSnapshot(
    val ids: List<String>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeatMode: Int,
)

data class RestorePlan(val ids: List<String>, val index: Int, val positionMs: Long)

/** Keep the exact occurrence of the current ID when playlists contain repeated queue items. */
internal fun restoreQueue(snapshot: PlaybackSnapshot, available: Set<String>): RestorePlan? {
    val indexed = snapshot.ids.withIndex().filter { it.value in available }
    if (indexed.isEmpty()) return null
    val next = indexed.indexOfFirst { it.index >= snapshot.index }.let { if (it < 0) 0 else it }
    return RestorePlan(indexed.map { it.value }, next,
        if (indexed[next].index == snapshot.index) snapshot.positionMs.coerceAtLeast(0) else 0)
}

class ResumeStore(private val dao: ResumeDao, scope: CoroutineScope) {
    internal data class Mixed(val songs: List<QueueSong>, val index: Int, val position: Long, val shuffle: Boolean, val repeat: Int)
    private val mixedWrites = Channel<Mixed>(Channel.CONFLATED)
    init { scope.launch {
        var previous: List<QueueSong>? = null
        for (item in mixedWrites) {
            try {
                if (item.songs.isEmpty()) dao.clearMixed()
                else if (previous === item.songs) dao.mixedProgress(item.index, item.position, item.shuffle, item.repeat)
                else dao.save(ResumeRow(1, Json.encodeToString(item.songs), item.index, item.position, item.shuffle, item.repeat))
                previous = item.songs
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: android.database.sqlite.SQLiteException) { previous = null }
        }
    } }
    internal suspend fun mixed(): Mixed? = dao.mixed()?.let { row ->
        runCatching { Mixed(Json.decodeFromString<List<QueueSong>>(row.queueJson), row.index, row.positionMs, row.shuffle, row.repeatMode) }.getOrNull()
    }
    internal fun saveMixed(value: Mixed) { mixedWrites.trySend(value) }
    private val writes = Channel<PlaybackSnapshot>(Channel.CONFLATED)
    @Volatile private var latest: PlaybackSnapshot? = null

    init {
        scope.launch {
            var previous: PlaybackSnapshot? = null
            for (item in writes) {
                try {
                    if (previous == item) continue
                    if (previous?.ids == item.ids) {
                        dao.progress(item.index, item.positionMs, item.shuffle, item.repeatMode)
                    } else {
                        dao.save(ResumeRow(queueJson = Json.encodeToString(item.ids), index = item.index,
                            positionMs = item.positionMs, shuffle = item.shuffle, repeatMode = item.repeatMode))
                    }
                    previous = item
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Log.w("Semplice", "Could not save the playback position")
                }
            }
        }
    }

    suspend fun load(): PlaybackSnapshot? {
        latest?.let { return it }
        val row = dao.load() ?: return null
        val ids = runCatching { Json.decodeFromString<List<String>>(row.queueJson) }.getOrNull() ?: return null
        return PlaybackSnapshot(ids, row.index, row.positionMs, row.shuffle, row.repeatMode)
    }

    fun save(snapshot: PlaybackSnapshot) {
        latest = snapshot
        writes.trySend(snapshot)
    }
}
