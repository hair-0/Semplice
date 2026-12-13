package app.semplice.player.playback

import android.content.Context
import android.icu.text.Transliterator
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable internal data class SavedLanguages(
    val mode: SongTextMode?, val titles: Map<String, String>, val versions: Map<String, String>
)
@Serializable private data class Translation(
    val title: String, val digest: String, val lines: List<String>, val source: List<String> = emptyList(),
    val sidecarDigest: String? = null, val origin: List<String> = emptyList(),
    val previous: Translation? = null,
)

internal class SongLanguages(context: Context,
    private val sidecar: suspend (String, TextLanguage) -> Pair<String, List<LyricLine>>? = { _, _ -> null },
) {
    internal suspend fun exportVersionData(id: String, title: String): SavedLanguages = withContext(Dispatchers.IO) {
        saves.withLock {
            val tags = (prefs.getStringSet("versions:$id", emptySet()).orEmpty() + setOf("zh", "ja")).sorted()
            val names = linkedMapOf<String, String>()
            val rows = linkedMapOf<String, String>()
            for (code in tags) {
                val lang = TextLanguage.from(code)
                cachedName(id, title, lang)?.let { names[code] = it }
                loadVersion(id, title, lang)?.let { rows[code] = Json.encodeToString(it) }
            }
            SavedLanguages(own(id), names, rows)
        }
    }

    internal suspend fun restoreVersionData(id: String, title: String, saved: SavedLanguages) = withContext(Dispatchers.IO) {
        val incoming = saved.titles.keys + saved.versions.keys
        require(incoming.size <= 256 && incoming.all { TextLanguage.from(it).code == it && it != "original" })
        val decoded = saved.versions.mapValues { (_, text) ->
            Json.decodeFromString<Translation>(text).also { require(it.lines.size <= 5000 && it.source.size <= 5000) }
        }
        saves.withLock {
            val tags = prefs.getStringSet("versions:$id", emptySet()).orEmpty() + setOf("zh", "ja") + incoming
            val edit = prefs.edit()
            for (code in tags) {
                val lang = TextLanguage.from(code)
                val key = cacheKey(id, title, lang)
                val entry = decoded[code]
                if (entry != null) write(lyricKey(id, lang), entry) else AtomicFile(File(directory, lyricKey(id, lang))).delete()
                val name = saved.titles[code]
                if (name == null) edit.remove("title:$key").remove("same:$key")
                else edit.putString("title:$key", name).putBoolean("same:$key", name == title)
            }
            edit.putStringSet("versions:$id", incoming)
            if (saved.mode == null) edit.remove(modeKey(id)) else edit.putString(modeKey(id), Json.encodeToString(saved.mode))
            check(edit.commit())
            changed(id)
        }
    }

    private val prefs = context.getSharedPreferences("song-language", Context.MODE_PRIVATE)
    private val directory = File(context.filesDir, "song-translations")
    private val saves = kotlinx.coroutines.sync.Mutex()
    val revision = MutableStateFlow(0)
    internal var invalidate: (String?) -> Unit = {}
    fun version(id: String) = prefs.getLong("translation-revision:$id", 0)
    private fun changed(id: String?) {
        if (id != null) prefs.edit().putLong("translation-revision:$id", version(id) + 1L).apply()
        revision.update { it + 1 }
        invalidate(id)
    }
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
        changed(id)
    }

    private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()).toHexString()
    private fun cacheKey(id: String, title: String, target: TextLanguage) = hash("$id\u0000$title\u0000$target")
    // Title keys include only the source title. Lyric versions follow the stable recording ID
    // and are matched to the original text and occurrence, independent of title and timestamps.
    private fun lyricKey(id: String, target: TextLanguage) = hash("lyrics\u0000$id\u0000${target.code}")
    private fun cachedName(id: String, title: String, target: TextLanguage): String? {
        if (target == TextLanguage.ORIGINAL) return null
        val key = cacheKey(id, title, target)
        // Legacy caches stored the original title even when only lyrics were translated.
        return prefs.getString("title:$key", null)?.takeIf {
            it.isNotBlank() && (it != title || prefs.getBoolean("same:$key", false))
        }
    }

    internal suspend fun migrateLegacy(id: String, title: String) {
        for (target in listOf(TextLanguage.CHINESE, TextLanguage.JAPANESE)) {
            if (prefs.contains("title:" + cacheKey(id, title, target)) && !File(directory, lyricKey(id, target)).isFile)
                saves.withLock { loadVersion(id, title, target) }
        }
    }

    fun available(id: String, title: String, target: TextLanguage) =
        isSource(target, sourceTag(title)) || cachedName(id, title, target) != null

    fun displayTag(text: String, source: String, selected: String): String {
        if (source != "zh") return source
        if (selected.chineseForm != ChineseForm.ORIGINAL) return selected
        return if (script(text.take(256), ChineseForm.SIMPLIFIED, false) == text.take(256)) "zh-Hans" else "zh-Hant"
    }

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

    private fun titlePart(id: String, original: String, tag: String, fallback: Boolean): String? {
        if (tag == "original") return original
        val target = TextLanguage.from(tag)
        val source = sourceTag(original)
        val translated = cachedName(id, original, target)
        val actual = if (translated != null) target.code else source
        if (!fallback && translated == null && !isSource(target, source)) return null
        val text = translated ?: original
        return if (actual == "zh") script(text, tag.chineseForm, false) else text
    }

    fun title(id: String, original: String, mode: SongTextMode = mode(id)): String {
        val display = mode.options
        val first = titlePart(id, original, display.title, true) ?: original
        val other = display.extraTitle?.let { titlePart(id, original, it, false) }
        return if (other.isNullOrBlank() || other == first) first else "$first · $other"
    }

    fun titleTags(id: String, original: String, display: DisplayLanguages): Pair<String,String> {
        val source = sourceTag(original)
        fun actual(tag: String): String {
            val target = TextLanguage.from(tag)
            val cached = cachedName(id, original, target)
            return displayTag(cached ?: original, if (cached != null) target.code else source, tag)
        }
        val primary = actual(display.title)
        val extra = display.extraTitle?.takeIf {
            val secondary = titlePart(id, original, it, false)
            !secondary.isNullOrBlank() && secondary != titlePart(id, original, display.title, true)
        }?.let(::actual)
        return primary to (extra ?: "off")
    }

    private fun loadVersion(id: String, title: String, target: TextLanguage): Translation? {
        val key = lyricKey(id, target)
        read(key)?.let { return it }
        val old = cacheKey(id, title, target)
        if (!prefs.contains("title:$old")) return null
        val legacy = read(old) ?: return null
        try { write(key, legacy) } catch (_: java.io.IOException) { /* Read even without free space. */ }
        return legacy
    }

    private fun fingerprint(lines: List<LyricLine>) = hash(Json.encodeToString(lines))

    private fun alignedLines(cached: Translation?, lines: List<LyricLine>): List<String> = when {
        cached == null -> emptyList()
        cached.source.isNotEmpty() -> reuseTranslations(cached.source, cached.lines, lines)
        cached.lines.size == lines.size && cached.digest == fingerprint(lines) -> cached.lines
        else -> emptyList()
    }

    fun consented(destination: String) = prefs.getBoolean("translate:" + hash(destination), false)
    fun rememberConsent(destination: String) {
        prefs.edit().putBoolean("translate:" + hash(destination), true).apply()
    }

    /** Read-only source resolution. Never contacts a model, including when AI is disabled. */
    suspend fun equivalents(id: String, title: String, lines: List<LyricLine>, target: TextLanguage,
        rememberAlignment: Boolean = true): List<String> =
        withContext(Dispatchers.IO) {
            if (target == TextLanguage.ORIGINAL || lines.isEmpty()) return@withContext List(lines.size) { "" }
            val key = lyricKey(id, target)
            val cached = saves.withLock { loadVersion(id, title, target) }
            val aligned = alignedLines(cached, lines)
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
            if (rememberAlignment && result.any(String::isNotBlank) && (cached?.source != lines.map { it.text } || cached.lines != result ||
                currentDigest != null && currentDigest != cached.sidecarDigest)) {
                val name = local?.first?.takeIf(String::isNotBlank) ?: cached?.title ?: title
                try {
                    saves.withLock {
                        // A slow provider read must not roll back a concurrently approved change.
                        currentCoroutineContext().ensureActive()
                        if (read(key) == cached) {
                            write(key, Translation(name, fingerprint(lines), result, lines.map { it.text },
                                currentDigest ?: cached?.sidecarDigest, origins, cached?.previous))
                            rememberVersion(id, target)
                            local?.first?.takeIf { it.isNotBlank() && it != title && !available(id, title, target) }?.let {
                                prefs.edit().putString("title:" + cacheKey(id, title, target), it).apply()
                            }
                            changed(id)
                        }
                    }
                } catch (_: java.io.IOException) { /* Display sidecars even on a full volume. */ }
            }
            result
        }

    suspend fun sheet(id: String, title: String, original: LyricSheet, selected: SongTextMode = mode(id),
        rememberSource: Boolean = true): LyricSheet =
        withContext(Dispatchers.Default) {
            if (original.lines.isEmpty()) return@withContext original
            val source = sourceLyricsTag(original.lines)
            val options = selected.options
            val translations = options.lyricTargets.filterNot { it == TextLanguage.ORIGINAL }.associateWith { target ->
                try {
                    when {
                        !isSource(target, source) -> equivalents(id, title, original.lines, target, rememberAlignment = rememberSource)
                        // A script-based guess can be wrong, especially for two Latin languages.
                        // Never hide an already approved version on the strength of that guess.
                        target.code in prefs.getStringSet("versions:$id", emptySet()).orEmpty() -> withContext(Dispatchers.IO) {
                            alignedLines(saves.withLock { loadVersion(id, title, target) }, original.lines)
                        }
                        else -> emptyList()
                    }
                } catch (_: java.io.IOException) { emptyList() }
            }
            original.copy(lines = original.lines.mapIndexed { index, line ->
                fun render(tag: String, fallback: Boolean): String? {
                    val target = TextLanguage.from(tag)
                    val translated = translations[target]?.getOrNull(index)?.takeIf { it.isNotBlank() }
                    val local = translated == null && isSource(target, source)
                    val raw = if (local) line.text else translated
                    if (raw.isNullOrBlank()) return if (fallback) line.text else null
                    return if ((if (local) source else target.code) == "zh")
                        script(raw, tag.chineseForm, false) else raw
                }
                val primary = render(options.main, true) ?: line.text
                val secondary = options.sub?.let { render(it, false) }?.takeIf { it != primary && it.isNotBlank() }
                val sameTiming = primary == line.text || (source == "zh" && options.main.chineseForm != ChineseForm.ORIGINAL &&
                    primary.length == line.text.length)
                line.copy(text = primary, translation = secondary, words = if (sameTiming) line.words else emptyList())
            })
        }

    private fun read(key: String) = try {
        AtomicFile(File(directory, key)).openRead().bufferedReader().use { Json.decodeFromString<Translation>(it.readText()) }
    } catch (_: java.io.FileNotFoundException) { null }
    catch (_: IllegalArgumentException) { null }

    private fun write(key: String, data: Translation) {
        directory.mkdirs()
        val file = AtomicFile(File(directory, key))
        val out = file.startWrite()
        try {
            out.write(Json.encodeToString(data).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: Exception) { file.failWrite(out); throw e }
    }

    suspend fun canUndo(id: String, title: String, target: TextLanguage = TextLanguage.CHINESE) = withContext(Dispatchers.IO) {
        try { saves.withLock { loadVersion(id, title, target)?.previous != null } }
        catch (_: java.io.IOException) { false }
    }

    suspend fun undo(id: String, title: String, source: List<LyricLine>, target: TextLanguage = TextLanguage.CHINESE): Boolean = withContext(Dispatchers.IO) {
        val key = lyricKey(id, target)
        saves.withLock {
            val previous = loadVersion(id, title, target)?.previous ?: return@withLock false
            if (previous.source != source.map { it.text }) throw LyricsChanged()
            write(key, previous)
            changed(id)
            true
        }
    }

    suspend fun savedVersions(id: String, title: String): List<String> = withContext(Dispatchers.IO) {
        val saved = prefs.getStringSet("versions:$id", emptySet()).orEmpty()
        (saved + setOf("zh", "ja")).filter { code ->
            val target = TextLanguage.from(code)
            cachedName(id, title, target) != null || try {
                saves.withLock { loadVersion(id, title, target)?.lines?.any(String::isNotBlank) == true }
            } catch (_: java.io.IOException) { false }
        }
    }

    private fun rememberVersion(id: String, target: TextLanguage) {
        val key = "versions:$id"
        val saved = prefs.getStringSet(key, emptySet()).orEmpty()
        if (target.code !in saved) prefs.edit().putStringSet(key, saved + target.code).apply()
    }

    private fun rememberName(id: String, original: String, target: TextLanguage, value: String, confirmed: Boolean = false) {
        rememberVersion(id, target)
        if (value.isBlank() || !confirmed && value == original) return
        val key = cacheKey(id, original, target)
        prefs.edit().putString("title:$key", value).apply {
            if (confirmed && value == original) putBoolean("same:$key", true)
            else remove("same:$key")
        }.apply()
    }

    suspend fun saveTitle(id: String, original: String, target: TextLanguage, name: String) {
        require(target != TextLanguage.ORIGINAL && name.isNotBlank())
        saves.withLock {
            currentCoroutineContext().ensureActive()
            rememberName(id, original, target, name, confirmed = true)
            changed(id)
        }
    }

    suspend fun save(id: String, originalTitle: String, source: List<LyricLine>, target: TextLanguage,
        values: List<String>, sidecarDigest: String? = null, origin: String = "AI",
        replace: Set<Int> = emptySet(), expected: List<String>? = null, confirmedTitle: Boolean = false) = withContext(Dispatchers.IO) {
        require(target != TextLanguage.ORIGINAL && values.size == source.size + 1)
        saves.withLock {
            val key = lyricKey(id, target)
            val old = loadVersion(id, originalTitle, target)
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
            currentCoroutineContext().ensureActive()
            write(key, Translation(savedTitle, snapshot.digest, lines, text, sidecarDigest ?: old?.sidecarDigest, nextOrigins, backup))
            rememberName(id, originalTitle, target, values.first(), confirmedTitle)
            changed(id)
        }
    }
}

/** Key by source text and occurrence. A repeated chorus can have distinct translations. */
internal fun reuseTranslations(previous: List<String>, values: List<String>, lines: List<LyricLine>): List<String> {
    val slots = mutableMapOf<String, ArrayDeque<String>>()
    previous.zip(values).forEach { (text, value) -> slots.getOrPut(text) { ArrayDeque() }.addLast(value) }
    return lines.map { slots[it.text]?.removeFirstOrNull().orEmpty() }
}
