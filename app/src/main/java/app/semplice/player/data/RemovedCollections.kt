package app.semplice.player.data

import android.content.Context
import android.util.AtomicFile
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.semplice.player.library.customCoverFile
import java.io.File
import java.io.IOException

/** Apply the database change in Room's transaction. Clean up files only after commit.
 * The id-only journal also covers a process exit between migration and the first onOpen. */
internal class RemovedCollections(private val context: Context) : RoomDatabase.Callback() {
    private val journal = AtomicFile(File(context.noBackupFilesDir, "retired-list-covers"))

    val migration = object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.query("SELECT id FROM playlists").use { rows ->
                val stream = journal.startWrite()
                try {
                    val writer = stream.bufferedWriter()
                    while (rows.moveToNext()) writer.appendLine(rows.getLong(0).toString())
                    writer.flush()
                    journal.finishWrite(stream)
                } catch (failure: Throwable) {
                    journal.failWrite(stream)
                    throw failure
                }
            }
            // Room may enable foreign key enforcement only after migration on older devices.
            val retired = "kind='ASSIST' OR (kind='ARCHIVED' AND source LIKE '%ASSIST · Playlist')"
            db.execSQL("DELETE FROM ai_parts WHERE seq IN (SELECT seq FROM ai_changes WHERE $retired)")
            db.execSQL("DELETE FROM ai_changes WHERE $retired")
            for (table in listOf("list_modes", "list_ranks")) {
                db.execSQL("DELETE FROM $table WHERE scope GLOB 'playlists:*' OR scope GLOB 'track:PLAYLIST:*'")
            }
            // Rows created for online playlist entries were never local files. Online
            // favorites, the active queue and listening history have their own storage.
            db.execSQL("""DELETE FROM tracks WHERE available=0 AND id GLOB 'plugin:*'
                AND uri GLOB 'semplice-plugin:*' AND id IN (SELECT trackId FROM playlist_entries)""")
            for (table in listOf("queue_members", "queue_sets", "smart_rules",
                "starred_playlists", "playlist_entries", "playlists")) {
                db.execSQL("DROP TABLE $table")
            }
        }
    }

    override fun onOpen(db: SupportSQLiteDatabase) {
        if (!journal.baseFile.exists()) return
        try {
            journal.openRead().bufferedReader().useLines { ids ->
                ids.forEach { value ->
                    val id = value.toLongOrNull() ?: return@forEach
                    val file = AtomicFile(customCoverFile(context, "playlist-cover:$id"))
                    file.delete()
                    if (file.baseFile.exists()) return
                }
            }
            journal.delete()
        } catch (_: IOException) {
            // Retry on the next open without blocking access to the user's music.
        }
    }
}

internal fun retiredScope(scope: String) =
    scope.startsWith("playlists:") || scope.startsWith("track:PLAYLIST:")
