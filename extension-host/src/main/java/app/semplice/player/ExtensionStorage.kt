package app.semplice.player

import app.semplice.player.data.SempliceDatabase

/** Keep Room transactions, schema and database lifetime with the player. */
internal class ExtensionStorage(private val database: SempliceDatabase) {
    fun listening(from: Long, group: String, until: Long) = database.listening().totals(from, group, until)
    suspend fun languages(ids: List<String>) = database.languages().known(ids)
    fun anchor(id: String, kind: String) = database.info().anchor(id, kind)
    fun local(kind: String, key: String) = database.info().local(kind, key)
    fun members(id: String) = database.info().members(id)
    fun artists() = database.info().entities()
    fun separated() = database.info().separated()
    fun observe(start: Long) = database.aiRecords().observe(start)
    suspend fun page(offset: Int) = database.aiRecords().page(offset)
    suspend fun clearUsage() = database.aiRecords().clearUsage()
    suspend fun recording(id: String) = database.organizing().recordingDetailsNow(id)
    suspend fun hasOverride(id: String) = database.library().overrideFor(id) != null
    val batches = BatchStorage(database.workflows())
}

internal class BatchStorage(private val entries: app.semplice.player.data.WorkflowDao) {
    fun batch() = entries.batch()
    fun items() = entries.items()
    suspend fun current() = entries.current()
    suspend fun item(id: String) = entries.item(id)
    suspend fun nextManual() = entries.nextManual()
    suspend fun next() = entries.next()
    suspend fun start(batch: app.semplice.player.data.WorkflowBatch, rows: List<app.semplice.player.data.WorkflowItem>) =
        entries.start(batch, rows)
    suspend fun clear() = entries.clear()
    suspend fun draft(id: String) = entries.draft(id)
    suspend fun checkpoint(row: app.semplice.player.data.WorkflowItem, draft: app.semplice.player.ai.SongDraft) =
        entries.checkpoint(row, draft)
    suspend fun finish(row: app.semplice.player.data.WorkflowItem) = entries.finish(row)
    suspend fun update(row: app.semplice.player.data.WorkflowItem) = entries.update(row)
    suspend fun updateBatch(batch: app.semplice.player.data.WorkflowBatch) = entries.updateBatch(batch)
}
