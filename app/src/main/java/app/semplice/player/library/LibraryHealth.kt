package app.semplice.player.library

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.room.withTransaction
import app.semplice.player.AppGraph
import app.semplice.player.data.HealthRow
import app.semplice.player.data.ScanState
import app.semplice.player.script.*
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal fun healthMatchKey(title: String, artist: String): String {
    fun normalize(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
    val a = normalize(artist)
    val t = normalize(title)
    return if (a in listOf("", "unknown", "unknownartist", "未知艺人") || t.isEmpty()) "" else "$a|$t"
}

internal fun missingMetadata(track: Track) = track.artist.isBlank() || track.album.isBlank() ||
    track.artist.trim().lowercase(Locale.ROOT) in setOf("<unknown>", "unknown", "unknown artist", "未知艺人", "未知艺术家")

/** Local read-only audit. A short transaction commits each page and its cursor together. */
internal class LibraryHealth(private val app: Context, private val graph: AppGraph, private val scope: CoroutineScope) {
    private val db = graph.db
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
        fun allowed() = graph.scripts.store.allowed("library-health", plugin.digest, "library") &&
            graph.scripts.store.allowed("library-health", plugin.digest, "lyrics")
        if (!allowed()) throw MissingPluginAccess("lyrics")
        when (action.str("operation")) {
            "start", "resume", "full" -> if (running?.isActive != true) {
                val old = dao.scan()
                val start = if (action.str("operation") == "resume" && old != null && old.status != "done")
                    old.copy(status = "running") else ScanState(token = System.currentTimeMillis(), total = dao.localCount(),
                        status = "running", force = action.str("operation") == "full")
                dao.saveScan(start)
                running = scope.launch {
                    try {
                        audit(start, ::allowed)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        graph.diagnostics.event("health", "scan_failed")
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
        val current = dao.scan()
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
        val volumes = MediaStore.getExternalVolumeNames(app)
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!allowed()) return
            val tracks = dao.healthPage(checkpoint.afterId)
            if (tracks.isEmpty()) break
            val old = dao.cached(tracks.map { it.id }).associateBy { it.trackId }
            val rows = mutableListOf<HealthRow>()
            for (track in tracks) {
                currentCoroutineContext().ensureActive()
                if (!allowed()) return
                val details = db.organizing().recordingDetailsNow(track.id)
                val stamp = listOf(track.hashCode(), graph.covers.localStamp(track.id), graph.lyrics.localStamp(track.id),
                    details?.releaseYear, details?.trackNumber, track.size in sizes).joinToString(":")
                val cached = old[track.id]
                val blank = HealthRow(track.id, stamp, "|", "", "", track.durationMs, "", initial.token)
                val uri = (track.documentUri ?: track.uri).toUri()
                val entry = try {
                    if (!track.volume.isNullOrBlank() && track.volume !in volumes && track.volume !in setOf("external","internal"))
                        blank.copy(flags = "|offline|")
                    else {
                        app.contentResolver.openFileDescriptor(uri, "r")?.close() ?: throw FileNotFoundException()
                        if (!initial.force && cached?.stamp == stamp && cached.matchKey.isNotEmpty() &&
                            cached.flags.split('|').none { it in setOf("offline","access","unreadable","lost") })
                            cached.copy(scan = initial.token, flags = cached.flags.replace("|same|", "|").replace("|similar|","|"))
                        else inspect(track, uri, blank, track.size in sizes, details?.releaseYear, details?.trackNumber, allowed)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: SecurityException) { blank.copy(flags = "|access|") }
                catch (_: FileNotFoundException) {
                    val missingAccess = track.documentUri != null && graph.library.grantedTreeDocument(track.id) == null
                    blank.copy(flags = if (missingAccess) "|access|" else "|lost|")
                } catch (_: Exception) { blank.copy(flags = "|unreadable|") }
                rows += entry
            }
            checkpoint = checkpoint.copy(afterId = tracks.last().id, done = checkpoint.done + rows.size)
            db.withTransaction { dao.saveHealth(rows); dao.saveScan(checkpoint) }
        }
        db.withTransaction {
            dao.trimScan(initial.token)
            dao.flagIdentical(initial.token)
            dao.flagSimilar(initial.token)
            dao.saveScan(checkpoint.copy(status = "done", total = checkpoint.done))
        }
    }

    private suspend fun inspect(track: Track, uri: Uri, row: HealthRow, hash: Boolean, year: Int?, number: Int?,
                                allowed: () -> Boolean): HealthRow {
        val warnings = linkedSetOf<String>()
        if (!track.available) warnings += "unindexed"
        if (missingMetadata(track)) warnings += "metadata"
        if (!graph.covers.hasOverride(track.id) && graph.covers.load(track, 96) == null) warnings += "cover"
        if (!allowed()) throw CancellationException()
        val doc = graph.library.grantedTreeDocument(track.id)
        if (graph.lyrics.load(track.id, doc).lines.isEmpty()) warnings += "lyrics"
        val tags = MediaMetadataRetriever()
        var quality = ""
        try {
            tags.setDataSource(app, uri)
            fun tag(key: Int) = tags.extractMetadata(key)?.trim().orEmpty()
            val bitrate = tag(MediaMetadataRetriever.METADATA_KEY_BITRATE).toLongOrNull()?.div(1000)
            val rate = if (android.os.Build.VERSION.SDK_INT >= 31)
                tag(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE).toIntOrNull() else null
            quality = listOfNotNull(bitrate?.let { "$it kbps" }, rate?.let { "$it Hz" }).joinToString(" · ")
            if (year == null && tag(MediaMetadataRetriever.METADATA_KEY_YEAR).isEmpty()) warnings += "year"
            if (number == null && tag(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER).isEmpty()) warnings += "number"
            val fields = listOf(track.title to tag(MediaMetadataRetriever.METADATA_KEY_TITLE),
                track.artist to tag(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                track.album to tag(MediaMetadataRetriever.METADATA_KEY_ALBUM))
            if (fields.any { (a,b) -> a.isNotBlank() && b.isNotBlank() && !a.trim().equals(b,true) }) warnings += "conflict"
        } catch (_: RuntimeException) { warnings += "unreadable" }
        finally { runCatching { tags.release() } }
        val digest = if (hash) {
            val hashBytes = MessageDigest.getInstance("SHA-256")
            var size = 0L
            val input = app.contentResolver.openInputStream(uri) ?: throw IOException()
            input.use {
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (!allowed()) throw CancellationException()
                    val count = it.read(chunk)
                    if (count < 0) break
                    if (count == 0 || count > track.size - size) throw IOException()
                    size += count
                    hashBytes.update(chunk, 0, count)
                }
            }
            if (size == track.size) hashBytes.digest().toHexString() else ""
        } else ""
        return row.copy(flags = warnings.joinToString("|", "|", "|"), quality = quality, digest = digest,
            matchKey = healthMatchKey(track.title, track.artist))
    }
}
