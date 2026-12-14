package app.semplice.player.playback

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Keep epsilon's wire keys so restored songs retain their saved readings and cues. */
@Serializable
internal data class LyricExtra(
    val source: String,
    val kana: String? = null,
    val roman: String? = null,
    val at: Long? = null,
    val end: Long? = null,
    val cues: List<LyricWord> = emptyList(),
    @SerialName("starred") private val retiredStar: Boolean = false,
) {
    // Ignore obsolete line bookmarks without stripping readings from the same record.
    fun retained(): LyricExtra? {
        if (source.length !in 1..4000 || '\u0000' in source) return null
        val reading = kana?.takeIf { VocalLayer(it).valid() }
        val romanized = roman?.takeIf { VocalLayer(it).valid() }
        val timed = cues.takeIf {
            at != null && end != null && end > at && it.isNotEmpty() && it.last().endMs == end &&
                VocalLayer(source, at, end, it).valid()
        }.orEmpty()
        return if (reading == null && romanized == null && timed.isEmpty()) null else
            LyricExtra(source, reading, romanized, at.takeIf { timed.isNotEmpty() }, end.takeIf { timed.isNotEmpty() }, timed)
    }
}

internal val lyricLayerKeys = setOf("lead", "translated", "kana", "roman", "back", "percent")
internal fun Context.lyricLayerPreferences(): SharedPreferences = getSharedPreferences("lyric-study", Context.MODE_PRIVATE)

/** Cleanup runs during background recovery and touches only the app's old, derived SQLite indexes. */
internal fun removeRetiredLyricIndex(context: Context) {
    for (name in listOf("study.sqlite", "study.tmp")) {
        val index = File(context.noBackupFilesDir, name)
        if (index.exists()) SQLiteDatabase.deleteDatabase(index)
    }
}

internal data class LyricLayers(
    val lead: Boolean = true,
    val translated: Boolean = true,
    val kana: Boolean = false,
    val roman: Boolean = false,
    val back: Boolean = true,
    val percent: Int = 75,
) {
    fun save(prefs: SharedPreferences) {
        prefs.edit().putBoolean("lead", lead).putBoolean("translated", translated).putBoolean("kana", kana)
            .putBoolean("roman", roman).putBoolean("back", back).putInt("percent", percent.coerceIn(50, 110)).apply()
    }
    companion object {
        fun load(prefs: SharedPreferences) = LyricLayers(
            prefs.getBoolean("lead", true), prefs.getBoolean("translated", true),
            prefs.getBoolean("kana", false), prefs.getBoolean("roman", false),
            prefs.getBoolean("back", true), prefs.getInt("percent", 75).coerceIn(50, 110),
        )
    }
}

internal fun lineEnd(lines: List<LyricLine>, index: Int, duration: Long): Long? {
    val line = lines.getOrNull(index) ?: return null
    val start = line.timeMs ?: return null
    if (start < 0L || (duration > 0L && start >= duration)) return null
    val next = (index + 1 until lines.size).firstNotNullOfOrNull { i -> lines[i].timeMs?.takeIf { it > start } }
    return listOfNotNull(line.endMs, next, duration.takeIf { it > 0L }).filter { it > start }.minOrNull()
}

internal fun mergeLyricExtras(lines: List<LyricLine>, saved: Map<Int, LyricExtra>): List<LyricLine> {
    if (saved.isEmpty()) return lines
    return lines.mapIndexed { i, line ->
        val item = saved[i]?.takeIf { it.source == line.text }?.retained() ?: return@mapIndexed line
        val cues = item.cues.takeIf {
            line.words.isEmpty() && item.at == line.timeMs && it.isNotEmpty() &&
                (line.endMs == null || item.end == line.endMs) &&
                (lineEnd(lines, i, 0) ?: Long.MAX_VALUE) >= (item.end ?: 0)
        }.orEmpty()
        val layers = if (item.kana == null && item.roman == null) line.vocals else {
            val old = line.vocals ?: Vocals()
            old.copy(kana = old.kana ?: item.kana?.let { VocalLayer(it) },
                roman = old.roman ?: item.roman?.let { VocalLayer(it) })
        }
        line.copy(words = cues.ifEmpty { line.words }, vocals = layers)
    }
}

internal fun Map<Int, LyricExtra>.retainedLyricExtras(): Map<Int, LyricExtra> = buildMap {
    for ((index, row) in this@retainedLyricExtras) {
        if (index in 0 until 5000) row.retained()?.let { put(index, it) }
    }
}

internal fun storedLyricExtras(prefs: SharedPreferences, id: String): Map<Int, LyricExtra> =
    runCatching {
        Json.decodeFromString<Map<Int, LyricExtra>>(prefs.getString("lines:$id", null) ?: "{}").retainedLyricExtras()
    }.getOrDefault(emptyMap())

internal fun saveLyricExtras(prefs: SharedPreferences, id: String, lines: Map<Int, LyricExtra>): Boolean {
    val retained = lines.retainedLyricExtras()
    val json = Json.encodeToString(retained)
    if (json.length > 1024 * 1024) return false
    val editor = prefs.edit()
    if (retained.isEmpty()) editor.remove("lines:$id") else editor.putString("lines:$id", json)
    editor.apply()
    return true
}
