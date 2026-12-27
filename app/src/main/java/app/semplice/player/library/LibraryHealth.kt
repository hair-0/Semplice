package app.semplice.player.library

import android.content.Context
import androidx.room.withTransaction
import app.semplice.player.AppGraph
import app.semplice.player.data.ScanState
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.script.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/** Local read-only audit. A short transaction commits each page and its cursor together. */
internal class LibraryHealth(
    private val db: SempliceDatabase,
    private val store: PackageStore,
    private val inspector: HealthInspector,
    private val scope: CoroutineScope,
    private val onFailure: suspend () -> Unit,
) {
    constructor(app: Context, graph: AppGraph, scope: CoroutineScope) : this(
        graph.db, graph.scripts.store,
        HealthInspector(app, graph.covers, graph.lyrics, graph.library::grantedTreeDocument), scope,
        { graph.diagnostics.event("health", "scan_failed") },
    )

    private val dao = db.features()
    private val control = Mutex()
    private var running: Job? = null
    val state = dao.observeScan()

    suspend fun clear() = control.withLock {
        running?.cancelAndJoin()
        db.withTransaction { dao.clearScan(); dao.clearHealth() }
    }

    suspend fun invoke(action: JsonObject, plugin: InstalledPlugin): JsonObject = control.withLock {
        require(plugin.signed && plugin.manifest.id == "library-health")
        fun allowed() = store.allowed("library-health", plugin.digest, "library") &&
            store.allowed("library-health", plugin.digest, "lyrics")
        if (!store.allowed("library-health", plugin.digest, "library")) throw MissingPluginAccess("library")
        if (!allowed()) throw MissingPluginAccess("lyrics")
        when (action.str("operation")) {
            "start", "resume", "full" -> if (running?.isActive != true) {
                val old = dao.scan()
                val start = if (action.str("operation") == "resume" && old != null && old.status != "done")
                    old.copy(status = "running") else ScanState(token = UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE, total = dao.localCount(),
                        status = "running", force = action.str("operation") == "full")
                dao.saveScan(start)
                running = scope.launch {
                    try {
                        audit(start, ::allowed)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        dao.scan()?.takeIf { it.token == start.token }?.let { dao.saveScan(it.copy(status = "failed")) }
                        onFailure()
                    } finally {
                        withContext(NonCancellable) {
                            runCatching {
                                dao.scan()?.takeIf { it.token == start.token && it.status == "running" }
                                    ?.let { dao.saveScan(it.copy(status = if (allowed()) "paused" else "access")) }
                            }
                        }
                    }
                }
            }
            "pause", "cancel" -> {
                running?.cancelAndJoin()
                if (action.str("operation") == "cancel") db.withTransaction { dao.clearScan(); dao.clearHealth() }
            }
        }
        val current = dao.scan()?.let { scan ->
            if (scan.status != "done") scan
            else if (dao.liveScanned(scan.token) != scan.done) dao.finishScan(scan)
            else scan.copy(total = dao.localCount())
        }
        val token = current?.token ?: -1
        val category = action.str("category").take(32)
        val offset = action.num("offset").coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        val items = if (category.isNotBlank()) dao.healthItems(token, category, offset) else emptyList()
        val counts = mutableMapOf<String, Int>()
        for (group in dao.flagCounts(token)) for (flag in group.flags.split('|').filter(String::isNotEmpty))
            counts[flag] = (counts[flag] ?: 0) + group.count
        check(allowed())
        buildJsonObject {
            put("status", if (current?.status == "running" && running?.isActive != true) "paused" else current?.status ?: "idle")
            put("total", current?.total ?: dao.localCount())
            put("done", current?.done ?: 0)
            put("counts", Json.encodeToJsonElement(counts))
            put("more", items.size > 50)
            putJsonArray("items") {
                for (it in items.take(50)) addJsonObject {
                    put("id", it.id); put("title", it.title); put("artist", it.artist); put("album", it.album)
                    put("durationMs", it.durationMs); put("available", it.available)
                    put("flags", it.flags); put("quality", it.quality); put("size", it.size)
                }
            }
        }
    }

    private suspend fun audit(initial: ScanState, allowed: () -> Boolean) {
        var checkpoint = initial
        val sizes = dao.repeatedSizes().toHashSet()
        val volumes = inspector.volumes()
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!allowed()) return
            val tracks = dao.healthPage(checkpoint.afterId)
            if (tracks.isEmpty()) break
            val ids = tracks.map { it.id }
            val old = dao.cached(ids).associateBy { it.trackId }
            val details = db.organizing().recordingDetailsFor(ids).associateBy { it.trackId }
            val rows = tracks.map { track ->
                currentCoroutineContext().ensureActive()
                if (!allowed()) return
                inspector.read(track, details[track.id], old[track.id], initial, track.size in sizes, volumes, allowed)
            }
            currentCoroutineContext().ensureActive()
            if (!allowed()) return
            checkpoint = checkpoint.copy(afterId = tracks.last().id, done = checkpoint.done + rows.size)
            db.withTransaction { dao.saveHealth(rows); dao.saveScan(checkpoint) }
        }
        if (allowed()) dao.finishScan(checkpoint)
    }
}
