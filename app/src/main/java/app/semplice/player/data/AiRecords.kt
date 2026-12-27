package app.semplice.player.data

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

// Deliberately no request/response text, file path, account, API key or endpoint.
@Serializable
@Entity(tableName = "ai_usage", indices = [Index("at")])
internal data class AiUsage(
    @PrimaryKey val id: String, val at: Long, val task: String, val provider: String, val model: String,
    val elapsed: Long, val failure: String?, val input: Long?, val output: Long?,
    val cached: Long?, val audioMs: Long, val cost: Double?
)

@Serializable
@Entity(tableName = "ai_changes", indices = [Index("batch")])
internal data class AiHistory(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val batch: String, val at: Long, val track: String, val title: String, val kind: String,
    val model: String, val source: String, val file: Boolean, val size: Long,
    val beforeHash: String, val afterHash: String
)

// Compressed payloads are partitioned so large artwork never exceeds Android CursorWindow.
@Entity(tableName = "ai_parts", primaryKeys = ["seq", "part"], foreignKeys = [
    ForeignKey(entity = AiHistory::class, parentColumns = ["seq"], childColumns = ["seq"], onDelete = ForeignKey.CASCADE)
])
internal data class ChangePart(val seq: Long, val part: Int, val bytes: ByteArray)

@Entity(tableName = "library_restore")
internal data class RestoreMarker(@PrimaryKey val slot: Int = 1, val token: String)
@Dao
internal interface AiRecords {
    @Upsert suspend fun mark(value: RestoreMarker)
    @Query("SELECT token FROM library_restore WHERE slot=1") suspend fun completed(): String?
    @Query("SELECT * FROM list_ranks ORDER BY scope, position")
    suspend fun ranks(): List<ListRank>
    @Query("SELECT * FROM list_modes") suspend fun modes(): List<ListMode>
    @Query("SELECT * FROM listening_days ORDER BY rowid LIMIT 500 OFFSET :offset")
    suspend fun listening(offset: Int): List<ListeningDay>
    @Query("SELECT * FROM recording_details") suspend fun details(): List<RecordingDetails>
    @Query("SELECT COUNT(*) FROM tracks WHERE available=1 AND id NOT LIKE 'plugin:%'")
    suspend fun localCount(): Int

    @Query("SELECT * FROM tracks WHERE available=1 AND id NOT LIKE 'plugin:%' ORDER BY id LIMIT 250 OFFSET :offset")
    suspend fun songs(offset: Int): List<app.semplice.player.library.Track>
    @Query("SELECT * FROM tracks WHERE id LIKE 'plugin:%'") suspend fun remoteTracks(): List<app.semplice.player.library.Track>
    @Query("SELECT EXISTS(SELECT 1 FROM starred_playlists WHERE playlistId=:id)")
    suspend fun playlistStarred(id: Long): Boolean
    @Query("SELECT name FROM playlists WHERE id=:id") suspend fun playlistName(id: Long): String?
    @Query("SELECT trackId FROM playlist_entries WHERE playlistId=:id ORDER BY position") suspend fun playlistSongs(id: Long): List<String>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun log(call: AiUsage)
    @Query("SELECT * FROM ai_usage WHERE at >= :start ORDER BY at DESC")
    fun observe(start: Long): Flow<List<AiUsage>>
    // Stable keyset pagination keeps long histories off the script bridge and bounds
    // the amount of row data needed at once. Use the same time zone as the UI.
    @Query("""SELECT * FROM ai_usage WHERE at >= :since AND at < :end
        AND (at > :cursor OR (at = :cursor AND id > :lastId))
        ORDER BY at, id LIMIT 512""")
    suspend fun usageWindow(since: Long, end: Long, cursor: Long, lastId: String): List<AiUsage>
    @Query("SELECT * FROM ai_usage ORDER BY id LIMIT 200 OFFSET :offset") suspend fun page(offset: Int): List<AiUsage>
    @Query("SELECT coalesce(sum(cost),0) FROM ai_usage WHERE at >= :start") suspend fun cost(start: Long): Double
    @Query("SELECT provider || ' / ' || model FROM ai_usage GROUP BY provider, model ORDER BY MAX(at) DESC LIMIT 100")
    suspend fun rateKeys(): List<String>
    @Query("SELECT coalesce(sum(cost),0) FROM ai_usage WHERE at>=:start AND at<:end")
    suspend fun costBetween(start: Long, end: Long): Double
    @Query("DELETE FROM ai_usage") suspend fun clearUsage()
    @Insert suspend fun record(row: AiHistory): Long
    @Insert suspend fun write(parts: List<ChangePart>)
    @Query("SELECT * FROM ai_changes ORDER BY seq DESC") fun history(): Flow<List<AiHistory>>
    @Query("SELECT * FROM ai_changes WHERE batch = :batch ORDER BY seq DESC") suspend fun batch(batch: String): List<AiHistory>
    @Query("SELECT * FROM ai_changes ORDER BY seq DESC") suspend fun allChanges(): List<AiHistory>
    @Query("SELECT bytes FROM ai_parts WHERE seq = :seq ORDER BY part") suspend fun data(seq: Long): List<ByteArray>
    @Query("SELECT coalesce(sum(size),0) FROM ai_changes") suspend fun bytes(): Long
    @Query("DELETE FROM ai_changes WHERE seq = :seq") suspend fun delete(seq: Long)
    @Query("DELETE FROM ai_changes WHERE at < :cutoff") suspend fun expire(cutoff: Long)
    @Query("DELETE FROM ai_changes WHERE seq = (SELECT min(seq) FROM ai_changes)") suspend fun removeFirst()
    @Query("DELETE FROM ai_changes") suspend fun clearChanges()
}

internal val EpsilonMigration = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE library_restore (slot INTEGER NOT NULL PRIMARY KEY, token TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE ai_usage (id TEXT NOT NULL PRIMARY KEY, at INTEGER NOT NULL, task TEXT NOT NULL,
            provider TEXT NOT NULL, model TEXT NOT NULL, elapsed INTEGER NOT NULL, failure TEXT, input INTEGER,
            output INTEGER, cached INTEGER, audioMs INTEGER NOT NULL, cost REAL)""")
        db.execSQL("CREATE INDEX index_ai_usage_at ON ai_usage(at)")
        db.execSQL("""CREATE TABLE ai_changes (seq INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            batch TEXT NOT NULL, at INTEGER NOT NULL, track TEXT NOT NULL, title TEXT NOT NULL, kind TEXT NOT NULL,
            model TEXT NOT NULL, source TEXT NOT NULL, file INTEGER NOT NULL, size INTEGER NOT NULL,
            beforeHash TEXT NOT NULL, afterHash TEXT NOT NULL)""")
        db.execSQL("CREATE INDEX index_ai_changes_batch ON ai_changes(batch)")
        db.execSQL("""CREATE TABLE ai_parts (seq INTEGER NOT NULL, part INTEGER NOT NULL, bytes BLOB NOT NULL,
            PRIMARY KEY(seq,part), FOREIGN KEY(seq) REFERENCES ai_changes(seq) ON UPDATE NO ACTION ON DELETE CASCADE)""")
    }
}
