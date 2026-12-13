package app.semplice.player.playback

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal data class StudyReading(val kana: String, val roman: String)
internal data class StudyDefinition(val head: String, val reading: String, val meaning: String)

internal fun dictionaryEntry(text: String): List<StudyDefinition> {
    val tsv = text.split('\t',limit=3)
    if (tsv.size == 3) return listOf(StudyDefinition(tsv[0].trim(), tsv[1].trim(),tsv[2].trim()))
        .filter { it.head.isNotBlank() && it.meaning.isNotBlank() }
    if (" /" !in text || !text.endsWith('/')) return emptyList()
    val notation = text.substringBefore(" /")
    val form = notation.substringBefore(" [")
    val kana = notation.substringAfter(" [","").substringBefore(']').substringBefore(';').substringBefore('(')
    val meaning = text.substringAfter(" /").substringBefore("/EntL").trim('/').replace("/", " · ")
    if (meaning.isBlank()) return emptyList()
    return form.split(';').take(12).mapNotNull {
        val key = it.substringBefore('(').trim()
        if (key.isBlank()) null else StudyDefinition(key,kana.ifBlank { key },meaning)
    }
}

internal fun parseReadings(raw: String, expected: Set<Int>): Map<Int,StudyReading> {
    val body = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    val rows = Json.parseToJsonElement(body).jsonObject.getValue("lines").jsonArray
    val out = linkedMapOf<Int,StudyReading>()
    for (entry in rows) {
        val item = entry.jsonObject
        val id = item.getValue("id").jsonPrimitive.int
        require(id in expected && id !in out)
        fun value(name: String) = item.getValue(name).jsonPrimitive.let {
            require(it.isString && it.content.isNotBlank() && it.content.length <= 1000 && it.content.none(Char::isISOControl))
            it.content.trim()
        }
        out[id] = StudyReading(value("kana"),value("romaji"))
    }
    require(out.keys == expected)
    return out
}

/** Optional local TSV or EDICT2 pack. The live index is untouched until the import succeeds. */
internal object StudyDictionary {
    private val mutex = Mutex()
    private fun file(context: Context) = File(context.noBackupFilesDir,"study.sqlite")

    suspend fun remove(context: Context) = withContext(Dispatchers.IO) { mutex.withLock {
        SQLiteDatabase.deleteDatabase(file(context))
    } }

    suspend fun import(context: Context, uri: Uri) = withContext(Dispatchers.IO) { mutex.withLock {
        require(uri.scheme == "content")
        val output = file(context)
        val temp = File(output.parentFile,"study.tmp")
        SQLiteDatabase.deleteDatabase(temp)
        var count = 0
        try {
            SQLiteDatabase.openOrCreateDatabase(temp,null).use { db ->
                db.execSQL("CREATE TABLE word(head TEXT PRIMARY KEY, reading TEXT NOT NULL, meaning TEXT NOT NULL)")
                db.beginTransaction()
                try {
                    db.compileStatement("INSERT OR IGNORE INTO word VALUES(?,?,?)").use { stmt ->
                        BufferedInputStream(checkNotNull(context.contentResolver.openInputStream(uri))).use { input ->
                            input.mark(2)
                            val gzip = input.read() == 31 && input.read() == 139
                            input.reset()
                            val data = BufferedInputStream(if (gzip) GZIPInputStream(input) else input)
                            data.mark(4096)
                            val sample = ByteArray(4096)
                            val n = data.read(sample)
                            require(n > 0)
                            data.reset()
                            val charset = if (sample.decodeToString(0,n).substringBeforeLast('\n').contains('\uFFFD'))
                                charset("EUC-JP") else Charsets.UTF_8
                            InputStreamReader(data,charset).buffered().use { reader ->
                                var size = 0
                                val line = StringBuilder()
                                while (true) {
                                    val char = reader.read()
                                    require(++size < 96_000_000 && line.length <= 32768)
                                    if (char == 10 || char == -1) {
                                        currentCoroutineContext().ensureActive()
                                        for (word in dictionaryEntry(line.toString().trim().removePrefix("\uFEFF"))) {
                                            if (word.head.length > 96) continue
                                            stmt.bindString(1,word.head)
                                            stmt.bindString(2,word.reading.take(256))
                                            stmt.bindString(3,word.meaning.take(2048))
                                            if (stmt.executeInsert() != -1L) count++
                                            require(count <= 800000)
                                        }
                                        if (char == -1) break
                                        line.clear()
                                    } else line.append(char.toChar())
                                }
                            }
                        }
                    }
                    require(count > 0)
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
            check(temp.renameTo(output))
            count
        } finally { SQLiteDatabase.deleteDatabase(temp) }
    } }

    private fun SQLiteDatabase.match(text: String): StudyDefinition? {
        val terms = (minOf(text.length,14) downTo 1).map(text::take)
        if (terms.isEmpty()) return null
        return rawQuery("SELECT * FROM word WHERE head IN (" + terms.joinToString { "?" } +
            ") ORDER BY length(head) DESC LIMIT 1",terms.toTypedArray()).use {
            if (it.moveToFirst()) StudyDefinition(it.getString(0),it.getString(1),it.getString(2)) else null
        }
    }

    private suspend fun <T> read(context: Context, block: suspend (SQLiteDatabase?) -> T): T =
        withContext(Dispatchers.IO) { mutex.withLock {
            val target = file(context)
            if (!target.isFile) block(null)
            else SQLiteDatabase.openDatabase(target.path,null,SQLiteDatabase.OPEN_READONLY).use { block(it) }
        } }

    suspend fun lookup(context: Context, term: String) = read(context) { it?.match(term.trim()) }

    suspend fun readings(context: Context, lines: Map<Int,String>) = read(context) { db ->
        val roman = android.icu.text.Transliterator.getInstance("Katakana-Hiragana; Hiragana-Latin")
        lines.mapNotNull { (index,text) ->
            var rest = text
            val joined = StringBuilder()
            var found = true
            while (rest.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                val word = if (rest[0].isLetter()) db?.match(rest) else null
                if (word == null && rest[0].code in 0x3400..0x9fff) { found = false; break }
                joined.append(word?.reading ?: rest[0].toString())
                rest = rest.drop(word?.head?.length ?: 1)
            }
            if (!found || joined.isBlank() || !joined.toString().hasKana()) null
            else index to StudyReading(joined.toString(),roman.transliterate(joined.toString()))
        }.toMap()
    }
}
