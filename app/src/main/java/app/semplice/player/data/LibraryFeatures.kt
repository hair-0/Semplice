package app.semplice.player.data

import androidx.room.*
import app.semplice.player.library.Track
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Entity(tableName = "health_cache", primaryKeys = ["trackId"],
    indices = [Index("digest"), Index("matchKey", "duration")])
internal data class HealthRow(
    val trackId: String, val stamp: String, val flags: String,
    val digest: String, val matchKey: String, val duration: Long,
    val quality: String, val scan: Long,
)

@Entity(tableName = "scan_state", primaryKeys = ["slot"])
internal data class ScanState(
    val slot: Int = 1, val token: Long, val afterId: String = "",
    val done: Int = 0, val total: Int, val status: String,
    val force: Boolean = false,
)

@Entity(tableName = "library_tasks", primaryKeys = ["id"])
internal data class LibraryTaskRecord(
    val id: String, val title: String, val state: String,
    val updated: Long, val data: String,
)

@Entity(tableName = "task_steps", primaryKeys = ["task", "step"])
internal data class TaskStep(
    val task: String, val step: Int, val track: String,
    val action: String, val state: String, val problem: String = "",
)

@Serializable
@Entity(tableName = "smart_rules", primaryKeys = ["id"])
internal data class SmartRule(
    val id: String, val name: String, val query: String = "",
    val artist: String = "", val language: String = "", val minYear: Int = 0,
    val maxYear: Int = 0, val minPlays: Int = 0, val recentDays: Int = 0,
    val favorites: Boolean = false,
)

@Serializable
@Entity(tableName = "queue_sets", primaryKeys = ["id"])
internal data class QueueSet(
    val id: String, val title: String, val current: Int,
    val atMs: Long, val shuffle: Boolean, val repeatMode: Int,
    val created: Long,
)

@Serializable
@Entity(tableName = "queue_members", primaryKeys = ["owner", "position"],
    foreignKeys = [ForeignKey(entity = QueueSet::class, parentColumns = ["id"], childColumns = ["owner"], onDelete = ForeignKey.CASCADE)])
internal data class QueueMember(
    val owner: String, val position: Int, val mediaId: String,
    val playOrder: Int,
    val title: String = "", val artist: String = "", val album: String = "",
)

@Serializable
@Entity(tableName = "listening_hours", primaryKeys = ["day", "hour"])
internal data class ListeningHour(
    val day: Long, val hour: Int, val elapsed: Long,
)

internal val LibraryFeaturesMigration = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE INDEX index_listening_days_mediaId_day ON listening_days(mediaId, day)")
        db.execSQL("""CREATE INDEX index_tracks_available_dateAdded_titleSort_id
            ON tracks(available ASC, dateAdded DESC, titleSort ASC, id ASC)""")
        db.execSQL("""CREATE TABLE health_cache (trackId TEXT NOT NULL, stamp TEXT NOT NULL, flags TEXT NOT NULL,
            digest TEXT NOT NULL, matchKey TEXT NOT NULL, duration INTEGER NOT NULL,
            quality TEXT NOT NULL, scan INTEGER NOT NULL, PRIMARY KEY(trackId))""")
        db.execSQL("""CREATE TABLE scan_state (slot INTEGER NOT NULL, token INTEGER NOT NULL, afterId TEXT NOT NULL,
            done INTEGER NOT NULL, total INTEGER NOT NULL, status TEXT NOT NULL,
            force INTEGER NOT NULL, PRIMARY KEY(slot))""")
        db.execSQL("""CREATE TABLE library_tasks (id TEXT NOT NULL, title TEXT NOT NULL, state TEXT NOT NULL,
            updated INTEGER NOT NULL, data TEXT NOT NULL, PRIMARY KEY(id))""")
        db.execSQL("""CREATE TABLE task_steps (task TEXT NOT NULL, step INTEGER NOT NULL, track TEXT NOT NULL,
            action TEXT NOT NULL, state TEXT NOT NULL, problem TEXT NOT NULL,
            PRIMARY KEY(task,step))""")
        db.execSQL("""CREATE TABLE smart_rules (id TEXT NOT NULL, name TEXT NOT NULL, query TEXT NOT NULL,
            artist TEXT NOT NULL, language TEXT NOT NULL, minYear INTEGER NOT NULL,
            maxYear INTEGER NOT NULL, minPlays INTEGER NOT NULL, recentDays INTEGER NOT NULL,
            favorites INTEGER NOT NULL, PRIMARY KEY(id))""")
        db.execSQL("""CREATE TABLE queue_sets (id TEXT NOT NULL, title TEXT NOT NULL, current INTEGER NOT NULL,
            atMs INTEGER NOT NULL, shuffle INTEGER NOT NULL, repeatMode INTEGER NOT NULL,
            created INTEGER NOT NULL, PRIMARY KEY(id))""")
        db.execSQL("""CREATE TABLE queue_members (owner TEXT NOT NULL, position INTEGER NOT NULL, mediaId TEXT NOT NULL,
            playOrder INTEGER NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL,
            PRIMARY KEY(owner,position), FOREIGN KEY(owner) REFERENCES queue_sets(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("""CREATE TABLE listening_hours (day INTEGER NOT NULL, hour INTEGER NOT NULL, elapsed INTEGER NOT NULL,
            PRIMARY KEY(day,hour))""")
        db.execSQL("""CREATE INDEX index_health_cache_digest ON health_cache(digest)""")
        db.execSQL("""CREATE INDEX index_health_cache_matchKey_duration ON health_cache(matchKey,duration)""")
    }
}
internal data class HealthItem(val id: String, val title: String, val artist: String, val album: String,
    val durationMs: Long, val available: Boolean, val flags: String, val quality: String, val size: Long)
internal data class FlagCount(val flags: String, val count: Int)

private const val SMART_HISTORY = """WITH history AS (
        SELECT mediaId, SUM(plays) AS plays, MAX(day) AS latest FROM listening_days
        WHERE (:minPlays>0 OR :since>0) AND day <= :today AND elapsed>0 GROUP BY mediaId
    )
"""
private const val SMART_FILTER = """
    FROM tracks t
    LEFT JOIN recording_details d ON t.id=d.trackId
    LEFT JOIN track_languages l ON t.id=l.trackId
    LEFT JOIN history h ON t.id=h.mediaId
    WHERE t.available=1 AND t.id NOT LIKE 'plugin:%'
        AND (:query='' OR t.searchKey LIKE :query ESCAPE '\' OR t.title LIKE :query ESCAPE '\'
            OR t.album LIKE :query ESCAPE '\' OR t.artist LIKE :query ESCAPE '\')
        AND (:artist='' OR t.artist LIKE :artist ESCAPE '\'
            OR EXISTS (SELECT 1 FROM info_links il JOIN info_entities i ON i.uid=il.uid
                WHERE il.kind='ARTIST' AND il.trackId=t.id AND i.aliases LIKE :artist ESCAPE '\'))
        AND (:language='' OR :language IN (l.titleTag,l.extraTag,l.lyricTag,l.subTag)
            OR (:language='zh' AND ('zh-Hans' IN (l.titleTag,l.extraTag,l.lyricTag,l.subTag)
                OR 'zh-Hant' IN (l.titleTag,l.extraTag,l.lyricTag,l.subTag))))
        AND (:lo=0 OR d.releaseYear>=:lo) AND (:hi=0 OR d.releaseYear<=:hi)
        AND (:favorite=0 OR t.id IN (SELECT trackId FROM favorites))
        AND (:minPlays=0 OR h.plays>=:minPlays)
        AND (:since=0 OR h.latest>=:since)
"""

@Dao
internal abstract class FeatureDao {
    @Query("SELECT count(*) FROM tracks WHERE id NOT LIKE 'plugin:%'") abstract suspend fun localCount(): Int
    @Query("SELECT size FROM tracks WHERE available=1 AND size>0 AND id NOT LIKE 'plugin:%' GROUP BY size HAVING COUNT(*)>1")
    abstract suspend fun repeatedSizes(): List<Long>
    @Query("SELECT * FROM tracks WHERE id NOT LIKE 'plugin:%' AND id > :after ORDER BY id LIMIT 40")
    abstract suspend fun healthPage(after: String): List<Track>
    @Query("""SELECT h.flags, count(*) AS count FROM health_cache h
        JOIN tracks t ON t.id=h.trackId WHERE h.scan=:token GROUP BY h.flags""")
    abstract suspend fun flagCounts(token: Long): List<FlagCount>
    @Query("""SELECT t.id,t.title,t.artist,t.album,t.durationMs,t.available,h.flags,h.quality,t.size
        FROM health_cache h JOIN tracks t ON h.trackId=t.id WHERE h.scan=:token
        AND (:category='' OR instr(h.flags, '|' || :category || '|')>0)
        ORDER BY CASE WHEN :category='same' THEN digest ELSE matchKey END, duration, t.title, t.id LIMIT 51 OFFSET :offset""")
    abstract suspend fun healthItems(token: Long, category: String, offset: Int): List<HealthItem>
    @Query("""UPDATE health_cache SET flags=flags || 'same|' WHERE scan=:token AND digest!=''
        AND digest IN (SELECT digest FROM health_cache WHERE scan=:token AND digest!='' GROUP BY digest HAVING count(*)>1)""")
    abstract suspend fun flagIdentical(token: Long)
    @Query("""UPDATE health_cache SET flags=flags || 'similar|' WHERE scan=:token AND matchKey!='' AND duration>0
        AND EXISTS (SELECT 1 FROM health_cache other WHERE other.matchKey=health_cache.matchKey
            AND other.scan=:token AND other.duration>0 AND other.duration BETWEEN health_cache.duration-2500 AND health_cache.duration+2500
            AND other.trackId!=health_cache.trackId AND (other.digest='' OR other.digest!=health_cache.digest))""")
    abstract suspend fun flagSimilar(token: Long)
    @Query("""SELECT t.* FROM health_cache h JOIN tracks t ON t.id=h.trackId
        WHERE h.scan=:token AND h.digest=:digest AND h.digest!='' AND h.trackId!=:id
        ORDER BY h.trackId LIMIT :limit OFFSET :offset""")
    abstract suspend fun exactCopies(token: Long, id: String, digest: String, limit: Int, offset: Int): List<Track>

    @Query("""SELECT t.* FROM health_cache h JOIN tracks t ON t.id=h.trackId
        WHERE h.scan=:token AND h.matchKey=:key AND h.matchKey!='' AND h.trackId!=:id AND h.duration>0
        AND h.duration BETWEEN :duration-2500 AND :duration+2500 AND (h.digest='' OR h.digest!=:digest)
        ORDER BY h.duration, h.trackId LIMIT :limit OFFSET :offset""")
    abstract suspend fun alternateEditions(token: Long, id: String, key: String, duration: Long, digest: String,
        limit: Int, offset: Int): List<Track>

    @Query("SELECT * FROM scan_state WHERE slot=1") abstract suspend fun scan(): ScanState?
    @Query("SELECT * FROM scan_state WHERE slot=1") abstract fun observeScan(): Flow<ScanState?>
    @Upsert abstract suspend fun saveScan(row: ScanState)
    @Upsert abstract suspend fun saveHealth(rows: List<HealthRow>)
    @Query("SELECT * FROM health_cache WHERE trackId IN (:ids)") abstract suspend fun cached(ids: List<String>): List<HealthRow>
    @Query("""DELETE FROM health_cache WHERE scan!=:token OR
        NOT EXISTS(SELECT 1 FROM tracks t WHERE t.id=health_cache.trackId)""")
    abstract suspend fun trimScan(token: Long)
    @Query("""SELECT COUNT(*) FROM health_cache h JOIN tracks t ON t.id=h.trackId WHERE h.scan=:token""")
    abstract suspend fun liveScanned(token: Long): Int
    @Query("""UPDATE health_cache SET flags=replace(replace(flags,'|same|','|'),'|similar|','|')
        WHERE scan=:token AND (instr(flags,'|same|')>0 OR instr(flags,'|similar|')>0)""")
    abstract suspend fun resetDuplicates(token: Long)

    /** A removed file must not leave its only remaining counterpart flagged as a duplicate. */
    @Transaction
    open suspend fun finishScan(result: ScanState): ScanState {
        trimScan(result.token)
        resetDuplicates(result.token)
        flagIdentical(result.token)
        flagSimilar(result.token)
        val updated = result.copy(status = "done", done = liveScanned(result.token), total = localCount())
        saveScan(updated)
        return updated
    }
    @Query("DELETE FROM health_cache") abstract suspend fun clearHealth()
    @Query("DELETE FROM scan_state") abstract suspend fun clearScan()

    @Upsert abstract suspend fun saveTask(value: LibraryTaskRecord)
    @Upsert abstract suspend fun saveStep(value: TaskStep)
    @Query("SELECT * FROM library_tasks ORDER BY updated DESC, id LIMIT 31 OFFSET :offset") abstract suspend fun tasks(offset: Int = 0): List<LibraryTaskRecord>
    @Query("SELECT * FROM library_tasks WHERE id=:id") abstract suspend fun task(id: String): LibraryTaskRecord?
    @Query("SELECT * FROM task_steps WHERE task=:id ORDER BY step") abstract suspend fun steps(id: String): List<TaskStep>
    @Query("SELECT * FROM task_steps WHERE task=:id AND step=:step") abstract suspend fun step(id: String, step: Int): TaskStep?
    @Query("DELETE FROM library_tasks WHERE id=:id") abstract suspend fun deleteTask(id: String)
    @Query("DELETE FROM task_steps WHERE task=:id") abstract suspend fun deleteSteps(id: String)
    @Query("DELETE FROM library_tasks") abstract suspend fun clearTasks()
    @Query("DELETE FROM task_steps") abstract suspend fun clearSteps()

    @Query(SMART_HISTORY + "SELECT t.id " + SMART_FILTER + "ORDER BY t.titleSort,t.id")
    abstract suspend fun matches(query: String, artist: String, language: String, lo: Int, hi: Int,
        favorite: Boolean, minPlays: Int, since: Long, today: Long): List<String>
    @Query(SMART_HISTORY + "SELECT count(*) " + SMART_FILTER)
    abstract suspend fun matchCount(query: String, artist: String, language: String, lo: Int, hi: Int,
        favorite: Boolean, minPlays: Int, since: Long, today: Long): Int

    @Query("""WITH history AS (
        SELECT mediaId, SUM(plays) AS plays, MAX(day) AS latest FROM listening_days
        WHERE :personalized AND day BETWEEN :today-89 AND :today AND elapsed>0 GROUP BY mediaId
    )
    SELECT t.id, COALESCE(l.uid,t.artist) AS artist, (f.trackId IS NOT NULL) AS favorite,
        COALESCE(h.plays,0) AS plays, COALESCE(h.latest,0) AS lastDay
    FROM tracks t
    LEFT JOIN favorites f ON f.trackId=t.id
    LEFT JOIN info_links l ON l.trackId=t.id AND l.kind='ARTIST'
    LEFT JOIN history h ON t.id=h.mediaId
    WHERE t.available=1 AND t.id NOT LIKE 'plugin:%' ORDER BY t.id""")
    abstract suspend fun mixPool(today: Long, personalized: Boolean): List<MixCandidate>

    @Query("""SELECT * FROM tracks WHERE available=1 AND id NOT LIKE 'plugin:%'
        AND (:pattern = '' OR title LIKE :pattern ESCAPE '\' OR artist LIKE :pattern ESCAPE '\'
        OR searchKey LIKE :pattern ESCAPE '\' OR album LIKE :pattern ESCAPE '\')
        ORDER BY titleSort,id LIMIT 100""")
    abstract suspend fun findLocal(pattern: String): List<Track>

    @Query("SELECT * FROM smart_rules ORDER BY name,id") abstract fun smartRules(): Flow<List<SmartRule>>
    @Upsert abstract suspend fun saveRule(value: SmartRule)
    @Query("DELETE FROM smart_rules WHERE id=:id") abstract suspend fun deleteRule(id: String)
    @Query("SELECT * FROM smart_rules WHERE id=:id") abstract suspend fun rule(id: String): SmartRule?
    @Query("SELECT * FROM queue_sets WHERE id=:id") abstract suspend fun queue(id: String): QueueSet?
    @Query("SELECT * FROM queue_sets ORDER BY created DESC") abstract fun queues(): Flow<List<QueueSet>>
    @Upsert abstract suspend fun saveQueue(value: QueueSet)
    @Insert abstract suspend fun addMembers(values: List<QueueMember>)
    @Query("DELETE FROM queue_sets WHERE id=:id") abstract suspend fun deleteQueue(id: String)
    @Query("SELECT * FROM queue_members WHERE owner=:id ORDER BY position") abstract suspend fun members(id: String): List<QueueMember>

    @Query("SELECT * FROM listening_hours WHERE day BETWEEN :first AND :last ORDER BY day,hour")
    abstract suspend fun hours(first: Long, last: Long): List<ListeningHour>
    @Query("SELECT EXISTS(SELECT 1 FROM listening_hours)") abstract fun hasHours(): Flow<Boolean>
    @Query("DELETE FROM listening_hours") abstract suspend fun clearHours()
    @Upsert abstract suspend fun setHour(hour: ListeningHour)
    @Query("SELECT elapsed FROM listening_hours WHERE day=:day AND hour=:hour")
    abstract suspend fun elapsed(day: Long, hour: Int): Long?
    @Transaction
    open suspend fun addHour(value: ListeningHour) {
        setHour(value.copy(elapsed = (elapsed(value.day, value.hour) ?: 0) + value.elapsed))
    }
}
