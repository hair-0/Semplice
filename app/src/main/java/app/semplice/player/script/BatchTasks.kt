package app.semplice.player.script

import androidx.room.withTransaction
import app.semplice.player.ai.EditBatch
import app.semplice.player.data.LibraryTaskRecord
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.data.TaskStep
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

/** Only a start action for this exact, reviewed selection can trigger a grouped grant. */
internal fun reviewedBatch(input: JsonObject, job: JsonObject): List<String> {
    val data = input.getValue("data").jsonObject
    val ids = data.array("ids").map { it.jsonPrimitive.content }
    require(ids.size in 1..500 && ids.all { it.length in 1..512 } && ids.distinct().size == ids.size)
    require(data.array("ids") == job.array("ids") && data.array("tasks") == job.array("tasks"))
    require(ids.toSet() == input.array("selected").map { it.jsonPrimitive.content }.toSet())
    for (flag in listOf("writeBack", "sidecar", "manual"))
        require((data[flag] == JsonPrimitive(true)) == (job[flag] == JsonPrimitive(true)))
    return ids
}

/** The plugin owns the sequence, the host owns immutable task IDs and the write boundary. */
internal class BatchTasks(private val db: SempliceDatabase) {
    private val dao = db.features()
    private val states = setOf("running", "paused", "waiting", "failed", "done", "stopped")
    private val actions = setOf("metadata", "cover", "online-lyrics", "search", "format", "transcribe", "align", "language")

    private fun checked(job: JsonObject): String {
        val ids = job.array("ids")
        val tasks = job.array("tasks")
        require(ids.size in 1..500 && ids.all { it.jsonPrimitive.content.length in 1..512 })
        require(tasks.size in 1..actions.size && tasks.all { it.jsonPrimitive.content in actions })
        require(ids.distinct().size == ids.size && tasks.distinct().size == tasks.size)
        require(job.num("song") in 0..ids.size.toLong() && job.num("step") in 0 until tasks.size.toLong())
        return job.toString().also { require(it.encodeToByteArray().size <= 192 * 1024) }
    }

    suspend fun handle(input: JsonObject): JsonElement = db.withTransaction {
        val op = input.str("op")
        val now = System.currentTimeMillis()
        if (op == "list") return@withTransaction buildJsonArray {
            val offset = input.num("offset").coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
            for (record in dao.tasks(offset)) {
                val job = Json.parseToJsonElement(record.data).jsonObject
                addJsonObject {
                    put("id", record.id); put("title", record.title); put("state", record.state)
                    put("done", job.num("ok") + job.num("skipped"))
                    put("total", job.array("tasks").size * job.array("ids").size)
                    put("updated", record.updated)
                }
            }
        }
        if (op == "create") {
            val id = UUID.randomUUID().toString()
            val job = input.getValue("job").jsonObject
            dao.saveTask(LibraryTaskRecord(id, input.str("title").take(150), "waiting", now, checked(job)))
            return@withTransaction JsonPrimitive(id)
        }
        val id = input.str("id")
        val old = dao.task(id)
        if (op == "load" && (old == null || old.state == "undone" || old.state == "stopped"))
            return@withTransaction JsonNull
        requireNotNull(old)
        val job = Json.parseToJsonElement(old.data).jsonObject
        val ordinal = input.num("ordinal").toInt()
        val tasks = job.array("tasks")
        val ids = job.array("ids")
        when (op) {
            "load" -> JsonObject(job + ("batch" to JsonPrimitive(id)))
            "status" -> JsonPrimitive(dao.step(id, ordinal)?.state.orEmpty())
            "save" -> {
                require(old.state != "undone" && old.state != "stopped")
                val state = input.str("state")
                val updated = input.getValue("job").jsonObject
                require(state in states && updated["ids"] == ids && updated["tasks"] == tasks)
                require(updated.str("batch") == id)
                require(updated["writeBack"] == job["writeBack"] && updated["sidecar"] == job["sidecar"])
                dao.saveTask(old.copy(state = state, updated = now, data = checked(updated)))
                JsonPrimitive(true)
            }
            "skip", "fail" -> {
                require(ordinal in 0 until ids.size * tasks.size)
                val state = dao.step(id, ordinal)?.state
                if (state != "done" && (op == "skip" || state !in setOf("writing", "review", "partial"))) {
                    dao.saveStep(TaskStep(id, ordinal, ids[ordinal / tasks.size].jsonPrimitive.content,
                        tasks[ordinal % tasks.size].jsonPrimitive.content, if (op == "skip") "skipped" else "failed",
                        input.str("problem").take(120)))
                }
                JsonPrimitive(true)
            }
            "delete" -> { dao.deleteSteps(id); dao.deleteTask(id); JsonPrimitive(true) }
            else -> error("task")
        }
    }

    /** A second request after process death must never silently repeat a previously committed write. */
    suspend fun write(input: JsonObject, method: String = "library.propose", block: suspend () -> JsonElement): JsonElement {
        val id = input.str("batch")
        val n = input.num("ordinal").toInt()
        val step = db.withTransaction {
            val record = requireNotNull(dao.task(id))
            require(record.state in setOf("waiting", "paused", "running", "failed"))
            val job = Json.parseToJsonElement(record.data).jsonObject
            val tasks = job.array("tasks")
            require(n == job.num("song").toInt() * tasks.size + job.num("step").toInt())
            val track = job.array("ids")[n / tasks.size].jsonPrimitive.content
            require(input.str("id") == track)
            val task = tasks[n % tasks.size].jsonPrimitive.content
            val tags = task == "metadata" || task == "cover"
            require(method == (if (tags) "library.propose" else "lyrics.propose"))
            val destination = if (tags) job["writeBack"] else job["sidecar"] ?: job["writeBack"]
            require((input.str("writeBack") == "true") == (destination == JsonPrimitive(true)))
            if (tags) {
                val artwork = input.str("artwork").isNotBlank()
                require(artwork == (task == "cover"))
                if (artwork) require(listOf("title", "artist", "album", "year", "trackNumber").none { it in input })
            }
            val previous = dao.step(id, n)
            if (previous?.state == "done") return@withTransaction null
            // After an app-only commit, resume by copying the reviewed draft. Never
            // generate a replacement just because the sidecar write needs another try.
            val mirror = input["mirrorCurrent"] == JsonPrimitive(true)
            check(mirror == (previous?.state == "partial"))
            if (mirror) require(!tags && destination == JsonPrimitive(true))
            check(previous?.state != "skipped")
            check(previous?.state != "writing")
            TaskStep(id, n, track, tasks[n % tasks.size].jsonPrimitive.content, "writing").also { dao.saveStep(it) }
        } ?: return JsonPrimitive(true)
        try {
            val result = withContext(EditBatch(id, n)) { block() }
            val partial = method == "lyrics.propose" && input.str("writeBack") == "true" &&
                (result == JsonPrimitive(false) || result is JsonObject && result.str("location") == "app")
            check(partial || result != JsonPrimitive(false)) { "Save declined" }
            withContext(NonCancellable) {
                db.withTransaction {
                    if (dao.step(id, n)?.state == "writing") dao.saveStep(step.copy(
                        state = if (partial) "partial" else "done",
                        problem = (result as? JsonObject)?.str("sidecarIssue").orEmpty()))
                }
            }
            return result
        } catch (failure: Exception) {
            withContext(NonCancellable) {
                db.withTransaction {
                    if (dao.step(id, n)?.state == "writing") dao.saveStep(step.copy(
                        state = if (input["mirrorCurrent"] == JsonPrimitive(true)) "partial" else "review"))
                }
            }
            throw failure
        }
    }
}
