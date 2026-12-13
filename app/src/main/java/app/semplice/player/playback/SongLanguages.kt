package app.semplice.player.playback

import android.content.Context
import android.icu.text.Transliterator
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal enum class TextLanguage { ORIGINAL, CHINESE, JAPANESE }
internal enum class ChineseForm { ORIGINAL, SIMPLIFIED, TRADITIONAL }
@Serializable internal data class SongTextMode(val language: TextLanguage = TextLanguage.ORIGINAL, val form: ChineseForm = ChineseForm.ORIGINAL, val bilingual: Boolean = false)
@Serializable private data class Translation(
    val title: String, val digest: String, val lines: List<String>, val source: List<String> = emptyList(),
    val sidecarDigest: String? = null, val origin: List<String> = emptyList(),
    val previous: Translation? = null,
)

internal class SongLanguages(context: Context,
    private val sidecar: suspend (String, TextLanguage) -> Pair<String, List<LyricLine>>? = { _, _ -> null },
) {
    private val prefs = context.getSharedPreferences("song-language", Context.MODE_PRIVATE)
    private val directory = File(context.filesDir, "song-translations")
    private val saves = kotlinx.coroutines.sync.Mutex()
    val revision = MutableStateFlow(0)
    private val chinese = object : ThreadLocal<MutableMap<ChineseForm, Transliterator>>() {
        override fun initialValue() = mutableMapOf<ChineseForm, Transliterator>()
    }

    private fun modeKey(id: String?) = if (id == null) "global" else "mode:$id"
    fun own(id: String?): SongTextMode? = prefs.getString(modeKey(id), null)?.let {
        runCatching { Json.decodeFromString<SongTextMode>(it) }.getOrNull()
    }
    fun mode(id: String) = own(id) ?: own(null) ?: SongTextMode()

    fun choose(id: String?, value: SongTextMode?) {
        prefs.edit().apply {
            if (value == null) remove(modeKey(id)) else putString(modeKey(id), Json.encodeToString(value))
        }.apply()
        revision.update { it + 1 }
    }

    private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).toHexString()
    private fun cacheKey(id: String, title: String, target: TextLanguage) = hash("$id\u0000$title\u0000$target")
    fun available(id: String, title: String, target: TextLanguage) =
        target == TextLanguage.ORIGINAL || prefs.contains("title:" + cacheKey(id, title, target))

    private fun isJapanese(value: String) = value.any { it.code in 0x3040..0x30ff }

    private fun script(value: String, form: ChineseForm, japanese: Boolean): String {
        if (japanese || form == ChineseForm.ORIGINAL || value.none { it.code in 0x3400..0x9fff }) return value
        val converter = chinese.get()!!.getOrPut(form) {
            Transliterator.getInstance(if (form == ChineseForm.SIMPLIFIED) "Traditional-Simplified" else "Simplified-Traditional")
        }
        return converter.transliterate(value)
    }

    fun nextChineseForm(current: ChineseForm, sample: String): ChineseForm = when (current) {
        ChineseForm.SIMPLIFIED -> ChineseForm.TRADITIONAL
        ChineseForm.TRADITIONAL -> ChineseForm.SIMPLIFIED
        ChineseForm.ORIGINAL -> if (script(sample, ChineseForm.SIMPLIFIED, false) == sample)
            ChineseForm.TRADITIONAL else ChineseForm.SIMPLIFIED
    }

    fun title(id: String, original: String, mode: SongTextMode = mode(id)): String {
        val key = cacheKey(id, original, mode.language)
        val translated = if (mode.language == TextLanguage.ORIGINAL) null else prefs.getString("title:$key", null)
        val japanese = if (translated != null) mode.language == TextLanguage.JAPANESE
            else isJapanese(original) || prefs.getBoolean("jp:$id", false)
        return script(translated ?: original, mode.form, japanese)
    }

    private fun fingerprint(lines: List<LyricLine>) = hash(Json.encodeToString(lines))

    fun consented(destination: String) = prefs.getBoolean("translate:" + hash(destination), false)
    fun rememberConsent(destination: String) {
        prefs.edit().putBoolean("translate:" + hash(destination), true).apply()
    }

    /** Read-only source resolution. Never contacts a model, including when AI is disabled. */
    suspend fun equivalents(id: String, title: String, lines: List<LyricLine>, target: TextLanguage): List<String> =
        withContext(Dispatchers.IO) {
            if (target == TextLanguage.ORIGINAL || lines.isEmpty()) return@withContext List(lines.size) { "" }
            val key = cacheKey(id, title, target)
            val cached = saves.withLock { read(key) }
            val aligned = when {
                cached == null -> emptyList()
                cached.source.isNotEmpty() -> reuseTranslations(cached.source, cached.lines, lines)
                cached.digest == fingerprint(lines) && cached.lines.size == lines.size -> cached.lines
                else -> emptyList()
            }
            val local = try { sidecar(id, target) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            val currentDigest = local?.second?.let(::fingerprint)
            // The old .zh.lrc may keep its original timestamps after edits to the main LRC.
            // Only match by time when this companion is new. A cached match follows the text instead.
            val source = if (currentDigest == cached?.sidecarDigest) emptyList() else local?.second.orEmpty()
            val paired = if (source.any { !it.translation.isNullOrBlank() }) {
                reuseTranslations(source.map { it.text }, source.map { it.translation.orEmpty() }, lines)
            } else null
            val byTime = source.filter { it.timeMs != null }.associateBy { it.timeMs }
            val plain = lines.size == source.size && lines.all { it.timeMs == null } && source.all { it.timeMs == null }
            val origins = cached?.let { reuseTranslations(it.source, it.origin, lines) }.orEmpty()
            val result = lines.mapIndexed { i, line ->
                // Only a reviewed replacement may take precedence over existing embedded text.
                if (origins.getOrNull(i)?.startsWith("override:") == true && !aligned.getOrNull(i).isNullOrBlank()) {
                    return@mapIndexed aligned[i]
                }
                val embedded = line.translation.takeIf { target == TextLanguage.CHINESE }
                val sibling = if (plain) source[i] else byTime[line.timeMs]
                val companion = if (paired != null) paired[i] else sibling?.text
                embedded?.takeIf { it.isNotBlank() } ?: companion?.takeIf { it.isNotBlank() } ?: aligned.getOrNull(i).orEmpty()
            }
            // Remember timestamp-matched translations before a later calibration changes the clock.
            if (result.any(String::isNotBlank) && (cached?.source != lines.map { it.text } || cached.lines != result ||
                currentDigest != null && currentDigest != cached.sidecarDigest)) {
                val name = local?.first?.takeIf(String::isNotBlank) ?: cached?.title ?: title
                try {
                    saves.withLock {
                        // A slow provider read must not roll back a concurrently approved change.
                        if (read(key) == cached) write(key, Translation(name, fingerprint(lines), result, lines.map { it.text },
                            currentDigest ?: cached?.sidecarDigest, origins, cached?.previous))
                    }
                } catch (_: java.io.IOException) { /* Display sidecars even on a full volume. */ }
            }
            result
        }

    suspend fun sheet(id: String, title: String, original: LyricSheet, selected: SongTextMode = mode(id)): LyricSheet =
        withContext(Dispatchers.Default) {
            val japanese = isJapanese(title) || original.lines.any { isJapanese(it.text) }
            if (original.lines.isNotEmpty() && prefs.getBoolean("jp:$id", false) != japanese) {
                prefs.edit().putBoolean("jp:$id", japanese).apply()
                revision.update { it + 1 }
            }
            val language = if (selected.bilingual) TextLanguage.CHINESE else selected.language
            val translations = equivalents(id, title, original.lines, language)
            original.copy(lines = original.lines.mapIndexed { index, line ->
                val translated = translations[index].takeIf { it.isNotBlank() }
                if (selected.bilingual) {
                    line.copy(translation = translated?.let { script(it, selected.form, false) })
                } else {
                    val text = script(translated ?: line.text, selected.form,
                        if (translated != null) language == TextLanguage.JAPANESE else japanese)
                    line.copy(text = text, translation = null,
                        words = if (translated != null || text.length != line.text.length) emptyList() else line.words)
                }
            })
        }

    private fun read(key: String) = try {
        AtomicFile(File(directory, key)).openRead().bufferedReader().use { Json.decodeFromString<Translation>(it.readText()) }
    } catch (_: java.io.FileNotFoundException) { null }
    catch (_: kotlinx.serialization.SerializationException) { null }

    private fun write(key: String, data: Translation) {
        directory.mkdirs()
        val file = AtomicFile(File(directory, key))
        val out = file.startWrite()
        try {
            out.write(Json.encodeToString(data).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) { file.failWrite(out); throw e }
        prefs.edit().putString("title:$key", data.title).apply()
        revision.update { it + 1 }
    }

    suspend fun canUndo(id: String, title: String) = withContext(Dispatchers.IO) {
        try { saves.withLock { read(cacheKey(id, title, TextLanguage.CHINESE))?.previous != null } }
        catch (_: java.io.IOException) { false }
    }

    suspend fun undo(id: String, title: String, source: List<LyricLine>): Boolean = withContext(Dispatchers.IO) {
        val key = cacheKey(id, title, TextLanguage.CHINESE)
        saves.withLock {
            val previous = read(key)?.previous ?: return@withLock false
            if (previous.source != source.map { it.text }) throw LyricsChanged()
            write(key, previous)
            true
        }
    }

    suspend fun save(id: String, originalTitle: String, source: List<LyricLine>, target: TextLanguage,
        values: List<String>, sidecarDigest: String? = null, origin: String = "AI",
        replace: Set<Int> = emptySet(), expected: List<String>? = null) = withContext(Dispatchers.IO) {
        require(target != TextLanguage.ORIGINAL && values.size == source.size + 1)
        saves.withLock {
            val key = cacheKey(id, originalTitle, target)
            val old = read(key)
            val text = source.map { it.text }
            val previous = old?.let { reuseTranslations(it.source, it.lines, source) } ?: List(source.size) { "" }
            val origins = old?.let { reuseTranslations(it.source, it.origin, source) }.orEmpty()
            if (expected != null && previous != expected) throw LyricsChanged()
            val lines = source.indices.map { index ->
                if (index !in replace && previous[index].isNotBlank()) previous[index]
                else values[index + 1].ifBlank { previous[index] }
            }
            val nextOrigins = source.indices.map { index ->
                when {
                    previous[index] == lines[index] -> origins.getOrNull(index).orEmpty()
                    index in replace -> "override:$origin"
                    else -> origin
                }
            }
            val savedTitle = values.first().ifBlank { old?.title ?: originalTitle }
            val snapshot = Translation(old?.title ?: originalTitle, fingerprint(source), previous, text, old?.sidecarDigest, origins)
            val backup = if (previous == lines) old?.previous else snapshot
            write(key, Translation(savedTitle, snapshot.digest, lines, text, sidecarDigest ?: old?.sidecarDigest, nextOrigins, backup))
        }
    }
}

/** Key by source text and occurrence. A repeated chorus can have distinct translations. */
internal fun reuseTranslations(previous: List<String>, values: List<String>, lines: List<LyricLine>): List<String> {
    val slots = mutableMapOf<String, ArrayDeque<String>>()
    previous.zip(values).forEach { (text, value) -> slots.getOrPut(text) { ArrayDeque() }.addLast(value) }
    return lines.map { slots[it.text]?.removeFirstOrNull().orEmpty() }
}
