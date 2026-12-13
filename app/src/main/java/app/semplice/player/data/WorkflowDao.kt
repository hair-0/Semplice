package app.semplice.player.data

import androidx.room.*
import app.semplice.player.ai.SongDraft
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json

@Entity(tableName = "workflow_batch")
internal data class WorkflowBatch(@PrimaryKey val id: Int = 1, val recipe: String, val audioConsent: Boolean)
@Entity(tableName = "workflow_items")
internal data class WorkflowItem(@PrimaryKey val trackId: String, val position: Int, val title: String,
    val stage: String = "PENDING", val step: Int = 0, val inFlight: String? = null,
    val message: String = "", val applied: String = "")
@Entity(tableName = "workflow_drafts", primaryKeys = ["trackId", "part"])
internal data class WorkflowPart(val trackId: String, val part: Int, val data: ByteArray)

@Dao
internal abstract class WorkflowDao {
    @Query("SELECT * FROM workflow_batch WHERE id = 1") abstract fun batch(): Flow<WorkflowBatch?>
    @Query("SELECT * FROM workflow_batch WHERE id = 1") abstract suspend fun current(): WorkflowBatch?
    @Query("SELECT * FROM workflow_items ORDER BY position") abstract fun items(): Flow<List<WorkflowItem>>
    @Query("SELECT * FROM workflow_items WHERE trackId = :id") abstract suspend fun item(id: String): WorkflowItem?
    @Query("SELECT * FROM workflow_items WHERE stage IN ('PENDING','COMMITTING','REVIEW','PROBLEM') ORDER BY position LIMIT 1")
    abstract suspend fun nextManual(): WorkflowItem?
    @Query("SELECT * FROM workflow_items WHERE stage IN ('PENDING','COMMITTING') ORDER BY position LIMIT 1")
    abstract suspend fun next(): WorkflowItem?
    @Insert abstract suspend fun insert(batch: WorkflowBatch)
    @Insert abstract suspend fun insertItems(items: List<WorkflowItem>)
    @Update abstract suspend fun update(item: WorkflowItem)
    @Update abstract suspend fun updateBatch(batch: WorkflowBatch)
    @Insert abstract suspend fun parts(parts: List<WorkflowPart>)
    @Query("SELECT data FROM workflow_drafts WHERE trackId = :id ORDER BY part") abstract suspend fun chunks(id: String): List<ByteArray>
    @Query("DELETE FROM workflow_drafts WHERE trackId = :id") abstract suspend fun deleteDraft(id: String)
    @Query("DELETE FROM workflow_drafts") abstract suspend fun deleteDrafts()
    @Query("DELETE FROM workflow_items") abstract suspend fun deleteItems()
    @Query("DELETE FROM workflow_batch") abstract suspend fun deleteBatch()

    @Transaction open suspend fun start(batch: WorkflowBatch, items: List<WorkflowItem>) {
        check(items.isNotEmpty() && current() == null)
        insert(batch)
        insertItems(items)
    }
    @Transaction open suspend fun clear() { deleteDrafts(); deleteItems(); deleteBatch() }

    suspend fun checkpoint(item: WorkflowItem, draft: SongDraft) {
        val encoded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val out = ByteArrayOutputStream()
            GZIPOutputStream(out).bufferedWriter().use { it.write(Json.encodeToString(draft)) }
            val bytes = out.toByteArray()
            val chunkSize = 80 * 1024 // Keep individual rows below Android's CursorWindow limit.
            (bytes.indices step chunkSize).map { offset ->
                WorkflowPart(item.trackId, offset / chunkSize, bytes.copyOfRange(offset, minOf(bytes.size, offset + chunkSize)))
            }
        }
        saveDraft(item, encoded)
    }

    @Transaction open suspend fun saveDraft(item: WorkflowItem, encoded: List<WorkflowPart>) {
        deleteDraft(item.trackId)
        parts(encoded)
        update(item)
    }

    suspend fun draft(id: String): SongDraft? {
        val chunks = chunks(id)
        if (chunks.isEmpty()) return null
        val out = ByteArrayOutputStream()
        chunks.forEach(out::write)
        return GZIPInputStream(out.toByteArray().inputStream()).bufferedReader().use { Json.decodeFromString<SongDraft>(it.readText()) }
    }
    @Transaction open suspend fun finish(item: WorkflowItem) { update(item); deleteDraft(item.trackId) }
}
