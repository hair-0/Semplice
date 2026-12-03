package app.semplice.player.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.semplice.player.downloads.DownloadDao
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.library.Favorite
import app.semplice.player.library.LibraryDao
import app.semplice.player.library.FolderAudio
import app.semplice.player.library.MetadataOverride
import app.semplice.player.library.MusicFolder
import app.semplice.player.library.Playlist
import app.semplice.player.library.PlaylistEntry
import app.semplice.player.library.StarredPlaylist
import app.semplice.player.library.Track
import app.semplice.player.library.alphabetSortKey
import app.semplice.player.playback.ResumeDao
import app.semplice.player.playback.ResumeRow
import app.semplice.player.playback.HistoryDao
import app.semplice.player.playback.HistoryEntry
import app.semplice.player.sources.CatalogDao
import app.semplice.player.sources.CatalogTrack
import app.semplice.player.sources.MusicSource

@Database(
    entities = [
        Track::class, Favorite::class, Playlist::class, PlaylistEntry::class, ResumeRow::class,
        MusicSource::class, CatalogTrack::class, DownloadTask::class, MusicFolder::class, FolderAudio::class,
        MetadataOverride::class, StarredPlaylist::class, HistoryEntry::class,
    ],
    version = 3,
)
abstract class SempliceDatabase : RoomDatabase() {
    abstract fun library(): LibraryDao
    abstract fun resume(): ResumeDao
    abstract fun catalog(): CatalogDao
    abstract fun downloads(): DownloadDao
    abstract fun history(): HistoryDao
}

internal val HistoryAndFavoritesMigration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS playback_history (
            mediaId TEXT NOT NULL PRIMARY KEY, playedAt INTEGER NOT NULL, title TEXT NOT NULL,
            artist TEXT NOT NULL, videoId TEXT, cid TEXT)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS starred_playlists (
            playlistId INTEGER NOT NULL PRIMARY KEY,
            FOREIGN KEY(playlistId) REFERENCES playlists(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
    }
}

internal val LibraryMigration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE tracks ADD COLUMN titleSort TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE tracks ADD COLUMN artistSort TEXT NOT NULL DEFAULT ''")
        db.execSQL("""CREATE TABLE IF NOT EXISTS metadata_overrides (
            trackId TEXT NOT NULL PRIMARY KEY, title TEXT, artist TEXT, album TEXT,
            originalTitle TEXT NOT NULL, originalArtist TEXT NOT NULL, originalAlbum TEXT NOT NULL,
            fileBacked INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS music_folders (
            uri TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, lastScan INTEGER NOT NULL, hasAccess INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS folder_audio (
            folderUri TEXT NOT NULL, documentKey TEXT NOT NULL, documentUri TEXT NOT NULL, trackId TEXT NOT NULL,
            PRIMARY KEY(folderUri, documentKey),
            FOREIGN KEY(folderUri) REFERENCES music_folders(uri) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_folder_audio_trackId ON folder_audio (trackId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_folder_audio_documentKey ON folder_audio (documentKey)")
        db.query("SELECT id, title, artist FROM tracks").use { tracks ->
            val update = db.compileStatement("UPDATE tracks SET titleSort=?, artistSort=? WHERE id=?")
            update.use {
                while (tracks.moveToNext()) {
                    update.bindString(1, alphabetSortKey(tracks.getString(1)))
                    update.bindString(2, alphabetSortKey(tracks.getString(2)))
                    update.bindString(3, tracks.getString(0))
                    update.executeUpdateDelete()
                }
            }
        }
        db.execSQL("CREATE INDEX IF NOT EXISTS index_tracks_available_titleSort_id ON tracks (available, titleSort, id)")
        db.execSQL("""CREATE INDEX IF NOT EXISTS index_tracks_available_artistSort_titleSort_id
            ON tracks (available, artistSort, titleSort, id)""")
    }
}
