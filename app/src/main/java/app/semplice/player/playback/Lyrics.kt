package app.semplice.player.playback

import android.content.Context
import android.net.Uri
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class LyricLine(val timeMs: Long?, val text: String)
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
        valid
    }
}

private val timeTag = Regex("""\[([0-9]{1,4}):([0-9]{2})(?:[.:]([0-9]{1,3}))?]""")
private val offsetTag = Regex("""\[offset:([+-]?[0-9]+)]""", RegexOption.IGNORE_CASE)
private val otherTag = Regex("""^\[[A-Za-z][A-Za-z0-9]*:.*]$""")
private const val MAX_LRC = 512 * 1024
private const val DRAFT_HEADER = "SempliceLyrics/1\n"

internal fun encodeLyricDraft(lines: List<LyricLine>): ByteArray {
    if (!validLyricDraft(lines)) throw IOException("Invalid lyric draft")
    return (DRAFT_HEADER + Json.encodeToString(lines)).encodeToByteArray().also {
        if (it.size > MAX_LRC) throw IOException("Lyric draft is too large")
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
            timed.add(LyricLine((ms + offset).coerceAtLeast(0), lyric))
            if (timed.size >= 5_000) break
        }
        if (timed.size >= 5_000) break
    }
    return if (timed.isEmpty()) plain else timed.groupBy { it.timeMs }.entries.sortedBy { it.key }.map { (time, lines) ->
        LyricLine(time, lines.map { it.text }.distinct().joinToString("\n").take(4_000))
    }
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

internal fun portableLyrics(lines: List<LyricLine>): ByteArray = lines.joinToString("\n", postfix = "\n") { line ->
    val prefix = line.timeMs?.let { ms -> "[%02d:%02d.%03d]".format(java.util.Locale.ROOT,
        ms / 60000, ms / 1000 % 60, ms % 1000) }.orEmpty()
    line.text.lines().joinToString("\n") { prefix + it }
}.encodeToByteArray()

internal data class LyricBaseline(val lines: List<LyricLine>, val sidecar: String?)
internal class LyricsChanged : IOException("Lyrics changed since preview")

internal class LyricsStore(private val app: Context, private val documentFor: suspend (String) -> Uri? = { null }) {
    private val writes = kotlinx.coroutines.sync.Mutex()
    private val resolver get() = app.contentResolver
    private val directory get() = File(app.filesDir, "track-lyrics")

    suspend fun load(id: String, treeDocument: Uri?): LyricSheet = withContext(Dispatchers.IO) {
        val manual = file(id)
        try {
            if (manual.baseFile.isFile) return@withContext LyricSheet(manual.openRead().use(::readLyrics), imported = true)
            val sideload = treeDocument?.let(::siblingLyrics) ?: return@withContext LyricSheet()
            LyricSheet(resolver.openInputStream(sideload)?.use(::readLyrics).orEmpty())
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
        }
    }

    suspend fun import(id: String, source: Uri) = withContext(Dispatchers.IO) {
        val bytes = resolver.openInputStream(source)?.use(::readBounded) ?: throw IOException("Cannot open LRC")
        save(id, bytes)
    }

    suspend fun saveText(id: String, text: String) = withContext(Dispatchers.IO) {
        save(id, text.encodeToByteArray())
    }

    suspend fun saveDraft(id: String, lines: List<LyricLine>, baseline: LyricBaseline? = null) = withContext(Dispatchers.IO) {
        store(id, encodeLyricDraft(lines), lines, baseline)
    }

    private suspend fun save(id: String, bytes: ByteArray): Boolean {
        val lines = parseBytes(bytes)
        if (bytes.size > MAX_LRC || lines.isEmpty()) throw IOException("No lyrics")
        return store(id, bytes, lines)
    }

    private suspend fun store(id: String, original: ByteArray, lines: List<LyricLine>, baseline: LyricBaseline? = null): Boolean = writes.withLock {
        val doc = documentFor(id)
        if (baseline != null && (load(id, doc).lines != baseline.lines || sidecarStamp(doc) != baseline.sidecar)) throw LyricsChanged()
        val portable = portableLyrics(lines)
        val sibling = if (doc == null || portable.size > MAX_LRC) null else try {
            val destination = siblingLyrics(doc, create = true)
            destination?.let { uri -> resolver.openInputStream(uri)?.use(::readBounded)?.let { bytes -> uri to bytes } }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { null }
        if (baseline != null && sibling != null) {
            val previous = sibling.second
            val digest = MessageDigest.getInstance("SHA-256").digest(previous).toHexString()
            if (baseline.sidecar != digest && !(baseline.sidecar == null && previous.isEmpty())) throw LyricsChanged()
        }

        write(id, original)
        val (destination, previous) = sibling ?: return@withLock false
        if (previous.contentEquals(portable)) return@withLock true
        try { replaceSidecar(destination, previous, portable); true }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: LyricsChanged) { throw LyricsChanged() }
        catch (_: Exception) { false }
    }

    suspend fun companionLanguage(id: String, target: TextLanguage): Pair<String, List<LyricLine>>? = withContext(Dispatchers.IO) {
        val doc = documentFor(id) ?: return@withContext null
        val names = when (target) {
            TextLanguage.CHINESE -> listOf("zh", "zh-Hans", "zh-Hant")
            TextLanguage.JAPANESE -> listOf("ja")
            TextLanguage.ORIGINAL -> return@withContext null
        }
        for (name in names) {
            val version = siblingLyrics(doc, suffix = name) ?: continue
            val bytes = resolver.openInputStream(version)?.use(::readBounded) ?: continue
            val lines = parseBytes(bytes)
            if (lines.isNotEmpty()) {
                val title = Regex("""(?im)^\[ti:([^\]\r\n]{1,250})]""").find(bytes.decodeToString())?.groupValues?.get(1).orEmpty()
                return@withContext title to lines
            }
        }
        null
    }

    suspend fun exportVersion(id: String, lines: List<LyricLine>, suffix: String, title: String, fallback: Uri? = null): Boolean = withContext(Dispatchers.IO) {
        require(suffix in setOf("ja", "zh", "zh-Hans", "zh-Hant", "original") && validLyricDraft(lines))
        val safeTitle = title.filter { it != ']' && !it.isISOControl() }.take(250)
        val bytes = "[ti:$safeTitle]\n".encodeToByteArray() + portableLyrics(lines)
        require(bytes.size <= MAX_LRC)
        writes.withLock {
            val doc = if (fallback == null) documentFor(id) else null
            val out = fallback ?: doc?.let { siblingLyrics(it, true, suffix) } ?: return@withLock false
            val previous = resolver.openInputStream(out)?.use(::readBounded) ?: return@withLock false
            replaceSidecar(out, previous, bytes)
            true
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
            writeSibling(uri, before)
            check(resolver.openInputStream(uri)?.use(::readBounded)?.contentEquals(before) == true)
        }
        marker.delete()
    }

    suspend fun recoverWrites() = withContext(Dispatchers.IO) { writes.withLock {
        journalDir.listFiles().orEmpty().filter { it.name.endsWith(".json") }.forEach { runCatching { recoverSidecar(AtomicFile(it)) } }
    } }

    private fun replaceSidecar(uri: Uri, before: ByteArray, after: ByteArray) {
        if (before.contentEquals(after)) return
        check(journalDir.isDirectory || journalDir.mkdirs())
        val key = MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray()).toHexString()
        val marker = AtomicFile(File(journalDir, "$key.json"))
        if (marker.baseFile.exists()) recoverSidecar(marker)
        if (resolver.openInputStream(uri)?.use(::readBounded)?.contentEquals(before) != true) throw LyricsChanged()
        val data = kotlinx.serialization.json.Json.encodeToString(SidecarWrite(uri.toString(), bytes64(before), bytes64(after))).encodeToByteArray()
        if (journalDir.usableSpace < data.size + 65536L) throw IOException("Insufficient space for lyrics recovery")
        val out = marker.startWrite()
        try { out.write(data); marker.finishWrite(out) } catch (e: Exception) { marker.failWrite(out); throw e }
        try {
            writeSibling(uri, after)
            check(resolver.openInputStream(uri)?.use(::readBounded)?.contentEquals(after) == true)
            marker.delete()
        } catch (e: Exception) { runCatching { recoverSidecar(marker) }; throw e }
    }

    private fun writeSibling(uri: Uri, bytes: ByteArray) {
        val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException("Read-only document")
        stream.use { it.write(bytes) }
    }

    private fun write(id: String, bytes: ByteArray) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot store LRC")
        val file = file(id)
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    suspend fun clear(id: String) = withContext(Dispatchers.IO) { file(id).delete() }

    private fun file(id: String) = AtomicFile(File(directory, MessageDigest.getInstance("SHA-256")
        .digest(id.toByteArray()).joinToString("") { "%02x".format(it) } + ".lrc"))

    private fun siblingLyrics(doc: Uri, create: Boolean = false, suffix: String? = null): Uri? {
        if (!DocumentsContract.isTreeUri(doc)) return null
        val id = DocumentsContract.getDocumentId(doc)
        val tree = DocumentsContract.getTreeDocumentId(doc)
        val parent = runCatching { DocumentsContract.findDocumentPath(resolver, doc)?.path?.dropLast(1)?.lastOrNull() }
            .getOrNull() ?: if (doc.authority == "com.android.externalstorage.documents") {
            id.substringBeforeLast('/', id.substringBefore(':') + ":").takeIf { it == tree || it.startsWith("$tree/") ||
                (tree.endsWith(':') && it.startsWith(tree)) }
        } else null
        parent ?: return null
        val name = resolver.query(doc, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return null
        val target = name.substringBeforeLast('.') + (suffix?.let { ".$it" } ?: "") + ".lrc"
        val siblings = DocumentsContract.buildChildDocumentsUriUsingTree(doc, parent)
        val existing = resolver.query(siblings, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE),
            null, null, null)?.use { cursor ->
            val key = cursor.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val label = cursor.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            var found: Uri? = null
            while (cursor.moveToNext()) {
                val sibling = cursor.getString(label).orEmpty()
                if (create && cursor.getString(key) != id && cursor.getString(2).orEmpty().startsWith("audio/") &&
                    sibling.substringBeforeLast('.').equals(name.substringBeforeLast('.'), ignoreCase = true)) return null
                if (sibling.equals(target, ignoreCase = true)) {
                    found = cursor.getString(key)?.let { DocumentsContract.buildDocumentUriUsingTree(doc, it) }
                    if (!create && found != null) break
                }
            }
            found
        }
        if (existing != null || !create) return existing
        return DocumentsContract.createDocument(resolver,
            DocumentsContract.buildDocumentUriUsingTree(doc, parent), "application/octet-stream", target)
    }

    private fun readLyrics(input: InputStream) = parseBytes(readBounded(input))

    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val bytes = ByteArray(8192)
        while (true) {
            val count = input.read(bytes)
            if (count < 0) return output.toByteArray()
            if (output.size() + count > MAX_LRC) throw IOException("LRC is too large")
            output.write(bytes, 0, count)
        }
    }
}
