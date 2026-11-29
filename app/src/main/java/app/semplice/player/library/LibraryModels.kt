package app.semplice.player.library

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tracks",
    indices = [Index("volume"), Index("albumKey"), Index("artist"), Index("folderKey"), Index("available", "title")],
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
)

@Entity(tableName = "favorites")
data class Favorite(@PrimaryKey val trackId: String)

@Entity(tableName = "playlists")
data class Playlist(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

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

data class LibraryGroup(val id: String, val name: String, val count: Int)
data class PlaylistSummary(val id: Long, val name: String, val count: Int)

enum class TrackOrder { TITLE, ARTIST, RECENT }
enum class LibraryCategory { SONGS, ALBUMS, ARTISTS, FOLDERS, FAVORITES, PLAYLISTS }
enum class TrackFilter { ALL, ALBUM, ARTIST, FOLDER, FAVORITES, PLAYLIST }

data class TrackSelection(
    val filter: TrackFilter = TrackFilter.ALL,
    val key: String = "",
    val query: String = "",
    val order: TrackOrder = TrackOrder.TITLE,
)

internal fun searchPattern(query: String): String {
    val input = query.trim()
    if (input.isEmpty()) return ""
    return "%" + input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
}
