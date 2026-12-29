package app.semplice.player.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Version 12 removed ordinary playlists. Never route a populated older DB through it. */
internal object PreservePlaylistsMigration : Migration(11, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        for (table in listOf("queue_members", "queue_sets", "smart_rules")) {
            db.execSQL("DROP TABLE $table")
        }
        // Keep the history label but retire the previous AI undo operation.
        db.execSQL("UPDATE ai_changes SET kind='ARCHIVED', source='ASSIST · Playlist' WHERE kind='ASSIST'")
    }
}

internal object RestorePlaylistTablesMigration : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE playlists (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL)""")
        db.execSQL("""CREATE TABLE playlist_entries (
            playlistId INTEGER NOT NULL, trackId TEXT NOT NULL, position INTEGER NOT NULL,
            PRIMARY KEY(playlistId, trackId), FOREIGN KEY(playlistId) REFERENCES playlists(id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX index_playlist_entries_playlistId_position ON playlist_entries (playlistId, position)")
        db.execSQL("""CREATE TABLE starred_playlists (playlistId INTEGER NOT NULL PRIMARY KEY,
            FOREIGN KEY(playlistId) REFERENCES playlists(id) ON DELETE CASCADE)""")
        // Old covers were keyed only by numeric id. A terminated alpha process may
        // have left files and a pending deletion journal. Never replay that journal
        // and allocate new IDs outside its range so no orphan is assigned to a new list.
        db.execSQL("INSERT INTO sqlite_sequence(name,seq) VALUES ('playlists',4294967296)")
    }
}
