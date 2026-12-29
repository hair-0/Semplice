package app.semplice.player.downloads

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

enum class DownloadStage { QUEUED, DOWNLOADING, FINISHING, COMPLETE, FAILED, CANCELLED }
enum class DownloadError {
    SERVER, RATE_LIMITED, TRANSFER, INVALID_AUDIO, FILE_LIMIT, STORAGE, SOURCE_UNAVAILABLE, SOURCE_RESTRICTED,
    SOURCE_PROTOCOL, FILE_REMOVED, SOURCE_LOGIN, SOURCE_REGION, SOURCE_VERIFY, TIMEOUT
}

@Entity(tableName = "downloads", primaryKeys = ["sourceId", "trackId"])
data class DownloadTask(
    val sourceId: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val url: String,
    val mimeType: String,
    val token: String,
    val stage: String = DownloadStage.QUEUED.name,
    val pendingUri: String? = null,
    val trackKey: String? = null,
    val received: Long = 0,
    val total: Long = -1,
    val error: String? = null,
    val updatedAt: Long,
    @androidx.room.ColumnInfo(defaultValue = "1") val sourceAuthor: Boolean = true,
    @androidx.room.ColumnInfo(defaultValue = "1") val sourceCover: Boolean = true,
    val artwork: String? = null,
) {
    val state: DownloadStage get() = DownloadStage.valueOf(stage)
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY updatedAt DESC, sourceId, trackId")
    fun observe(): Flow<List<DownloadTask>>

    @Query("SELECT * FROM downloads WHERE sourceId = :source AND trackId = :id")
    suspend fun get(source: String, id: String): DownloadTask?

    @Query("SELECT * FROM downloads WHERE stage IN ('QUEUED', 'DOWNLOADING', 'FINISHING')")
    suspend fun unfinished(): List<DownloadTask>

    @Query("SELECT * FROM downloads WHERE sourceId LIKE 'plugin:%' ORDER BY updatedAt DESC, trackId")
    fun observePlugins(): Flow<List<DownloadTask>>

    @Query("SELECT * FROM downloads WHERE sourceId = :source ORDER BY updatedAt DESC, trackId")
    fun observeSource(source: String): Flow<List<DownloadTask>>

    @Query("SELECT * FROM downloads WHERE sourceId = :source AND stage IN ('QUEUED', 'DOWNLOADING', 'FINISHING')")
    suspend fun unfinishedSource(source: String): List<DownloadTask>

    @Query("SELECT * FROM downloads WHERE sourceId NOT LIKE 'plugin:%' AND stage IN ('QUEUED', 'DOWNLOADING', 'FINISHING')")
    suspend fun unfinishedLegacy(): List<DownloadTask>

    @Upsert
    suspend fun save(task: DownloadTask)

    @Query("""UPDATE downloads SET stage='FAILED', error='FILE_REMOVED', pendingUri=NULL, trackKey=NULL,
        received=0, total=-1 WHERE stage='COMPLETE' AND trackKey=:trackKey""")
    suspend fun fileRemoved(trackKey: String)

    @Query("""SELECT * FROM downloads WHERE stage='COMPLETE' AND trackKey IS NOT NULL
        AND NOT EXISTS(SELECT 1 FROM tracks t WHERE t.id=downloads.trackKey)
        AND NOT EXISTS(SELECT 1 FROM published_downloads p WHERE p.trackKey=downloads.trackKey)""")
    suspend fun missingLibraryReferences(): List<DownloadTask>

    @Query("""SELECT * FROM downloads WHERE pendingUri IS NOT NULL AND stage IN ('FINISHING','FAILED','CANCELLED')
        AND NOT EXISTS(SELECT 1 FROM published_downloads p WHERE p.sourceId=downloads.sourceId AND p.trackId=downloads.trackId)""")
    suspend fun pendingPublication(): List<DownloadTask>
    @Query("""UPDATE downloads SET stage='COMPLETE', trackKey=:id, received=:bytes, total=:bytes, error=NULL WHERE token=:token""")
    suspend fun recoverPublished(token: String, id: String, bytes: Long)
    @Query("UPDATE downloads SET pendingUri=NULL WHERE token=:token AND stage IN ('FAILED','CANCELLED')")
    suspend fun forgetMissing(token: String)
    @Query("DELETE FROM downloads WHERE token = :token")
    suspend fun deleteRecord(token: String)

    // A failed or cancelled task with an unresolved URI may already have reached MediaStore.
    @Query("DELETE FROM downloads WHERE stage='COMPLETE' OR (stage IN ('FAILED', 'CANCELLED') AND pendingUri IS NULL)")
    suspend fun clearHistory()

    @Query("SELECT COUNT(*) FROM downloads WHERE stage IN ('COMPLETE', 'FAILED', 'CANCELLED')")
    fun historyCount(): Flow<Int>

    @Query("UPDATE downloads SET stage = 'CANCELLED' WHERE token = :token AND stage IN ('QUEUED', 'DOWNLOADING', 'FINISHING')")
    suspend fun interruptForRemoval(token: String)

    @Query("SELECT EXISTS(SELECT 1 FROM downloads WHERE token = :token AND stage = 'DOWNLOADING')")
    suspend fun isTransferring(token: String): Boolean

    @Query("""
        UPDATE downloads SET stage = 'DOWNLOADING', received = 0, total = -1, error = NULL
        WHERE token = :token AND stage IN ('QUEUED', 'DOWNLOADING', 'FINISHING')
    """)
    suspend fun start(token: String): Int

    @Query("UPDATE downloads SET pendingUri = :uri WHERE token = :token AND stage = 'DOWNLOADING'")
    suspend fun reserve(token: String, uri: String): Int

    @Query("UPDATE downloads SET received = :bytes, total = :total WHERE token = :token AND stage = 'DOWNLOADING'")
    suspend fun progress(token: String, bytes: Long, total: Long)

    @Query("UPDATE downloads SET stage = 'FINISHING' WHERE token = :token AND stage = 'DOWNLOADING'")
    suspend fun finish(token: String): Int

    @Query("""
        UPDATE downloads SET stage = 'COMPLETE', trackKey = :trackKey, received = :size, total = :size, error = NULL
        WHERE token = :token AND stage = 'FINISHING'
    """)
    suspend fun complete(token: String, trackKey: String, size: Long)

    @Query("""
        UPDATE downloads SET stage = 'FAILED', error = :error
        WHERE token = :token AND stage IN ('QUEUED', 'DOWNLOADING', 'FINISHING')
    """)
    suspend fun fail(token: String, error: String)

    @Query("""
        UPDATE downloads SET stage = 'CANCELLED', error = NULL
        WHERE token = :token AND stage IN ('QUEUED', 'DOWNLOADING')
    """)
    suspend fun cancel(token: String): Int

    @Query("""
        UPDATE downloads SET stage = 'CANCELLED', pendingUri = NULL, error = NULL
        WHERE token = :token AND stage IN ('QUEUED', 'DOWNLOADING', 'FINISHING')
    """)
    suspend fun cancelRetired(token: String)

    @Query("""
        UPDATE downloads SET stage = 'COMPLETE', trackKey = :trackKey, received = :size, total = :size, error = NULL
        WHERE token = :token AND stage IN ('QUEUED', 'DOWNLOADING', 'FINISHING')
    """)
    suspend fun completeRetired(token: String, trackKey: String, size: Long)

    @Query("""
        UPDATE downloads SET stage = 'QUEUED', received = 0, total = -1
        WHERE token = :token AND stage IN ('DOWNLOADING', 'FINISHING')
    """)
    suspend fun requeue(token: String)
}

internal fun downloadWorkName(source: String, id: String) = "audio-download:$source:$id"
internal const val MAX_AUDIO_BYTES = 256L * 1024L * 1024L

internal fun audioFilename(title: String, extension: String): String {
    val sanitized = title.map { if (it.isISOControl() || it in "\\/:*?\"<>|") '_' else it }
        .joinToString("").trim(' ', '.').take(72).trimEnd('.', ' ')
    // Avoid producing half a surrogate pair if the name is trimmed in the middle of an emoji.
    return sanitized.dropLastWhile(Char::isHighSurrogate).ifBlank { "Audio" } + "." + extension
}
