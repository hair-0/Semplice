package app.semplice.player.ai
import app.semplice.player.AiApplied

import android.app.Application
import android.net.Uri
import android.util.Base64
import androidx.room.withTransaction
import app.semplice.player.MainViewModel
import app.semplice.player.MetadataResult
import app.semplice.player.R
import app.semplice.player.data.*
import app.semplice.player.library.*
import app.semplice.player.playback.*
import app.semplice.player.sempliceGraph
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal class EditBatch(val id: String = UUID.randomUUID().toString(), val step: Int? = null) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<EditBatch>
}

@Serializable internal data class SavedEdit(
    val uri: String?, val tags: TrackTags? = null, val override: MetadataOverride? = null,
    val details: RecordingDetails? = null, val picture: String? = null, val fallback: String? = null,
    val lyrics: LyricCopy? = null, val languages: SavedLanguages? = null,
    val credit: String? = null
) {
    fun hash() = MessageDigest.getInstance("SHA-256").digest(Json.encodeToString(this).toByteArray()).toHexString()
}

@Serializable internal data class UndoPayload(
    val old: SavedEdit,
    val preview: String,
    val file: SavedFileTags?,
    val lyricDocument: String? = null,
) {
    // Legacy rows have no creation proof. A local draft never owns an unrelated LRC.
    val ownsSidecar get() = lyricDocument != null || old.lyrics?.sibling != null
}

internal fun packChange(payload: UndoPayload) = ByteArrayOutputStream().use { buffer ->
    GZIPOutputStream(buffer).bufferedWriter().use { it.write(Json.encodeToString(payload)) }
    buffer.toByteArray()
}

internal fun unpackChange(bytes: ByteArray) = GZIPInputStream(bytes.inputStream()).bufferedReader().use {
    Json.decodeFromString<UndoPayload>(it.readText())
}

internal fun parts(seq: Long, bytes: ByteArray) = (bytes.indices step 81920).map { at ->
    ChangePart(seq, at / 81920, bytes.copyOfRange(at, minOf(bytes.size, at + 81920)))
}

internal fun ByteArray.encoded() = Base64.encodeToString(this, Base64.NO_WRAP)
internal fun String.bytes64() = Base64.decode(this, Base64.NO_WRAP)

internal class ChangeJournal(private val model: MainViewModel) {
    private val app = model.getApplication<Application>()
    private val graph get() = app.sempliceGraph
    private val db get() = graph.db
    private val records get() = db.aiRecords()
    private val meter get() = model.aiTools.profiles.meter
    private val lock = Mutex()
    private val credits = app.getSharedPreferences("artist-credits", 0)
    val events = records.history()

    suspend fun prune() = db.withTransaction {
        val config = meter.options.value
        records.expire(System.currentTimeMillis() - config.days * 86400000L)
        while (records.bytes() > config.limitMiB * 1048576L) records.removeFirst()
    }

    suspend fun clear() = lock.withLock { records.clearChanges() }

    private suspend fun snapshot(id: String, title: String, kind: String, includeSidecar: Boolean = true): SavedEdit {
        val track = model.library.track(id)
        val uri = track?.uri
        return when (kind) {
            "METADATA" -> SavedEdit(uri, track?.tags(), db.library().overrideFor(id), db.organizing().recordingDetailsNow(id))
            "LYRICS" -> SavedEdit(uri, lyrics = model.lyrics.copyForHistory(id, includeSidecar))
            "LANGUAGE" -> SavedEdit(uri, languages = model.languages.exportVersionData(id, title))
            "COVER", "ARTIST" -> SavedEdit(uri, picture = model.covers.coverBytes(id)?.encoded(),
                fallback = model.covers.coverBytes(id, true)?.encoded(), credit = credits.getString(id, null))
            else -> error("Unknown edit")
        }
    }

    suspend fun <T> record(id: String, title: String, kind: String, source: String, block: suspend () -> T): T = lock.withLock {
        val lyricAudit = if (kind == "LYRICS") LyricAudit(id) else null
        val baseline = withContext(Dispatchers.IO) {
            if (lyricAudit == null) snapshot(id, title, kind) else SavedEdit(model.library.track(id)?.uri)
        }
        val task = currentCoroutineContext()[EditBatch]
        val batch = task?.id.orEmpty()
        val audit = TagAudit()
        val outcome = withContext(if (lyricAudit == null) audit else audit + lyricAudit) { block() }
        withContext(Dispatchers.IO + NonCancellable) {
            // A journal error must never make the UI retry a write that has already succeeded.
            try {
                val edit = lyricAudit?.let { requireNotNull(it.edit) }
                val old = if (edit == null) baseline else baseline.copy(lyrics = edit.before)
                val next = if (edit == null) snapshot(id, title, kind) else baseline.copy(lyrics = edit.after)
                val saved = audit.saved.takeIf { outcome == AiApplied.FILE }
                if (old == next && saved == null) return@withContext
                val payload = packChange(UndoPayload(old, describe(next), saved, edit?.document))
                val assigned = meter.options.value.assignments[kind]
                val profile = runCatching { if (assigned == null) model.aiTools.profiles.activeInfo()
                    else model.aiTools.profiles.info(assigned) }.getOrNull()
                val record = AiHistory(batch = batch, at = System.currentTimeMillis(), track = id,
                    title = title.take(300), kind = kind, model = profile?.takeIf { it.configured }?.model.orEmpty(),
                    source = source.substringBefore('?').take(250), file = saved != null || edit?.document != null,
                    size = payload.size.toLong(), beforeHash = old.hash(), afterHash = next.hash())
                db.withTransaction {
                    val seq = records.record(record)
                    records.write(parts(seq, payload))
                    task?.step?.let { n ->
                        db.features().step(batch, n)?.let { step -> db.features().saveStep(step.copy(state = "done")) }
                    }
                    prune()
                }
                if (record.size > meter.options.value.limitMiB * 1048576L) model.showMessage(R.string.epsilon_no_undo)
            } catch (_: Exception) { model.showMessage(R.string.epsilon_no_undo) }
        }
        outcome
    }

    private fun describe(state: SavedEdit): String = when {
        state.tags != null -> listOfNotNull(state.tags.title, state.tags.artist, state.tags.album,
            state.details?.releaseYear?.toString(), state.details?.trackNumber?.toString()).filter(String::isNotBlank).joinToString(" · ")
        state.languages != null -> (state.languages.titles.keys + state.languages.versions.keys).sorted().joinToString(" / ")
        state.lyrics != null -> ((state.lyrics.local?.length ?: 0) * 3 / 4).toString() + " B"
        else -> ((state.picture?.length ?: 0) * 3 / 4).toString() + " B"
    }

    private suspend fun payload(seq: Long): UndoPayload {
        val raw = ByteArrayOutputStream()
        records.data(seq).forEach { raw.write(it) }
        return unpackChange(raw.toByteArray())
    }

    suspend fun playlist(id: Long, name: String, tracks: List<String>) {
        val state = SavedEdit(null)
        val data = packChange(UndoPayload(state, tracks.size.toString(), null))
        val digest = MessageDigest.getInstance("SHA-256").digest(Json.encodeToString(tracks).toByteArray()).toHexString()
        val row = AiHistory(batch = "", at = System.currentTimeMillis(), track = id.toString(), title = name.trim(),
            kind = "ASSIST", model = "", source = "Playlist", file = false, size = data.size.toLong(),
            beforeHash = state.hash(), afterHash = digest)
        records.write(parts(records.record(row), data))
        prune()
    }

    private suspend fun samePlaylist(row: AiHistory): Boolean {
        val id = row.track.toLong()
        if (records.playlistName(id) != row.title || records.playlistStarred(id) || model.covers.hasOverride("playlist-cover:$id")) return false
        val ids = records.playlistSongs(id)
        return MessageDigest.getInstance("SHA-256").digest(Json.encodeToString(ids).toByteArray()).toHexString() == row.afterHash
    }

    suspend fun preview(row: AiHistory): Pair<String, Boolean> = withContext(Dispatchers.IO) {
        val data = payload(row.seq)
        if (row.kind == "ASSIST") return@withContext ("+ " + row.title + " · " + data.preview) to samePlaylist(row)
        val now = snapshot(row.track, row.title, row.kind, includeSidecar = data.ownsSidecar)
        val safe = (row.kind != "LYRICS" || !row.file || data.ownsSidecar) &&
            now.hash() == row.afterHash && data.old.hash() == row.beforeHash &&
            (data.file == null || now.uri?.let { fileDigest(it) } == data.file.writtenHash)
        (describe(data.old) + "  →  " + data.preview) to safe
    }

    private fun fileDigest(uri: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        requireNotNull(app.contentResolver.openInputStream(Uri.parse(uri))).use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                check(count > 0)
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().toHexString()
    }

    suspend fun targets(row: AiHistory, all: Boolean) =
        if (all && row.batch.isNotEmpty()) records.batch(row.batch) else listOf(row)

    suspend fun undo(rows: List<AiHistory>, authorize: WorkflowAuthorization): Int = lock.withLock {
        var conflicts = 0
        val restored = mutableMapOf<String, Pair<String, String>>()
        for (row in rows.sortedByDescending { it.seq }) {
            try {
                val data = withContext(Dispatchers.IO) { payload(row.seq) }
                val id = row.track
                if (row.kind == "ASSIST") {
                    db.withTransaction {
                        check(samePlaylist(row))
                        db.library().deletePlaylist(id.toLong())
                        records.delete(row.seq)
                    }
                    continue
                }
                val old = data.old
                check(row.kind != "LYRICS" || !row.file || data.ownsSidecar)
                val live = withContext(Dispatchers.IO) { snapshot(id, row.title, row.kind, includeSidecar = data.ownsSidecar) }
                check(live.hash() == row.afterHash && old.hash() == row.beforeHash)
                val saved = data.file
                if (saved != null) {
                    val track = requireNotNull(model.library.track(id))
                    val verified = restored[id]?.takeIf { it.first == saved.writtenHash }?.second ?: saved.writtenHash
                    suspend fun revert(grant: app.semplice.player.WriteGrant?) = model.writeMetadata(id,
                        old.tags ?: track.tags(), grant?.uri, grant == null, false, textFields = emptySet(),
                        expectedUri = requireNotNull(old.uri), revert = saved.copy(writtenHash = verified))
                    var result = revert(null)
                    if (result is MetadataResult.Consent || result == MetadataResult.ChooseDocument) {
                        val grant = authorize(result) ?: throw CancellationException("Undo cancelled")
                        check(snapshot(id, row.title, row.kind).hash() == row.afterHash)
                        result = revert(grant)
                    }
                    check(result == MetadataResult.Saved)
                    restored[id] = saved.originalHash to withContext(Dispatchers.IO) { fileDigest(track.uri) }
                }
                withContext(NonCancellable + Dispatchers.IO) {
                    when (row.kind) {
                        "METADATA" -> {
                            model.library.saveMetadata(id, requireNotNull(old.tags))
                            db.withTransaction {
                                if (old.override == null) db.library().removeOverride(id)
                                else db.library().saveOverrides(listOf(old.override))
                                if (old.details == null) db.organizing().deleteRecordingDetails(id)
                                else db.organizing().saveRecordingDetails(old.details)
                            }
                        }
                        "LYRICS" -> model.lyrics.restoreCopy(id, requireNotNull(old.lyrics), requireNotNull(live.lyrics), data.lyricDocument)
                        "LANGUAGE" -> model.languages.restoreVersionData(id, row.title, requireNotNull(old.languages))
                        "COVER", "ARTIST" -> model.covers.editCover(id) {
                            if (old.picture == null) model.covers.clearOverride(id) else model.covers.setOverride(id, old.picture.bytes64())
                            model.covers.updateSource(id, old.fallback?.bytes64())
                            credits.edit().putString(id, old.credit).apply()
                        }
                    }
                    records.delete(row.seq)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { conflicts++ }
        }
        conflicts
    }
}
