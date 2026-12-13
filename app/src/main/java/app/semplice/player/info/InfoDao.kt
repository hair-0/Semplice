package app.semplice.player.info

import androidx.room.*
import app.semplice.player.library.Track
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

// Identity keys are namespaced. Unlinked groups keep their previous keys and ordering.
@Entity(tableName = "info_entities")
@Serializable internal data class InfoEntity(
    @PrimaryKey val uid: String, val kind: String, val display: String, val aliases: String,
)

@Entity(tableName = "info_links", primaryKeys = ["trackId", "kind"], indices = [Index("uid")])
@Serializable internal data class InfoLink(
    val trackId: String, val kind: String, val uid: String, val manual: Boolean,
    val excluded: String = "", val edition: String = "",
)

@Entity(tableName = "info_scans")
internal data class InfoScan(@PrimaryKey val trackId: String, val modified: Long, val bytes: Long)

@Entity(tableName = "info_cache")
internal data class InfoCache(@PrimaryKey val cacheKey: String, val savedAt: Long, val payload: String)

internal data class InfoAnchor(val uid: String?, val artist: String, val album: String, val albumKey: String, val edition: String?)

internal data class InfoMember(val trackId: String, val kind: String, val uid: String,
    val display: String, val aliases: String, val title: String, val artist: String, val album: String,
    val manual: Boolean, val excluded: String, val edition: String)

internal const val ARTIST = "ARTIST"
internal const val ALBUM = "ALBUM"

@Dao internal interface InfoDao {
    @Query("SELECT * FROM info_links WHERE trackId LIKE 'pending:%'") suspend fun unbound(): List<InfoLink>
    @Query("SELECT id, title, artist, album, durationMs FROM tracks WHERE id NOT LIKE 'plugin:%'") suspend fun signatures(): List<InfoSignature>
    @Query("DELETE FROM info_links WHERE NOT EXISTS(SELECT 1 FROM tracks WHERE id=trackId) AND trackId NOT LIKE 'pending:%'") suspend fun pruneLinks()
    @Query("DELETE FROM info_scans WHERE NOT EXISTS(SELECT 1 FROM tracks WHERE id=trackId)") suspend fun pruneScans()
    @Query("DELETE FROM info_entities WHERE uid NOT IN (SELECT uid FROM info_links)") suspend fun pruneNames()
    @Query("SELECT * FROM info_entities WHERE uid=:id") suspend fun entity(id: String): InfoEntity?
    @Query("SELECT * FROM info_links WHERE trackId=:track AND kind=:kind") suspend fun link(track: String, kind: String): InfoLink?
    @Query("SELECT * FROM info_links WHERE kind=:kind AND trackId IN (:ids)") suspend fun links(kind: String, ids: List<String>): List<InfoLink>
    @Query("SELECT * FROM info_links WHERE manual=1") suspend fun manual(): List<InfoLink>
    @Query("SELECT * FROM info_entities WHERE uid IN (SELECT uid FROM info_links WHERE manual=1)") suspend fun savedEntities(): List<InfoEntity>
    @Query("SELECT * FROM info_entities WHERE uid IN (SELECT uid FROM info_links)") fun entities(): Flow<List<InfoEntity>>
    @Query("SELECT DISTINCT uid FROM info_links WHERE excluded != ''") fun separated(): Flow<List<String>>
    @Query("""SELECT l.uid,t.artist,t.album,t.albumKey,l.edition FROM tracks t
        LEFT JOIN info_links l ON l.trackId=t.id AND l.kind=:kind WHERE t.id=:id""")
    fun anchor(id: String, kind: String): Flow<List<InfoAnchor>>
    @Query("""SELECT l.*, e.display, e.aliases, t.title, t.artist, t.album
        FROM info_links l JOIN tracks t ON t.id=l.trackId JOIN info_entities e ON l.uid=e.uid
        WHERE t.available=1 AND (:uid='' OR l.uid=:uid) ORDER BY e.display,t.titleSort""")
    fun members(uid: String): Flow<List<InfoMember>>
    @Query("""SELECT t.* FROM tracks t LEFT JOIN info_links l ON t.id=l.trackId AND l.kind=:kind
        WHERE t.available=1 AND COALESCE(l.uid, CASE :kind WHEN 'ARTIST' THEN t.artist ELSE t.albumKey END)=:key
        ORDER BY t.titleSort,t.id""")
    fun local(kind: String, key: String): Flow<List<Track>>
    @Query("""SELECT t.* FROM tracks t LEFT JOIN info_scans s ON t.id=s.trackId
        WHERE t.available=1 AND t.id NOT LIKE 'plugin:%' AND
        (s.trackId IS NULL OR s.modified!=t.dateModified OR s.bytes!=t.size) ORDER BY t.id LIMIT 64""")
    fun pending(): Flow<List<Track>>
    @Upsert suspend fun save(entity: InfoEntity)
    @Upsert suspend fun put(links: List<InfoLink>)
    @Upsert suspend fun indexed(scans: List<InfoScan>)
    @Query("DELETE FROM info_links WHERE trackId IN (:ids) AND kind=:kind") suspend fun remove(kind: String, ids: List<String>)
    @Query("DELETE FROM info_links WHERE manual=1") suspend fun resetManual()
    @Query("DELETE FROM info_scans") suspend fun invalidate()
    @Query("DELETE FROM info_cache") suspend fun clearCache()
    @Query("DELETE FROM info_cache WHERE cacheKey NOT IN (SELECT cacheKey FROM info_cache ORDER BY savedAt DESC LIMIT 240)") suspend fun trim()
    @Query("SELECT * FROM info_cache WHERE cacheKey=:key") suspend fun cached(key: String): InfoCache?
    @Upsert suspend fun cache(value: InfoCache)
}
