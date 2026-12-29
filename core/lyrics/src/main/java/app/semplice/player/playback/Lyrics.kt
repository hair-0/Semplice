package app.semplice.player.playback

import android.content.Context
import app.semplice.player.R
import app.semplice.player.data.stageExport
import app.semplice.player.library.OriginalBackups
import app.semplice.player.library.FolderGrants
import app.semplice.player.library.documentKey
import app.semplice.player.library.treeKey
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class LyricLine(
    val timeMs: Long?, val text: String, val translation: String? = null,
    val words: List<LyricWord> = emptyList(), val endMs: Long? = null, val vocals: Vocals? = null,
)
internal data class LyricSheet(val lines: List<LyricLine> = emptyList(), val imported: Boolean = false) {
    private val cues = lines.mapIndexedNotNull { index, line -> line.timeMs?.let { it to index } }

    fun activeAt(position: Long): Int {
        // Use the last cue at or before the clock, even where some lines are still untimed.
        var low = 0
        var high = cues.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (cues[middle].first <= position) low = middle + 1 else high = middle
        }
        return cues.getOrNull(low - 1)?.second ?: -1
    }
}

internal fun validLyricDraft(lines: List<LyricLine>): Boolean {
    var previous = 0L
    return lines.size in 1..5_000 && lines.any { it.text.isNotBlank() } && lines.all {
        val at = it.timeMs
        val valid = it.text.length <= 4_000 && '\u0000' !in it.text && (at == null || at >= previous)
        if (at != null) previous = at
        var next = 0
        var time = at ?: 0
        valid && (it.vocals?.singer?.length ?: 0) <= 100 && it.vocals?.layers?.all { layer -> layer.valid() } != false && (it.translation?.length ?: 0) <= 4000 && (it.endMs == null || it.endMs >= time) &&
            it.words.all { word ->
                val ordered = word.start >= next && word.end > word.start && word.end <= it.text.length &&
                    word.startMs >= time && (word.endMs == null || word.endMs >= word.startMs)
                next = word.end
                time = word.endMs ?: word.startMs
                ordered
            }
    }
}

private val timeTag = Regex("""\[([0-9]{1,4}):([0-9]{2})(?:[.:]([0-9]{1,3}))?]""")
private val offsetTag = Regex("""\[offset:([+-]?[0-9]+)]""", RegexOption.IGNORE_CASE)
private val otherTag = Regex("""^\[[A-Za-z][A-Za-z0-9]*:.*]$""")
internal const val MAX_LRC = 512 * 1024
// A compact TTML/LRC grows when per-word offsets are represented as typed JSON records.
private const val MAX_DRAFT = 4 * 1024 * 1024
private const val DRAFT_HEADER = "SempliceLyrics/1\n"

internal fun encodeLyricDraft(lines: List<LyricLine>): ByteArray {
    if (!validLyricDraft(lines)) throw IOException("Invalid lyric draft")
    return (DRAFT_HEADER + Json.encodeToString(lines)).encodeToByteArray().also {
        if (it.size > MAX_DRAFT) throw IOException("Lyric draft is too large")
    }
}

internal fun decodeLyricDraft(text: String): List<LyricLine>? {
    if (!text.startsWith(DRAFT_HEADER)) return null
    return runCatching { Json.decodeFromString<List<LyricLine>>(text.removePrefix(DRAFT_HEADER)) }
        .getOrNull()?.takeIf(::validLyricDraft).orEmpty()
}

internal fun parseLyrics(text: String): List<LyricLine> {
    if ('\u0000' in text) return emptyList()
    val clean = text.removePrefix("\uFEFF")
    if (clean.trimStart().let { it.startsWith("<?xml") || it.startsWith("<tt ") || it.startsWith("<tt>") }) {
        return runCatching { ttmlLines(clean) }.getOrDefault(emptyList())
    }
    return parsePortableLyrics(clean) ?: parseLrc(clean)
}

internal fun parseLrc(clean: String): List<LyricLine> {
    val offset = offsetTag.find(clean)?.groupValues?.get(1)?.toLongOrNull()?.coerceIn(-86_400_000, 86_400_000) ?: 0L
    val timed = ArrayList<LyricLine>()
    val plain = ArrayList<LyricLine>()
    for (line in clean.lineSequence().take(5_000)) {
        val matches = timeTag.findAll(line).take(32).toList()
        if (matches.isEmpty()) {
            val value = line.trim().take(2_000)
            if (value.isNotEmpty() && !otherTag.matches(value)) plain.add(LyricLine(null, value))
            continue
        }
        val lyric = line.substring(matches.last().range.last + 1).trim().take(2_000)
        if (lyric.isBlank()) continue
        for (match in matches) {
            val seconds = match.groupValues[2].toInt()
            if (seconds >= 60) continue
            val ms = (match.groupValues[1].toLong() * 60L + seconds) * 1000L + match.groupValues[3].padEnd(3, '0').toLong()
            val parsed = enhancedLine((ms + offset).coerceAtLeast(0), lyric, offset)
            if (parsed.text.isNotBlank()) timed.add(parsed)
            if (timed.size >= 5_000) break
        }
        if (timed.size >= 5_000) break
    }
    return if (timed.isEmpty()) plain else mergeLyricRows(timed)
}

private fun parseBytes(bytes: ByteArray): List<LyricLine> {
    val bom = bytes.take(2)
    val text = if (bom == listOf(0xff.toByte(), 0xfe.toByte()) || bom == listOf(0xfe.toByte(), 0xff.toByte())) {
        bytes.toString(Charsets.UTF_16)
    } else try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        bytes.toString(charset("GB18030"))
    }
    return decodeLyricDraft(text) ?: parseLyrics(text)
}

internal data class LyricBaseline(val lines: List<LyricLine>, val sidecar: String?)
internal enum class SidecarIssue(val messageId: Int) {
    ACCESS(R.string.sidecar_access),
    AMBIGUOUS(R.string.sidecar_ambiguous),
    BACKUP(R.string.sidecar_backup),
    UNREADABLE(R.string.sidecar_large),
    WRITE(R.string.sidecar_failed),
}

internal data class LyricSaveResult(val mirrored: Boolean, val issue: SidecarIssue? = null) {
    val messageId get() = issue?.messageId ?: if (mirrored) R.string.sidecar_confirmed else R.string.lyrics_app_only
}

private class SidecarFailure(val issue: SidecarIssue, cause: Throwable? = null) : IOException(cause)

internal class LyricsChanged : IOException("Lyrics changed since preview")
private const val UNREADABLE_SIDECAR = "unreadable"

@Serializable internal data class LyricCopy(val local: String?, val sibling: String?)

/** Capture exactly the bytes changed by this save while the lyric writer lock is held. */
internal class LyricAudit(val id: String) : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<LyricAudit>
    data class Edit(val before: LyricCopy, val after: LyricCopy, val document: String?)
    var edit: Edit? = null
}

internal class LyricsStore(private val app: Context, private val documentFor: suspend (String) -> Uri? = { null },
    private val backup: suspend (Uri, ByteArray) -> Unit = OriginalBackups(app)::sidecar,
    private val audioFor: suspend (String) -> Uri? = { null }) {
    internal suspend fun copyForHistory(id: String, includeSidecar: Boolean = true): LyricCopy = withContext(Dispatchers.IO) {
        writes.withLock {
            val cached = file(id).let { if (it.baseFile.isFile) it.openRead().use { input -> bytes64(readBounded(input, MAX_DRAFT)) } else null }
            val sibling = if (!includeSidecar) null else try {
                documentFor(id)?.let(::siblingLyrics)?.let { uri ->
                    resolver.openInputStream(uri)?.use { bytes64(readBounded(it)) }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
            LyricCopy(cached, sibling)
        }
    }

    // Backup restoration never writes next to a user's audio file.
    internal suspend fun restoreCopy(id: String, snapshot: LyricCopy, expected: LyricCopy? = null,
        expectedDocument: String? = null) = withContext(Dispatchers.IO) {
        writes.withLock {
            val local = snapshot.local?.let(::from64)
            if (local != null) require(local.size <= MAX_DRAFT && parseBytes(local).isNotEmpty())
            if (expected != null) {
                val cached = file(id).let { if (it.baseFile.isFile) it.openRead().use { input -> bytes64(readBounded(input, MAX_DRAFT)) } else null }
                if (cached != expected.local) throw LyricsChanged()
                if (snapshot.sibling != expected.sibling) {
                    val doc = documentFor(id) ?: throw LyricsChanged()
                    val uri = lyricVersions(doc, listOf(null), writing = true).singleOrNull()?.uri ?: throw LyricsChanged()
                    if (expectedDocument != null && documentKey(uri) != expectedDocument) throw LyricsChanged()
                    val before = expected.sibling?.let(::from64) ?: throw LyricsChanged()
                    val after = snapshot.sibling?.let(::from64)
                    if (after != null) replaceSidecar(uri, before, after)
                    else {
                        // Older history rows could mistake an unreadable sidecar for a missing one.
                        // Only delete a companion file that this recorded operation actually created.
                        if (expectedDocument == null) throw LyricsChanged()
                        if (resolver.openInputStream(uri)?.use(::readBounded)?.contentEquals(before) != true) throw LyricsChanged()
                        FolderGrants(app).ensureMusicWrite(uri)
                        backup(uri, before)
                        if (resolver.openInputStream(uri)?.use(::readBounded)?.contentEquals(before) != true) throw LyricsChanged()
                        check(android.provider.DocumentsContract.deleteDocument(resolver, uri))
                    }
                }
            }
            if (local == null) file(id).delete() else write(id, local)
            changed(id)
        }
    }

    val revision = MutableStateFlow(0)
    internal var onLanguageChanged: (String) -> Unit = {}
    private fun changed(id: String) {
        onLanguageChanged(id)
        revision.update { it + 1 }
    }
    private val writes = kotlinx.coroutines.sync.Mutex()
    private val resolver get() = app.contentResolver
    private val directory get() = File(app.filesDir, "track-lyrics")

    suspend fun load(id: String, treeDocument: Uri?): LyricSheet =
        writes.withLock { readSheet(id, treeDocument, checkSidecar = true) }

    fun newScanIndex() = LyricFolderIndex(resolver)

    /** null = no active companion. Only its effective presence belongs in a health report. */
    suspend fun companionForScan(id: String, doc: Uri?, index: LyricFolderIndex, allowed: () -> Boolean): Boolean? =
        withContext(Dispatchers.IO) {
            if (doc == null || file(id).baseFile.isFile) return@withContext null
            try {
                val uri = index.find(doc, allowed, ::siblingLyrics) ?: return@withContext null
                ensureActive()
                if (!allowed()) throw CancellationException()
                resolver.openInputStream(uri)?.use { readLyrics(it).isNotEmpty() }
                    ?: throw IOException("Cannot read lyrics")
            } catch (e: java.io.FileNotFoundException) {
                // A stale LRC reference must not be classified as a missing audio file.
                throw IOException("Companion changed during scan", e)
            }
        }

    suspend fun hasLyricsForScan(id: String, doc: Uri?, companion: Boolean?): Boolean =
        companion ?: readSheet(id, doc, checkSidecar = false).lines.isNotEmpty()

    private suspend fun readSheet(id: String, treeDocument: Uri?, checkSidecar: Boolean): LyricSheet = withContext(Dispatchers.IO) {
        val manual = file(id)
        try {
            if (manual.baseFile.isFile) return@withContext LyricSheet(manual.openRead().use { parseBytes(readBounded(it, MAX_DRAFT)) }, imported = true)
            val sideload = if (checkSidecar) treeDocument?.let(::siblingLyrics) else null
            if (sideload != null) return@withContext LyricSheet(resolver.openInputStream(sideload)?.use(::readLyrics).orEmpty())
            if (id.startsWith("plugin:")) return@withContext LyricSheet()
            val source = treeDocument ?: audioFor(id) ?: return@withContext LyricSheet()
            val properties = resolver.openFileDescriptor(source, "r")?.use { fd ->
                com.kyant.taglib.TagLib.getMetadata(fd.detachFd(), false)?.propertyMap
            } ?: return@withContext LyricSheet()
            val lyrics = sequenceOf("SYNCEDLYRICS", "LYRICS", "UNSYNCEDLYRICS")
                .flatMap { name -> properties[name].orEmpty().asSequence() }
                .filter { it.isNotBlank() && it.length <= MAX_LRC }.distinct().take(4).toList()
            LyricSheet(embeddedLines(lyrics))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LyricSheet()
        }
    }

    suspend fun sidecarStamp(document: Uri?): String? = withContext(Dispatchers.IO) {
        val uri = document?.let(::siblingLyrics) ?: return@withContext null
        resolver.openInputStream(uri)?.use { input ->
            MessageDigest.getInstance("SHA-256").digest(readBounded(input)).toHexString()
        } ?: throw IOException("Cannot read companion lyrics")
    }

    // A missing grant or oversized companion must not block importing in the app.
    // Keep unreadable and missing files distinct so a failed read never permits overwriting.
    suspend fun reviewStamp(document: Uri?): String? = try {
        sidecarStamp(document)
    } catch (cancel: CancellationException) { throw cancel }
    catch (_: Exception) { UNREADABLE_SIDECAR }

    suspend fun import(id: String, source: Uri) = withContext(Dispatchers.IO) {
        val bytes = resolver.openInputStream(source)?.use(::readBounded) ?: throw IOException("Cannot open LRC")
        save(id, bytes)
    }

    suspend fun saveText(id: String, text: String) = withContext(Dispatchers.IO) {
        save(id, text.encodeToByteArray())
    }

    suspend fun saveDraft(id: String, lines: List<LyricLine>, baseline: LyricBaseline? = null,
        localOnly: Boolean = true) = saveDraftResult(id, lines, baseline, localOnly).mirrored

    suspend fun saveDraftResult(id: String, lines: List<LyricLine>, baseline: LyricBaseline? = null,
        localOnly: Boolean = true) = withContext(Dispatchers.IO) {
        store(id, encodeLyricDraft(lines), lines, baseline, localOnly)
    }

    private suspend fun save(id: String, bytes: ByteArray): Boolean {
        val lines = parseBytes(bytes)
        if (bytes.size > MAX_LRC || lines.isEmpty()) throw IOException("No lyrics")
        return store(id, bytes, lines).mirrored
    }

    private suspend fun store(id: String, original: ByteArray, lines: List<LyricLine>, baseline: LyricBaseline? = null,
        localOnly: Boolean = true): LyricSaveResult = writes.withLock {
        val audit = currentCoroutineContext()[LyricAudit]?.takeIf { it.id == id }
        val doc = if (localOnly && baseline == null) null else documentFor(id)
        if (baseline != null && (readSheet(id, doc, checkSidecar = true).lines != baseline.lines ||
                reviewStamp(doc) != baseline.sidecar)) throw LyricsChanged()
        // Keep the previous in-app copy available until the final conflict check against the provider.
        val manual = file(id)
        val before = if (manual.baseFile.exists())
            manual.openRead().use { readBounded(it, MAX_DRAFT) } else null
        currentCoroutineContext().ensureActive()
        write(id, original)
        // AtomicFile.finishWrite can log a failed rename without throwing. Verify the
        // actual file with the startup decoder before touching an LRC or notifying readers.
        try {
            val committed = manual.openRead().use { readBounded(it, MAX_DRAFT) }
            if (!committed.contentEquals(original) || parseBytes(committed) != lines)
                throw IOException("Lyric verification failed")
        } catch (failure: Exception) {
            if (before == null) manual.delete() else write(id, before)
            throw failure
        }
        // Resolve/create the companion only after the in-app copy has passed verification.
        val portable = if (localOnly) byteArrayOf() else portableLyrics(lines)
        var written: Pair<LyricTarget, ByteArray>? = null
        val result = if (localOnly) LyricSaveResult(false) else try {
            if (doc == null || !DocumentsContract.isTreeUri(doc)) throw SidecarFailure(SidecarIssue.ACCESS)
            if (baseline?.sidecar == UNREADABLE_SIDECAR || portable.size > MAX_LRC)
                throw SidecarFailure(SidecarIssue.UNREADABLE)
            val file = lyricVersions(doc, listOf(null), writing = true, create = baseline?.sidecar == null)
                .singleOrNull() ?: throw SidecarFailure(SidecarIssue.ACCESS)
            try {
                val previous = resolver.openInputStream(file.uri)?.use(::readBounded)
                    ?: throw SidecarFailure(SidecarIssue.UNREADABLE)
                if (file.created && previous.isNotEmpty()) throw LyricsChanged()
                if (baseline != null) {
                    val digest = MessageDigest.getInstance("SHA-256").digest(previous).toHexString()
                    if (baseline.sidecar != digest && !(baseline.sidecar == null && previous.isEmpty())) throw LyricsChanged()
                }
                if (!previous.contentEquals(portable)) {
                    replaceSidecar(file.uri, previous, portable)
                    written = file to previous
                }
                LyricSaveResult(true)
            } catch (failure: Exception) {
                if (file.created) discardEmpty(file.uri)
                throw failure
            }
        } catch (changed: LyricsChanged) {
            if (before == null) manual.delete() else write(id, before)
            throw changed
        } catch (cancel: CancellationException) { throw cancel }
        catch (failure: SidecarFailure) { LyricSaveResult(false, failure.issue) }
        catch (_: SecurityException) { LyricSaveResult(false, SidecarIssue.ACCESS) }
        catch (_: Exception) { LyricSaveResult(false, SidecarIssue.WRITE) }
        if (audit != null) {
            audit.edit = LyricAudit.Edit(
                LyricCopy(before?.let(::bytes64), written?.takeUnless { it.first.created }?.second?.let(::bytes64)),
                LyricCopy(bytes64(original), written?.let { bytes64(portable) }),
                written?.let { documentKey(it.first.uri) },
            )
        }
        changed(id)
        result
    }

    suspend fun companionLanguage(id: String, target: TextLanguage): Pair<String, List<LyricLine>>? = withContext(Dispatchers.IO) {
        val doc = documentFor(id) ?: return@withContext null
        val names = when (target) {
            TextLanguage.CHINESE -> listOf("zh", "zh-Hans", "zh-Hant", "ja-zh", "en-zh", "ko-zh",
                "ja-zh-Hans", "ja-zh-Hant", "en-zh-Hans", "en-zh-Hant", "ko-zh-Hans", "ko-zh-Hant")
            TextLanguage.ORIGINAL -> return@withContext null
            else -> listOf(target.code)
        }
        for ((name, version) in lyricVersions(doc, names)) {
            val bytes = try { resolver.openInputStream(version)?.use(::readBounded) }
                catch (_: IOException) { null } ?: continue
            val lines = parseBytes(bytes)
            // Never mistake the original half of an exported bilingual edition for its translation.
            if (name?.contains("-zh") == true && lines.none { !it.translation.isNullOrBlank() }) continue
            if (lines.isNotEmpty()) {
                val title = Regex("""(?im)^\[ti:([^\]\r\n]{1,250})]""").find(bytes.decodeToString())?.groupValues?.get(1).orEmpty()
                return@withContext title to lines
            }
        }
        null
    }

    suspend fun exportVersion(id: String, lines: List<LyricLine>, suffix: String, title: String, fallback: Uri? = null): Boolean = withContext(Dispatchers.IO) {
        require(Regex("(?:original|[a-z]{2,3}(?:-Hans|-Hant)?)(?:-(?:original|[a-z]{2,3}(?:-Hans|-Hant)?))?")
            .matches(suffix) && validLyricDraft(lines))
        val safeTitle = title.filter { it != ']' && !it.isISOControl() }.take(250)
        val bytes = "[ti:$safeTitle]\n".encodeToByteArray() + portableLyrics(lines)
        require(bytes.size <= MAX_LRC)
        writes.withLock {
            if (fallback != null) return@withLock writeNewCopy(fallback, bytes)
            // A repeated export or missing folder permission should open CreateDocument.
            try {
                val doc = documentFor(id) ?: return@withLock false
                val target = lyricVersions(doc, listOf(suffix), writing = true, create = true)
                    .singleOrNull()?.takeIf { it.created } ?: return@withLock false
                try {
                    if (!writeNewCopy(target.uri, bytes)) return@withLock false
                    changed(id)
                    true
                } catch (failure: Exception) {
                    discardEmpty(target.uri)
                    throw failure
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { false }
        }
    }

    suspend fun exportCopy(uri: Uri, lines: List<LyricLine>): Boolean = withContext(Dispatchers.IO) {
        require(validLyricDraft(lines))
        val portable = portableLyrics(lines)
        require(portable.size <= MAX_LRC)
        writes.withLock { writeNewCopy(uri, portable) }
    }

    private suspend fun writeNewCopy(uri: Uri, bytes: ByteArray): Boolean {
        val first = resolver.openInputStream(uri)?.use { it.read() } ?: throw IOException("Cannot check destination")
        if (first != -1) return false
        app.stageExport(uri) { it.write(bytes) }
        return true
    }

    // Only called for a fresh document ID returned by createDocument in this operation.
    private fun discardEmpty(uri: Uri) {
        runCatching {
            if (resolver.openInputStream(uri)?.use { it.read() } == -1)
                DocumentsContract.deleteDocument(resolver, uri)
        }
    }

    @kotlinx.serialization.Serializable
    private data class SidecarWrite(val uri: String, val before: String, val after: String)

    private val journalDir get() = File(app.filesDir, "sidecar-writes")
    private fun bytes64(bytes: ByteArray) = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    private fun from64(raw: String) = android.util.Base64.decode(raw, android.util.Base64.NO_WRAP)

    private fun recoverSidecar(marker: AtomicFile) {
        val state = kotlinx.serialization.json.Json.decodeFromString<SidecarWrite>(marker.openRead().bufferedReader().use { it.readText() })
        val uri = Uri.parse(state.uri)
        val before = from64(state.before)
        val after = from64(state.after)
        val live = resolver.openInputStream(uri)?.use(::readBounded) ?: throw IOException("Cannot check companion lyrics")
        if (!live.contentEquals(before) && !live.contentEquals(after)) {
            if (live.size >= after.size || !live.indices.all { live[it] == after[it] }) throw LyricsChanged()
            writeSibling(uri, before, live)
            check(resolver.openInputStream(uri)?.use(::readBounded)?.contentEquals(before) == true)
        }
        marker.delete()
    }

    suspend fun recoverWrites() = withContext(Dispatchers.IO) { writes.withLock {
        journalDir.listFiles().orEmpty().filter { it.name.endsWith(".json") }.forEach { runCatching { recoverSidecar(AtomicFile(it)) } }
    } }

    private suspend fun replaceSidecar(uri: Uri, before: ByteArray, after: ByteArray) {
        if (before.contentEquals(after)) return
        check(journalDir.isDirectory || journalDir.mkdirs())
        val key = MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray()).toHexString()
        val marker = AtomicFile(File(journalDir, "$key.json"))
        if (marker.baseFile.exists()) recoverSidecar(marker)
        if (resolver.openInputStream(uri)?.use(::readBounded)?.contentEquals(before) != true) throw LyricsChanged()
        if (before.isNotEmpty()) {
            try { backup(uri, before) }
            catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { throw SidecarFailure(SidecarIssue.BACKUP, failure) }
            if (resolver.openInputStream(uri)?.use(::readBounded)?.contentEquals(before) != true) throw LyricsChanged()
        }
        currentCoroutineContext().ensureActive()
        val data = kotlinx.serialization.json.Json.encodeToString(SidecarWrite(uri.toString(), bytes64(before), bytes64(after))).encodeToByteArray()
        if (journalDir.usableSpace < data.size + 65536L) throw IOException("Insufficient space for lyrics recovery")
        val out = marker.startWrite()
        try {
            out.write(data)
            out.fd.sync()
            marker.finishWrite(out)
        } catch (e: Exception) { marker.failWrite(out); throw e }
        if (!marker.openRead().use { it.readBytes().contentEquals(data) }) throw IOException("Lyric journal verification failed")
        try {
            currentCoroutineContext().ensureActive()
            writeSibling(uri, after, before)
            check(resolver.openInputStream(uri)?.use(::readBounded)?.contentEquals(after) == true)
            marker.delete()
        } catch (changed: LyricsChanged) {
            marker.delete()
            throw changed
        } catch (e: Exception) { runCatching { recoverSidecar(marker) }; throw e }
    }

    private fun writeSibling(uri: Uri, bytes: ByteArray, expected: ByteArray) {
        FolderGrants(app).ensureMusicWrite(uri)
        val document = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Read-only document")
        document.use { fd ->
            Os.lseek(fd.fileDescriptor, 0, OsConstants.SEEK_SET)
            val actual = ParcelFileDescriptor.AutoCloseInputStream(fd.dup()).use(::readBounded)
            if (!actual.contentEquals(expected)) throw LyricsChanged()
            Os.lseek(fd.fileDescriptor, 0, OsConstants.SEEK_SET)
            ParcelFileDescriptor.AutoCloseOutputStream(fd.dup()).use { output ->
                Os.ftruncate(fd.fileDescriptor, 0L)
                output.write(bytes)
                output.fd.sync()
            }
        }
    }

    private fun write(id: String, bytes: ByteArray) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot store LRC")
        val file = file(id)
        val output = file.startWrite()
        try {
            output.write(bytes)
            output.fd.sync()
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    suspend fun clear(id: String) = withContext(Dispatchers.IO) { writes.withLock { file(id).delete(); changed(id) } }

    internal fun localStamp(id: String) = file(id).baseFile.lastModified()
    private fun file(id: String) = AtomicFile(File(directory, MessageDigest.getInstance("SHA-256")
        .digest(id.toByteArray()).joinToString("") { "%02x".format(it) } + ".lrc"))

    private fun siblingLyrics(doc: Uri): Uri? = lyricVersions(doc, listOf(null)).singleOrNull()?.uri

    private data class LyricTarget(val suffix: String?, val uri: Uri, val created: Boolean = false)

    private fun lyricVersions(doc: Uri, suffixes: List<String?>, writing: Boolean = false,
        create: Boolean = false): List<LyricTarget> {
        if (!DocumentsContract.isTreeUri(doc)) return emptyList()
        if (writing) FolderGrants(app).ensureMusicWrite(doc)
        val id = DocumentsContract.getDocumentId(doc)
        val tree = DocumentsContract.getTreeDocumentId(doc)
        val parent = runCatching { DocumentsContract.findDocumentPath(resolver, doc)?.path?.dropLast(1)?.lastOrNull() }
            .getOrNull() ?: if (doc.authority == "com.android.externalstorage.documents") {
            id.substringBeforeLast('/', id.substringBefore(':') + ":").takeIf { it == tree || it.startsWith("$tree/") ||
                (tree.endsWith(':') && it.startsWith(tree)) }
        } else null
        parent ?: return emptyList()
        val name = resolver.query(doc, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return emptyList()
        val stem = name.substringBeforeLast('.')
        val targets = suffixes.map { suffix -> stem + (suffix?.let { ".$it" } ?: "") + ".lrc" }
        val siblings = DocumentsContract.buildChildDocumentsUriUsingTree(doc, parent)
        val found = mutableMapOf<Int, Uri>()
        val priorIds = if (create) hashSetOf<String>() else null
        resolver.query(siblings, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE),
            null, null, null)?.use { cursor ->
            val key = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val label = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            if (writing && (cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
                    cursor.extras.containsKey(DocumentsContract.EXTRA_ERROR))) throw IOException("Incomplete folder")
            while (cursor.moveToNext()) {
                val sibling = cursor.getString(label).orEmpty()
                val other = cursor.getString(key)
                if (writing && (other.isNullOrBlank() || sibling.isBlank())) throw IOException("Incomplete folder entry")
                if (other == null) continue
                priorIds?.add(other)
                if (writing && other != id && cursor.getString(2).orEmpty().startsWith("audio/") &&
                    sibling.substringBeforeLast('.').equals(stem, ignoreCase = true))
                    throw SidecarFailure(SidecarIssue.AMBIGUOUS)
                if (!sibling.endsWith(".lrc", ignoreCase = true)) continue
                val index = targets.indexOfFirst { sibling.equals(it, ignoreCase = true) }
                if (index < 0) continue
                if (index in found) {
                    if (writing) throw SidecarFailure(SidecarIssue.AMBIGUOUS)
                    continue
                }
                if (other == id || cursor.getString(2) == Document.MIME_TYPE_DIR) return emptyList()
                found[index] = DocumentsContract.buildDocumentUriUsingTree(doc, other)
                if (!writing && found.size == targets.size) break
            }
        } ?: return emptyList()
        if (found.isEmpty() && create) {
            val uri = DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(doc, parent),
                "application/octet-stream", targets.single()) ?: return emptyList()
            if (treeKey(uri) != treeKey(doc) || documentKey(uri) == null || documentKey(uri) == documentKey(doc)) return emptyList()
            if (DocumentsContract.getDocumentId(uri) in requireNotNull(priorIds)) throw SidecarFailure(SidecarIssue.AMBIGUOUS)
            val label = resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
            if (!targets.single().equals(label, ignoreCase = true)) {
                discardEmpty(uri)
                throw SidecarFailure(SidecarIssue.AMBIGUOUS)
            }
            return listOf(LyricTarget(suffixes.single(), uri, created = true))
        }
        return suffixes.mapIndexedNotNull { index, suffix -> found[index]?.let { LyricTarget(suffix, it) } }
    }

    private fun readLyrics(input: InputStream) = parseBytes(readBounded(input))

    private fun readBounded(input: InputStream) = readBounded(input, MAX_LRC)

    private fun readBounded(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val bytes = ByteArray(8192)
        while (true) {
            val count = input.read(bytes)
            if (count < 0) return output.toByteArray()
            if (count == 0) throw IOException("Empty lyric read")
            if (count > limit - output.size()) throw IOException("LRC is too large")
            output.write(bytes, 0, count)
        }
    }
}
