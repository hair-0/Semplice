package app.semplice.player.library

import androidx.room.*
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.playback.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate

@Entity(tableName = "track_languages", foreignKeys = [
    ForeignKey(entity = Track::class, parentColumns = ["id"], childColumns = ["trackId"], onDelete = ForeignKey.CASCADE)
])
internal data class TrackLanguages(@PrimaryKey val trackId: String, val stamp: String,
    val titleTag: String, val extraTag: String, val lyricTag: String, val subTag: String)

@Dao
internal interface LanguageDao {
    @Query("SELECT * FROM track_languages WHERE trackId IN (:keys)")
    suspend fun known(keys: List<String>): List<TrackLanguages>
    @Upsert suspend fun update(rows: List<TrackLanguages>)
}

/** Only metadata changes, explicit language edits and lyric writes feed this index. Querying
 * a filter never touches a content provider or runs language detection on the UI thread. */
internal class LanguageIndex(
    private val db: SempliceDatabase,
    private val library: LibraryRepository,
    private val languages: SongLanguages,
    private val lyrics: LyricsStore,
) {
    private val pending = Channel<Unit>(Channel.CONFLATED)
    private val changed = mutableSetOf<String>()
    private var full = false
    val updating = MutableStateFlow(false)

    private fun invalidate(id: String?) {
        synchronized(changed) {
            if (id == null) full = true else changed += id
        }
        pending.trySend(Unit)
    }

    fun start(scope: CoroutineScope) {
        languages.invalidate = ::invalidate
        lyrics.onLanguageChanged = ::invalidate
        scope.launch { db.invalidationTracker.createFlow("tracks").conflate().collect { invalidate(null) } }
        scope.launch {
            for (signal in pending) {
                val (all, ids) = synchronized(changed) {
                    (full to changed.toSet()).also { changed.clear(); full = false }
                }
                updating.value = true
                try {
                    if (all) {
                        var last = ""
                        while (isActive) {
                            val batch = db.library().indexPage(last)
                            if (batch.isEmpty()) break
                            val known = db.languages().known(batch.map { it.id }).associateBy { it.trackId }
                            update(batch.filter { it.id in ids || known[it.id]?.stamp != stamp(it) })
                            last = batch.last().id
                        }
                    } else update(library.availableByIds(ids.toList()).values.toList())
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: android.database.sqlite.SQLiteException) { /* Rebuild on the next invalidation. */ }
                finally { updating.value = false }
            }
        }
    }

    private fun stamp(track: Track) = listOf(track.title, track.dateModified, track.size, track.uri,
        languages.mode(track.id).options, languages.version(track.id)).joinToString("|").hashCode().toString()

    private suspend fun update(tracks: List<Track>) {
        for (page in tracks.filter { it.available && !it.id.startsWith("plugin:") }.chunked(16)) {
            val rows = page.mapNotNull { track ->
                try { describe(track) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { null }
            }
            if (rows.isEmpty()) continue
            db.withTransaction {
                val live = db.library().availableTracks(rows.map { it.trackId }).associateBy { it.id }
                val current = rows.filter { row -> live[row.trackId]?.let { stamp(it) == row.stamp } == true }
                if (current.isNotEmpty()) db.languages().update(current)
            }
            yield()
        }
    }

    internal suspend fun describe(track: Track): TrackLanguages {
        val id = track.id
        val before = stamp(track)
        languages.migrateLegacy(id, track.title)
        val mode = languages.mode(id)
        val pair = mode.options
        val original = lyrics.load(id, library.grantedTreeDocument(id))
        val raw = sourceLyricsTag(original.lines)
        val visible = languages.sheet(id, track.title, original, mode, rememberSource = false)
        val (first, extra) = languages.titleTags(id, track.title, pair)
        val translated = visible.lines.indices.any { visible.lines[it].text != original.lines[it].text }
        val mainCode = if (translated) TextLanguage.from(pair.main).code else raw
        // A short first line often consists entirely of shared Simplified/Traditional glyphs.
        // Inspect a bounded sample of the rendered rows, including secondary lines.
        fun tag(code: String, selection: String, text: (LyricLine) -> String?): String {
            if (code != "zh" || selection.chineseForm != ChineseForm.ORIGINAL)
                return languages.displayTag("", code, selection)
            val sample = visible.lines.asSequence().mapNotNull(text).take(32).joinToString("") { it.take(64) }
            return languages.displayTag(sample, code, selection)
        }
        val primary = tag(mainCode, pair.main) { it.text }
        val sub = if (pair.sub == null || visible.lines.none { it.translation != null }) "off"
            else tag(TextLanguage.from(pair.sub).code.takeUnless { it == "original" } ?: raw, pair.sub) { it.translation }
        return TrackLanguages(id, before, first, extra, primary, sub)
    }
}
