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
@Serializable internal data class SongTextMode(val language: TextLanguage = TextLanguage.ORIGINAL, val form: ChineseForm = ChineseForm.ORIGINAL)
@Serializable private data class Translation(val title: String, val digest: String, val lines: List<String>)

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

    fun title(id: String, original: String, mode: SongTextMode = mode(id)): String {
        val key = cacheKey(id, original, mode.language)
        val translated = if (mode.language == TextLanguage.ORIGINAL) null else prefs.getString("title:$key", null)
        val japanese = if (translated != null) mode.language == TextLanguage.JAPANESE
            else isJapanese(original) || prefs.getBoolean("jp:$id", false)
        return script(translated ?: original, mode.form, japanese)
    }

    private fun fingerprint(lines: List<LyricLine>) = hash(Json.encodeToString(lines))

    suspend fun sheet(id: String, title: String, original: LyricSheet, selected: SongTextMode = mode(id)): LyricSheet = withContext(Dispatchers.Default) {
        val mode = selected
        val japanese = isJapanese(title) || original.lines.any { isJapanese(it.text) }
        if (original.lines.isNotEmpty() && prefs.getBoolean("jp:$id", false) != japanese) {
            prefs.edit().putBoolean("jp:$id", japanese).apply()
            revision.update { it + 1 }
        }
        val translated = if (mode.language != TextLanguage.ORIGINAL) withContext(Dispatchers.IO) {
            runCatching {
                val file = AtomicFile(File(directory, cacheKey(id, title, mode.language)))
                file.openRead().bufferedReader().use { Json.decodeFromString<Translation>(it.readText()) }
            }.getOrNull()?.takeIf { it.digest == fingerprint(original.lines) && it.lines.size == original.lines.size }
        } else null
        val fromFile = if (translated == null && mode.language != TextLanguage.ORIGINAL && original.lines.isNotEmpty()) {
            try { sidecar(id, mode.language)?.takeIf { it.second.map(LyricLine::timeMs) == original.lines.map(LyricLine::timeMs) } }
            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel } catch (_: Exception) { null }
        } else null
        if (fromFile != null) {
            save(id, title, original.lines, mode.language, listOf(fromFile.first.ifBlank { title }) + fromFile.second.map(LyricLine::text))
        }
        original.copy(lines = original.lines.mapIndexed { index, line ->
            line.copy(text = script(translated?.lines?.get(index) ?: fromFile?.second?.get(index)?.text ?: line.text, mode.form,
                if (translated == null && fromFile == null) japanese else mode.language == TextLanguage.JAPANESE))
        })
    }

    suspend fun save(id: String, originalTitle: String, source: List<LyricLine>, target: TextLanguage, values: List<String>) =
        withContext(Dispatchers.IO) {
            require(target != TextLanguage.ORIGINAL && values.size == source.size + 1)
            saves.withLock {
            directory.mkdirs()
            val key = cacheKey(id, originalTitle, target)
            val data = Translation(values.first(), fingerprint(source), values.drop(1))
            val file = AtomicFile(File(directory, key))
            val out = file.startWrite()
            try {
                out.write(Json.encodeToString(data).encodeToByteArray())
                file.finishWrite(out)
            } catch (e: Exception) { file.failWrite(out); throw e }
            prefs.edit().putString("title:$key", data.title).apply()
            revision.update { it + 1 }
            }
        }
}
