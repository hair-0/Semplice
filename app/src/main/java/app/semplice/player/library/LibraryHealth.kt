package app.semplice.player.library

import android.content.Context
import android.text.format.Formatter
import androidx.room.withTransaction
import app.semplice.player.AppGraph
import app.semplice.player.data.HealthItem
import app.semplice.player.data.FlagCount
import app.semplice.player.data.ScanState
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.script.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal data class HealthComparison(val token: Long, val category: String, val id: String)
internal data class HealthFile(val track: Track, val quality: String)
internal data class HealthMatches(val anchor: HealthFile, val matches: List<HealthFile>, val more: Boolean)
internal const val HEALTH_COMPARISON_PAGE = 5

/** Local read-only audit. A short transaction commits each page and its cursor together. */
internal class LibraryHealth(
    private val db: SempliceDatabase,
    private val store: PackageStore,
    private val inspector: HealthInspector,
    private val scope: CoroutineScope,
    private val context: Context,
    private val onFailure: suspend () -> Unit,
) {
    constructor(app: Context, graph: AppGraph, scope: CoroutineScope) : this(
        graph.db, graph.scripts.store,
        HealthInspector(app, graph.covers, graph.lyrics, graph.library::grantedTreeDocument), scope,
        app,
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

    private fun canRead(plugin: InstalledPlugin) = plugin.signed && plugin.manifest.id == "library-health" &&
        store.allowed("library-health", plugin.digest, "library") && store.allowed("library-health", plugin.digest, "lyrics")

    /** Files and locations stay in the native comparison sheet. Never serialize them to the script. */
    suspend fun compare(request: HealthComparison, offset: Int, plugin: InstalledPlugin): HealthMatches? = control.withLock {
        if (!canRead(plugin) || offset < 0 || offset % HEALTH_COMPARISON_PAGE != 0) return@withLock null
        val (token, category, id) = request
        val result = db.withTransaction {
            val report = dao.scan() ?: return@withTransaction null
            if (report.token != token || report.status != "done") return@withTransaction null
            val row = dao.cached(listOf(id)).singleOrNull() ?: return@withTransaction null
            if (row.scan != token || category !in row.flags.split('|')) return@withTransaction null
            val anchor = db.library().track(id) ?: return@withTransaction null
            val limit = HEALTH_COMPARISON_PAGE + 1
            val tracks = when (category) {
                "same" -> dao.exactCopies(token, id, row.digest, limit, offset)
                "similar" -> dao.alternateEditions(token, id, row.matchKey, row.duration, row.digest, limit, offset)
                else -> return@withTransaction null
            }
            if (tracks.isEmpty()) return@withTransaction null
            val details = dao.cached(tracks.map { it.id }).associateBy { it.trackId } + (id to row)
            fun checked(track: Track): HealthFile? {
                val scan = details[track.id] ?: return null
                if (!scan.stamp.startsWith(track.healthFingerprint() + ":")) return null
                return HealthFile(track, scan.quality)
            }
            HealthMatches(checked(anchor) ?: return@withTransaction null,
                tracks.take(HEALTH_COMPARISON_PAGE).map { checked(it) ?: return@withTransaction null },
                tracks.size > HEALTH_COMPARISON_PAGE)
        }
        result.takeIf { canRead(plugin) }
    }

    suspend fun invoke(action: JsonObject, plugin: InstalledPlugin): JsonObject = control.withLock {
        require(plugin.signed && plugin.manifest.id == "library-health")
        fun allowed() = canRead(plugin)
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
        val category = action.str("category").take(32)
        val offset = action.num("offset").coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        val snapshot = report(category, offset)
        val current = snapshot.scan
        val items = snapshot.items
        val counts = mutableMapOf<String, Int>()
        var flagged = 0
        for (group in snapshot.groups) {
            val flags = group.flags.split('|').filter(String::isNotEmpty)
            if (flags.isNotEmpty()) flagged += group.count
            for (flag in flags) counts[flag] = (counts[flag] ?: 0) + group.count
        }
        check(allowed())
        buildJsonObject {
            put("status", current?.status ?: "idle")
            put("total", snapshot.total)
            put("done", current?.done ?: 0)
            put("flagged", flagged)
            if (current?.status == "done") put("report", current.token.toString())
            put("counts", Json.encodeToJsonElement(counts))
            put("more", items.size > 50)
            putJsonArray("items") {
                for (it in items.take(50)) addJsonObject {
                    put("id", it.id); put("title", it.title); put("artist", it.artist); put("album", it.album)
                    put("durationMs", it.durationMs); put("available", it.available)
                    put("flags", it.flags); put("quality", it.quality); put("size", it.size)
                    if (it.size > 0) put("sizeLabel", Formatter.formatShortFileSize(context, it.size))
                }
            }
        }
    }

    private data class Report(val scan: ScanState?, val total: Int, val items: List<HealthItem>, val groups: List<FlagCount>)

    /** Read one checkpoint, its categories and rows together, even while another page finishes. */
    private suspend fun report(category: String, offset: Int) = db.withTransaction {
        val current = dao.scan()?.let { scan ->
            when {
                scan.status == "running" && running?.isActive != true -> scan.copy(status = "paused")
                scan.status != "done" -> scan
                dao.liveScanned(scan.token) != scan.done -> dao.finishScan(scan)
                else -> scan.copy(total = dao.localCount())
            }
        }
        val token = current?.token ?: -1
        val items = if (category.isNotBlank()) dao.healthItems(token, category, offset) else emptyList()
        Report(current, current?.total ?: dao.localCount(), items, dao.flagCounts(token))
    }

    private suspend fun audit(initial: ScanState, allowed: () -> Boolean) {
        var checkpoint = initial
        val sizes = dao.repeatedSizes().toHashSet()
        val volumes = inspector.volumes()
        val index = inspector.newScanIndex()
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
                inspector.read(track, details[track.id], old[track.id], initial, track.size in sizes, volumes, index, allowed)
            }
            currentCoroutineContext().ensureActive()
            if (!allowed()) return
            checkpoint = checkpoint.copy(afterId = tracks.last().id, done = checkpoint.done + rows.size)
            db.withTransaction { dao.saveHealth(rows); dao.saveScan(checkpoint) }
        }
        if (allowed()) dao.finishScan(checkpoint)
    }
}
