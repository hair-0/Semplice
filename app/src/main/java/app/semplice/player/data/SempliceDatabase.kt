package app.semplice.player.data

import androidx.room.Database
import app.semplice.player.info.*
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
        AiUsage::class, AiHistory::class, ChangePart::class, RestoreMarker::class,
        app.semplice.player.library.TrackLanguages::class,
        InfoEntity::class, InfoLink::class, InfoScan::class, InfoCache::class,
        HealthRow::class, ScanState::class, LibraryTaskRecord::class, TaskStep::class, SmartRule::class,
        QueueSet::class, QueueMember::class, ListeningHour::class,
        Track::class, Favorite::class, Playlist::class, PlaylistEntry::class, ResumeRow::class,
        MusicSource::class, CatalogTrack::class, DownloadTask::class, MusicFolder::class, FolderAudio::class,
        MetadataOverride::class, StarredPlaylist::class, HistoryEntry::class,
        ScanExclusion::class, ListRank::class, ListMode::class, OnlineFavorite::class, SearchRecord::class,
        PublishedDownload::class, RecordingDetails::class, WorkflowBatch::class, WorkflowItem::class, WorkflowPart::class, app.semplice.player.library.HiddenSong::class, ListeningDay::class,
    ],
    version = 11,
)
abstract class SempliceDatabase : RoomDatabase() {
    internal abstract fun features(): FeatureDao
    internal abstract fun aiRecords(): AiRecords
    internal abstract fun info(): InfoDao
    internal abstract fun listening(): ListeningDao
    abstract fun library(): LibraryDao
    internal abstract fun languages(): app.semplice.player.library.LanguageDao
    abstract fun resume(): ResumeDao
    abstract fun catalog(): CatalogDao
    abstract fun downloads(): DownloadDao
    abstract fun history(): HistoryDao
    internal abstract fun workflows(): WorkflowDao
    abstract fun organizing(): OrganizingDao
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

internal val ManualLibraryMigration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE folder_audio ADD COLUMN ancestorIds TEXT NOT NULL DEFAULT ''")
        db.execSQL("""CREATE TABLE scan_exclusions (`key` TEXT NOT NULL PRIMARY KEY,
            label TEXT NOT NULL, enabled INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE list_ranks (scope TEXT NOT NULL, itemId TEXT NOT NULL,
            pinned INTEGER NOT NULL, position INTEGER, PRIMARY KEY(scope, itemId))""")
        db.execSQL("CREATE TABLE list_modes (scope TEXT NOT NULL PRIMARY KEY, `order` TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE online_favorites (provider TEXT NOT NULL, video TEXT NOT NULL,
            part TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, artwork TEXT,
            PRIMARY KEY(provider, video, part))""")
        db.execSQL("""CREATE TABLE search_history (provider TEXT NOT NULL, `key` TEXT NOT NULL,
            text TEXT NOT NULL, searchedAt INTEGER NOT NULL, PRIMARY KEY(provider, `key`))""")
        db.execSQL("""CREATE TABLE published_downloads (sourceId TEXT NOT NULL, trackId TEXT NOT NULL,
            trackKey TEXT NOT NULL, PRIMARY KEY(sourceId, trackId))""")
        db.execSQL("""INSERT INTO published_downloads (sourceId, trackId, trackKey)
            SELECT sourceId, trackId, trackKey FROM downloads WHERE stage = 'COMPLETE' AND trackKey IS NOT NULL""")
        // Auto-discovered tracks can reappear under the same ID on explicit import.
        db.execSQL("""UPDATE tracks SET available = 0 WHERE ownedByApp = 0 AND documentUri IS NULL
            AND NOT EXISTS (SELECT 1 FROM folder_audio WHERE folder_audio.trackId = tracks.id)
            AND id NOT IN (SELECT trackKey FROM published_downloads)""")
    }
}

internal val RecordingDetailsMigration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE recording_details (trackId TEXT NOT NULL PRIMARY KEY,
            releaseYear INTEGER, trackNumber INTEGER, source TEXT NOT NULL)""")
    }
}

internal val WorkflowMigration = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE workflow_batch (id INTEGER NOT NULL PRIMARY KEY, recipe TEXT NOT NULL, audioConsent INTEGER NOT NULL)")
        db.execSQL("""CREATE TABLE workflow_items (trackId TEXT NOT NULL PRIMARY KEY, position INTEGER NOT NULL,
            title TEXT NOT NULL, stage TEXT NOT NULL, step INTEGER NOT NULL, inFlight TEXT, message TEXT NOT NULL, applied TEXT NOT NULL)""")
        db.execSQL("""CREATE TABLE workflow_drafts (trackId TEXT NOT NULL, part INTEGER NOT NULL, data BLOB NOT NULL, PRIMARY KEY(trackId, part))""")
    }
}

internal val ReliabilityMigration = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE hidden_songs (id TEXT NOT NULL PRIMARY KEY, documentKey TEXT NOT NULL, title TEXT NOT NULL)")
        db.execSQL("ALTER TABLE tracks ADD COLUMN searchKey TEXT NOT NULL DEFAULT ''")
        db.query("SELECT id,title,artist,album FROM tracks").use { rows ->
            db.compileStatement("UPDATE tracks SET searchKey=? WHERE id=?").use { update ->
                while (rows.moveToNext()) {
                    update.bindString(1, app.semplice.player.library.searchFields(rows.getString(1), rows.getString(2), rows.getString(3)))
                    update.bindString(2, rows.getString(0))
                    update.executeUpdateDelete()
                }
            }
        }
        db.execSQL("ALTER TABLE downloads ADD COLUMN sourceAuthor INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE downloads ADD COLUMN sourceCover INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE downloads ADD COLUMN artwork TEXT")
        db.execSQL("""CREATE TABLE listening_days (roundId TEXT NOT NULL, day INTEGER NOT NULL, mediaId TEXT NOT NULL,
            title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, elapsed INTEGER NOT NULL, plays INTEGER NOT NULL,
            PRIMARY KEY(roundId,day))""")
        db.execSQL("CREATE INDEX index_listening_days_day ON listening_days(day)")
    }
}

internal val InfoMigration = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE info_entities (uid TEXT NOT NULL PRIMARY KEY, kind TEXT NOT NULL,
            display TEXT NOT NULL, aliases TEXT NOT NULL)""")
        db.execSQL("""CREATE TABLE info_links (trackId TEXT NOT NULL, kind TEXT NOT NULL, uid TEXT NOT NULL,
            manual INTEGER NOT NULL, excluded TEXT NOT NULL, edition TEXT NOT NULL, PRIMARY KEY(trackId,kind))""")
        db.execSQL("CREATE INDEX index_info_links_uid ON info_links(uid)")
        db.execSQL("CREATE TABLE info_scans (trackId TEXT NOT NULL PRIMARY KEY, modified INTEGER NOT NULL, bytes INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE info_cache (cacheKey TEXT NOT NULL PRIMARY KEY, savedAt INTEGER NOT NULL, payload TEXT NOT NULL)")
        db.execSQL("ALTER TABLE published_downloads ADD COLUMN coverState TEXT NOT NULL DEFAULT 'UNKNOWN'")
        db.execSQL("ALTER TABLE published_downloads ADD COLUMN coverUrl TEXT")
        db.execSQL("ALTER TABLE published_downloads ADD COLUMN coverToken TEXT")
        db.execSQL("""UPDATE published_downloads SET coverState='DISABLED' WHERE EXISTS(
            SELECT 1 FROM downloads d WHERE d.sourceId=published_downloads.sourceId
            AND d.trackId=published_downloads.trackId AND d.sourceCover=0)""")
    }
}

internal val LanguageMigration = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS track_languages (
            trackId TEXT NOT NULL PRIMARY KEY, stamp TEXT NOT NULL, titleTag TEXT NOT NULL,
            extraTag TEXT NOT NULL, lyricTag TEXT NOT NULL, subTag TEXT NOT NULL,
            FOREIGN KEY(trackId) REFERENCES tracks(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
    }
}
