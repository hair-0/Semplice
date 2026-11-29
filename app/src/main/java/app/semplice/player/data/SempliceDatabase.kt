package app.semplice.player.data

import androidx.room.Database
import androidx.room.RoomDatabase
import app.semplice.player.downloads.DownloadDao
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.library.Favorite
import app.semplice.player.library.LibraryDao
import app.semplice.player.library.Playlist
import app.semplice.player.library.PlaylistEntry
import app.semplice.player.library.Track
import app.semplice.player.playback.ResumeDao
import app.semplice.player.playback.ResumeRow
import app.semplice.player.sources.CatalogDao
import app.semplice.player.sources.CatalogTrack
import app.semplice.player.sources.MusicSource

@Database(
    entities = [
        Track::class, Favorite::class, Playlist::class, PlaylistEntry::class, ResumeRow::class,
        MusicSource::class, CatalogTrack::class, DownloadTask::class,
    ],
    version = 1,
)
abstract class SempliceDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
    abstract fun resume(): ResumeDao
    abstract fun catalog(): CatalogDao
    abstract fun downloads(): DownloadDao
}
