package app.semplice.player.library

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tracks",
    indices = [Index("volume"), Index("albumKey"), Index("artist"), Index("folderKey"), Index("available", "title"),
        Index("available", "titleSort", "id"), Index("available", "artistSort", "titleSort", "id"),
        Index(value = ["available", "dateAdded", "titleSort", "id"],
            orders = [Index.Order.ASC, Index.Order.DESC, Index.Order.ASC, Index.Order.ASC])],
)
data class Track(
    @PrimaryKey val id: String,
    val uri: String,
    val documentUri: String? = null,
    val volume: String? = null,
    val ownedByApp: Boolean = false,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val albumKey: String = "",
    val folderKey: String = "",
    val folder: String = "",
    val durationMs: Long = 0,
    val dateAdded: Long = 0,
    val dateModified: Long = 0,
    val size: Long = 0,
    val available: Boolean = true,
    @ColumnInfo(defaultValue = "''") val searchKey: String = searchFields(title, artist, album),
    @ColumnInfo(defaultValue = "''") val titleSort: String = alphabetSortKey(title),
    @ColumnInfo(defaultValue = "''") val artistSort: String = alphabetSortKey(artist),
)

@Entity(tableName = "metadata_overrides")
@kotlinx.serialization.Serializable
data class MetadataOverride(
    @PrimaryKey val trackId: String,
    val title: String?,
    val artist: String?,
    val album: String?,
    val originalTitle: String,
    val originalArtist: String,
    val originalAlbum: String,
    val fileBacked: Boolean,
)

@kotlinx.serialization.Serializable
data class TrackTags(val title: String, val artist: String, val album: String) {
    internal fun normalized() = TrackTags(title.trim().take(250), artist.trim().take(250), album.trim().take(250))
}

/** Index rebuilding may update these three derived keys while a confirmation dialog is open. */
internal fun Track.sameContentAs(other: Track?): Boolean = other != null && (this == other ||
    copy(searchKey = other.searchKey, titleSort = other.titleSort, artistSort = other.artistSort) == other)

internal fun Track.tags() = TrackTags(title, artist, album)

internal fun MetadataOverride.originalTags() = TrackTags(originalTitle, originalArtist, originalAlbum)

internal fun Track.withTags(tags: TrackTags) = copy(
    title = tags.title, artist = tags.artist, album = tags.album,
    albumKey = albumKey(tags.album, tags.artist), searchKey = searchFields(tags.title, tags.artist, tags.album),
    titleSort = alphabetSortKey(tags.title), artistSort = alphabetSortKey(tags.artist),
)

@Entity(tableName = "music_folders")
data class MusicFolder(@PrimaryKey val uri: String, val name: String, val lastScan: Long = 0, val hasAccess: Boolean = true)

@Entity(
    tableName = "folder_audio", primaryKeys = ["folderUri", "documentKey"],
    foreignKeys = [ForeignKey(entity = MusicFolder::class, parentColumns = ["uri"],
        childColumns = ["folderUri"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("trackId"), Index("documentKey")],
)
data class FolderAudio(val folderUri: String, val documentKey: String, val documentUri: String, val trackId: String,
    @ColumnInfo(defaultValue = "''") val ancestorIds: String = "")

@Entity(tableName = "favorites")
data class Favorite(@PrimaryKey val trackId: String)

@Entity(tableName = "playlists")
data class Playlist(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Entity(
    tableName = "starred_playlists",
    foreignKeys = [ForeignKey(entity = Playlist::class, parentColumns = ["id"],
        childColumns = ["playlistId"], onDelete = ForeignKey.CASCADE)],
)
data class StarredPlaylist(@PrimaryKey val playlistId: Long)

@Entity(
    tableName = "playlist_entries",
    primaryKeys = ["playlistId", "trackId"],
    foreignKeys = [
        ForeignKey(
            entity = Playlist::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("playlistId", "position")],
)
data class PlaylistEntry(val playlistId: Long, val trackId: String, val position: Int)

data class LibraryGroup(val id: String, val name: String, val count: Int, val sampleTrackId: String)
data class AlarmPlaylist(val id: Long, val name: String, val count: Int)
data class PlaylistSummary(val id: Long, val name: String, val count: Int, val starred: Boolean, val coverTrackId: String?)

enum class TrackOrder { TITLE, ARTIST, RECENT, CUSTOM }
enum class LibraryCategory { ALBUMS, ARTISTS, FOLDERS, FAVORITES, PLAYLISTS, DOWNLOADS }
enum class TrackFilter { ALL, ALBUM, ARTIST, FOLDER, FAVORITES, PLAYLIST }

data class TrackSelection(
    val filter: TrackFilter = TrackFilter.ALL,
    val key: String = "",
    val query: String = "",
    val order: TrackOrder = if (filter == TrackFilter.PLAYLIST) TrackOrder.CUSTOM else TrackOrder.TITLE,
    val titleLanguages: List<String> = emptyList(),
    val mainLanguages: List<String> = emptyList(),
    val subLanguages: List<String> = emptyList(),
) {
    /** Paging, queue building and locating a song must all use identical ordering. */
    internal val indexed get() = filter == TrackFilter.ALL && query.isEmpty() && !byLanguage && order != TrackOrder.CUSTOM
    internal val byLanguage get() = titleLanguages.isNotEmpty() || mainLanguages.isNotEmpty() || subLanguages.isNotEmpty()
    // Repeating three large IN lists for the four columns can exceed Android SQLite's
    // binding limit. Each set uses one delimited string so e.g. "zh" never matches "zh-Hant".
    private fun List<String>.filterCodes() = if (isEmpty()) "" else joinToString("|", prefix = "|", postfix = "|")
    internal val titles get() = titleLanguages.filterCodes()
    internal val mains get() = mainLanguages.filterCodes()
    internal val subs get() = subLanguages.filterCodes()
    internal val scope get() = if (filter == TrackFilter.ALL) "" else "track:${filter.name}:$key"
}

internal fun searchPattern(query: String): String {
    val input = searchScript(query.trim())
    if (input.isEmpty()) return ""
    return "%" + input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
}

data class AdmittedDocument(val id: String, val documentUri: String?)
@Entity(tableName = "hidden_songs")
data class HiddenSong(@PrimaryKey val id: String, val documentKey: String, val title: String)
