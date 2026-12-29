package app.semplice.player

import android.database.sqlite.SQLiteDatabase
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.LibraryMigration
import app.semplice.player.data.HistoryAndFavoritesMigration
import app.semplice.player.data.ManualLibraryMigration
import app.semplice.player.data.WorkflowMigration
import app.semplice.player.data.RecordingDetailsMigration
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.downloads.SharedAudio
import app.semplice.player.library.TrackTags
import app.semplice.player.library.FileTags
import app.semplice.player.library.TagWriteException
import app.semplice.player.library.TagWriteFailure
import app.semplice.player.playback.HistoryEntry
import app.semplice.player.playback.ResumeRow
import app.semplice.player.sources.AudioType
import com.kyant.taglib.TagLib
import java.security.MessageDigest
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryUpgradeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val graph get() = context.sempliceGraph

    @Test fun migratesRealVersionOneSchemaWithoutDroppingData() = checkUpgrade(1)

    @Test fun migratesRealVersionTwoSchemaWithoutDroppingData() = checkUpgrade(2)

    @Test fun migratesVersionThreeAndHidesOnlyAutomaticallyDiscoveredTracks() = checkUpgrade(3)

    @Test fun migratesVersionFourAndKeepsExistingLibraryAndRecordingDetails() = checkUpgrade(4)

    @Test fun migratesVersionFiveAndAddsEmptyWorkflowTables() = checkUpgrade(5)

    @Test fun migratesBetaKeepingAllLegacyGroupsAndPublication() = checkUpgrade(7)

    @Test fun migratesGammaKeepingTracksAndAddingAnEmptyLanguageIndex() = checkUpgrade(8)

    @Test fun migratesDeltaKeepingLibraryAndAddingAiRecords() = checkUpgrade(9)

    @Test fun preservesVersionTenWhenInstallingHealthTables() = checkUpgrade(10)

    @Test fun preservesVersionElevenPlaylistsWhileRetiringSmartListsAndSavedQueues() = checkUpgrade(11)

    @Test fun alphaRebuildsEmptyPlaylistTablesAndPreservesExistingFavorites() = checkUpgrade(12)

    private fun checkUpgrade(version: Int) = runBlocking(Dispatchers.IO) {
        val name = "semplice-qa-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name)
        path.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { legacy ->
            val contents = instrumentation.context.assets.open("app.semplice.player.data.SempliceDatabase/$version.json")
                .bufferedReader().use { it.readText() }
            val tables = JSONObject(contents).getJSONObject("database").getJSONArray("entities")
            repeat(tables.length()) { index ->
                val definition = tables.getJSONObject(index)
                val table = definition.getString("tableName")
                legacy.execSQL(definition.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = definition.optJSONArray("indices")
                repeat(indices?.length() ?: 0) { i ->
                    legacy.execSQL(requireNotNull(indices).getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            legacy.execSQL("""INSERT INTO tracks
                (id,uri,ownedByApp,title,artist,album,albumKey,folderKey,folder,durationMs,dateAdded,dateModified,size,available)
                VALUES ('media:external_primary:9','content://media/external_primary/audio/media/9',1,'晴天','周杰伦',
                    'Legacy','6:Legacy周杰伦','','',10000,5,6,90,1)""")
            legacy.execSQL("""INSERT INTO tracks
                (id,uri,ownedByApp,title,artist,album,albumKey,folderKey,folder,durationMs,dateAdded,dateModified,size,available)
                VALUES ('legacy-auto','content://media/external_primary/audio/media/123',0,'Notification tone','','',
                    '','','Notifications',1000,5,6,90,1)""")
            legacy.execSQL("INSERT INTO favorites (trackId) VALUES ('media:external_primary:9'), ('legacy-auto')")
            if (version < 12) {
                legacy.execSQL("INSERT INTO playlists (id,name) VALUES (3,'Old mix')")
                legacy.execSQL("INSERT INTO playlist_entries (playlistId,trackId,position) VALUES (3,'media:external_primary:9',0)")
                legacy.execSQL("INSERT INTO playlist_entries (playlistId,trackId,position) VALUES (3,'legacy-auto',1)")
            }
            legacy.execSQL("""INSERT INTO playback_resume (id,queueJson,`index`,positionMs,shuffle,repeatMode)
                VALUES (0,'["media:external_primary:9"]',0,3456,0,0)""")
            legacy.execSQL("""INSERT INTO downloads
                (sourceId,trackId,title,artist,url,mimeType,token,stage,trackKey,received,total,updatedAt)
                VALUES ('legacy','file','Download','','https://example.invalid/x','audio/mp4','qa','COMPLETE',
                    'media:external_primary:9',90,90,7)""")
            if (version >= 2) {
                legacy.execSQL("UPDATE tracks SET titleSort='QING TIAN',artistSort='ZHOU JIE LUN'")
                legacy.execSQL("""INSERT INTO music_folders(uri,name,lastScan,hasAccess)
                    VALUES ('content://test/tree/p','QA folder',123,1)""")
                legacy.execSQL("""INSERT INTO folder_audio(folderUri,documentKey,documentUri,trackId)
                    VALUES ('content://test/tree/p','test:p/a','content://test/tree/p/document/a','media:external_primary:9')""")
                legacy.execSQL("""INSERT INTO metadata_overrides(trackId,title,originalTitle,originalArtist,originalAlbum,fileBacked)
                    VALUES ('media:external_primary:9','Edited','晴天','周杰伦','Legacy',0)""")
            }
            if (version >= 4) {
                legacy.execSQL("UPDATE tracks SET available = 0 WHERE id = 'legacy-auto'")
                legacy.execSQL("""INSERT INTO published_downloads (sourceId,trackId,trackKey)
                    VALUES ('legacy','file','media:external_primary:9')""")
            }
            if (version >= 5) legacy.execSQL("""INSERT INTO recording_details(trackId,releaseYear,trackNumber,source)
                VALUES ('media:external_primary:9',1999,2,'legacy')""")
            if (version == 11) {
                legacy.execSQL("INSERT INTO smart_rules VALUES ('a','Rule','','','',0,0,0,0,0)")
                legacy.execSQL("INSERT INTO queue_sets VALUES ('q','Queue',0,10,0,0,8)")
                legacy.execSQL("INSERT INTO queue_members VALUES ('q',0,'legacy-auto',0,'Song','','')")
                legacy.execSQL("INSERT INTO starred_playlists VALUES (3)")
                legacy.execSQL("INSERT INTO listening_hours VALUES (4,6,1200)")
                legacy.execSQL("INSERT INTO list_modes VALUES ('track:PLAYLIST:3','CUSTOM'), ('favorites:online','TITLE')")
                legacy.execSQL("INSERT INTO list_ranks VALUES ('playlists:local','3',1,1)")
                legacy.execSQL("""INSERT INTO ai_changes VALUES
                    (1,'',0,'3','Old mix','ASSIST','','Playlist',0,1,'none','none')""")
                legacy.execSQL("INSERT INTO ai_parts VALUES (1,0,X'01')")
            }
            legacy.version = version
        }
        val isolated = object : android.content.ContextWrapper(context) {
            override fun getNoBackupFilesDir() = java.io.File(context.cacheDir, name).apply { mkdirs() }
            override fun getFilesDir() = noBackupFilesDir
        }
        val oldCover = app.semplice.player.library.customCoverFile(isolated, "playlist-cover:3")
        oldCover.parentFile!!.mkdirs()
        oldCover.writeText("old cover")
        val keptCover = app.semplice.player.library.customCoverFile(isolated, "media:external_primary:9")
        keptCover.writeText("kept")
        java.io.File(isolated.noBackupFilesDir, "retired-list-covers").writeText("3\n")
        val upgraded = Room.databaseBuilder(isolated, SempliceDatabase::class.java, name)
            .addMigrations(LibraryMigration, HistoryAndFavoritesMigration, ManualLibraryMigration, RecordingDetailsMigration, WorkflowMigration, app.semplice.player.data.ReliabilityMigration, app.semplice.player.data.InfoMigration, app.semplice.player.data.LanguageMigration, app.semplice.player.data.EpsilonMigration, app.semplice.player.data.LibraryFeaturesMigration,
                app.semplice.player.data.PreservePlaylistsMigration, app.semplice.player.data.RestorePlaylistTablesMigration).build()
        try {
            val key = "media:external_primary:9"
            assertTrue(upgraded.info().manual().isEmpty())
            assertEquals("old cover", oldCover.readText())
            assertEquals("kept", keptCover.readText())
            val sql = upgraded.openHelper.readableDatabase
            sql.query("SELECT name FROM sqlite_master WHERE type='table' AND name IN " +
                "('queue_sets','queue_members','smart_rules')").use {
                assertEquals(0, it.count)
            }
            assertEquals(13, sql.version)
            val lists = upgraded.library()
            if (version == 12) {
                assertTrue(lists.playlists().first().isEmpty())
                val newId = lists.createPlaylist(app.semplice.player.library.Playlist(name = "Beta"))
                assertTrue(newId > Int.MAX_VALUE)
                lists.addToPlaylist(app.semplice.player.library.PlaylistEntry(newId, key, 0))
                lists.starPlaylist(app.semplice.player.library.StarredPlaylist(newId))
                assertTrue(lists.playlists().first().single().starred)
                assertEquals(key, lists.playlistTracksForQueue(newId).single().id)
                lists.deletePlaylist(newId)
                assertTrue(lists.playlistMemberIds(newId).first().isEmpty())
                assertFalse(upgraded.aiRecords().playlistStarred(newId))
            } else {
                assertEquals(listOf(key, "legacy-auto"), upgraded.aiRecords().playlistSongs(3))
                assertEquals(key, lists.playlistTracksForQueue(3).single().id)
                assertEquals("Old mix", lists.playlists().first().single().name)
                assertEquals(key, lists.playlists().first().single().coverTrackId)
            }
            if (version == 11) {
                assertTrue(lists.playlists().first().single().starred)
                assertEquals(1200L, upgraded.features().elapsed(4,6))
                assertTrue(upgraded.aiRecords().ranks().single().pinned)
                assertEquals(setOf("favorites:online", "track:PLAYLIST:3"), upgraded.aiRecords().modes().map { it.scope }.toSet())
                assertEquals("ARCHIVED", upgraded.aiRecords().allChanges().single().kind)
            }
            assertTrue(upgraded.languages().known(listOf(key)).isEmpty())
            assertTrue(upgraded.workflows().items().first().isEmpty())
            assertTrue(upgraded.workflows().current() == null)
            if (version >= 5) assertEquals(1999, upgraded.organizing().recordingDetailsNow(key)?.releaseYear)
            val track = requireNotNull(upgraded.library().track(key))
            assertEquals('Q', track.titleSort.first())
            assertEquals('Z', track.artistSort.first())
            assertTrue(upgraded.library().isFavorite(key))
            assertFalse(requireNotNull(upgraded.library().track("legacy-auto")).available)
            assertTrue(upgraded.library().isFavorite("legacy-auto"))
            assertEquals(key, upgraded.organizing().publishedTrack("legacy", "file"))
            assertEquals(3456L, upgraded.resume().load()?.positionMs)
            assertEquals(key, upgraded.downloads().get("legacy", "file")?.trackKey)
            if (version >= 2) {
                assertEquals("QA folder", upgraded.library().folderRows().single().name)
                assertEquals(key, upgraded.library().folderAudio().single().trackId)
                assertEquals("Edited", upgraded.library().overrideFor(key)?.title)
            }
            assertTrue(upgraded.history().recent().first().isEmpty())
            upgraded.history().record(HistoryEntry(key, 8, "晴天", "周杰伦", null, null))
            assertEquals(key, upgraded.history().recent().first().single().mediaId)
            upgraded.organizing().saveRecordingDetails(app.semplice.player.data.RecordingDetails(
                key, 2003, 3, "https://musicbrainz.org/recording/fixture"))
            assertEquals(2003, upgraded.organizing().recordingDetailsNow(key)?.releaseYear)
            assertEquals(3, upgraded.organizing().recordingDetailsNow(key)?.trackNumber)
        } finally {
            upgraded.close()
            isolated.filesDir.deleteRecursively()
            context.deleteDatabase(name)
        }
    }

    @Test fun historyDeduplicatesTrimsAndDoesNotEraseTheResumeRecord() = runBlocking(Dispatchers.IO) {
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val resume = ResumeRow(0, """["track-10"]""", 0, 1234, false, 0)
            db.resume().save(resume)
            val history = db.history()
            repeat(53) { history.record(HistoryEntry("track-$it", it.toLong(), "Song $it", "QA", null, null)) }
            assertEquals(50, history.recent().first().size)
            assertEquals("track-52", history.recent().first().first().mediaId)
            history.record(HistoryEntry("track-10", 100, "Replay", "QA", null, null))
            assertEquals("Replay", history.recent().first().first().title)
            assertEquals(1, history.recent().first().count { it.mediaId == "track-10" })
            history.remove("track-10")
            assertEquals(49, history.recent().first().size)
            history.clear()
            assertTrue(history.recent().first().isEmpty())
            assertEquals(resume, db.resume().load())
        } finally {
            db.close()
        }
    }

    @Test fun overridesKeepOriginalBytesAndThreeFormatsActuallyWriteTags() = runBlocking(Dispatchers.IO) {
        for (type in listOf(AudioType.MP3, AudioType.FLAC, AudioType.M4A)) {
            val task = DownloadTask("qa-tag", type.name, "QA original ${type.name}", "QA artist", "",
                type.mime, UUID.randomUUID().toString(), updatedAt = 0)
            val media = SharedAudio(context)
            val uri = media.reserve(task, type)
            try {
                instrumentation.context.assets.open("audio/qa.${type.extension}").use { input ->
                    media.open(uri).use { input.copyTo(it) }
                }
                media.publish(uri)
                val track = graph.library.indexPublished(uri)
                require(graph.fileTags.info(track).canWriteFormat)
                val initial = hash(uri)
                val local = TrackTags("Semplice only", "This app", "QA")
                graph.library.saveMetadata(track.id, local)
                graph.library.refreshNow()
                assertEquals(local.title, graph.library.track(track.id)?.title)
                assertEquals(initial, hash(uri))
                fun properties(): Map<String, List<String>> {
                    val fd = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r"))
                    return requireNotNull(TagLib.getMetadata(fd.detachFd(), false)).propertyMap.mapValues { it.value.toList() }
                }
                val original = properties()
                tagWriter(context).write(track, uri, local, year = 2007, textFields = emptySet()) {}
                val partial = properties()
                assertEquals("2007", partial["DATE"]?.firstOrNull())
                for (field in original.keys + listOf("TITLE", "ARTIST", "ALBUM")) {
                    if (field != "DATE") assertEquals("${type.name} · $field", original[field], partial[field])
                }
                assertEquals(local.title, graph.library.track(track.id)?.title)
                val updated = TrackTags("写回 ${type.name}", "QA author", "QA album")
                tagWriter(context).write(track, uri, updated) {}
                assertNotEquals(initial, hash(uri))
                val readback = MediaMetadataRetriever()
                try {
                    readback.setDataSource(context, uri)
                    assertEquals(updated.title, readback.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
                    assertEquals(updated.artist, readback.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
                    assertEquals(updated.album, readback.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM))
                    assertEquals("yes", readback.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                } finally {
                    readback.release()
                }
                assertFalse(graph.fileTags.info(track).recovery)
                graph.db.library().removeOverride(track.id)
            } finally {
                context.contentResolver.delete(uri, null, null)
                graph.library.refreshNow()
            }
        }
    }

    @Test fun failedWriteRestoresExactOriginalBytes() = runBlocking(Dispatchers.IO) {
        val storage = SharedAudio(context)
        val task = DownloadTask("qa-tag", "failed-write", "Rollback", "", "",
            AudioType.MP3.mime, UUID.randomUUID().toString(), updatedAt = 0)
        val uri = storage.reserve(task, AudioType.MP3)
        try {
            storage.open(uri).use { output ->
                instrumentation.context.assets.open("audio/qa.mp3").use { it.copyTo(output) }
            }
            storage.publish(uri)
            val track = graph.library.indexPublished(uri)
            val noBackup = FileTags(context, backup = { _, _, _ -> error("Writes must work without a backup folder") })
            noBackup.write(track, uri, TrackTags("Write without backup", "", "")) {}
            assertFalse(noBackup.info(track).recovery)
            val initial = hash(uri)
            val writer = tagWriter(context) { throw IOException("Injected failure after source write") }
            val failure = runCatching { writer.write(track, uri, TrackTags("Do not keep", "", "")) {} }.exceptionOrNull()
            assertEquals(TagWriteFailure.WRITE_FAILED, (failure as TagWriteException).failure)
            assertEquals(initial, hash(uri))
            assertFalse(writer.info(track).recovery)
            var externalHash = ""
            val conflict = runCatching {
                tagWriter(context).write(track, uri, TrackTags("Concurrent edit", "", "")) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wa")).use {
                        it.write("another editor".encodeToByteArray())
                    }
                    externalHash = hash(uri)
                }
            }.exceptionOrNull()
            assertEquals(TagWriteFailure.FILE_CHANGED, (conflict as TagWriteException).failure)
            assertNotEquals(initial, externalHash)
            assertEquals(externalHash, hash(uri))
            assertFalse(writer.info(track).recovery)
        } finally {
            context.contentResolver.delete(uri, null, null)
            graph.library.refreshNow()
        }
    }

    @Test fun concurrentSaveAfterWriteSurvivesRollbackAndRecoveryUntilOriginalIsArchived() = runBlocking(Dispatchers.IO) {
        val storage = SharedAudio(context)
        val task = DownloadTask("qa-tag", "changed-after-write", "Conflict", "", "",
            AudioType.MP3.mime, UUID.randomUUID().toString(), updatedAt = 0)
        val uri = storage.reserve(task, AudioType.MP3)
        try {
            storage.open(uri).use { output -> instrumentation.context.assets.open("audio/qa.mp3").use { it.copyTo(output) } }
            storage.publish(uri)
            val track = graph.library.indexPublished(uri)
            val initial = hash(uri)
            var external = ""
            val writer = tagWriter(context) {
                requireNotNull(context.contentResolver.openOutputStream(uri, "wa")).use {
                    it.write("external-save-after-commit".encodeToByteArray())
                }
                external = hash(uri)
            }
            val failure = runCatching { writer.write(track, uri, TrackTags("Edited", "", "")) {} }.exceptionOrNull()
            assertEquals(TagWriteFailure.FILE_CHANGED, (failure as TagWriteException).failure)
            assertNotEquals(initial, external)
            assertEquals(external, hash(uri))
            assertTrue(writer.info(track).recovery)
            writer.discardPreparations()
            val restore = runCatching { writer.restore(track, uri) {} }.exceptionOrNull()
            assertEquals(TagWriteFailure.FILE_CHANGED, (restore as TagWriteException).failure)
            assertEquals(external, hash(uri))
            val blocked = FileTags(context, backup = { _, _, _ -> throw IOException("Folder unavailable") })
            assertTrue(runCatching { blocked.archiveRecovery(track) }.isFailure)
            assertTrue(writer.info(track).recovery)
            var archived = false
            FileTags(context, backup = { _, original, digest ->
                assertEquals(initial, digest)
                assertTrue(original.inputStream().use {
                    app.semplice.player.library.verifyBackup(it, original.length(), digest)
                })
                archived = true
            }).archiveRecovery(track)
            assertTrue(archived)
            assertFalse(writer.info(track).recovery)
            assertEquals(external, hash(uri))
        } finally {
            context.contentResolver.delete(uri, null, null)
            graph.library.refreshNow()
        }
    }

    @Test fun interruptedSequentialOverwriteCanRestoreTheCompleteOriginal() = runBlocking(Dispatchers.IO) {
        val storage = SharedAudio(context)
        val task = DownloadTask("qa-tag", "partial-write", "Partial", "", "",
            AudioType.MP3.mime, UUID.randomUUID().toString(), updatedAt = 0)
        val uri = storage.reserve(task, AudioType.MP3)
        fun bytes() = requireNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() }
        try {
            storage.open(uri).use { output -> instrumentation.context.assets.open("audio/qa.mp3").use { it.copyTo(output) } }
            storage.publish(uri)
            val track = graph.library.indexPublished(uri)
            val before = bytes()
            val writer = tagWriter(context) {
                val candidate = bytes()
                val first = (0 until minOf(before.size, candidate.size)).first { before[it] != candidate[it] }
                val incomplete = candidate.copyInto(before.clone(), endIndex = first + 1)
                check(!incomplete.contentEquals(candidate))
                requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(incomplete) }
            }
            val failure = runCatching {
                writer.write(track, uri, TrackTags("Unfinished edit", "Edited artist", "Edited album")) {}
            }.exceptionOrNull()
            assertEquals(TagWriteFailure.FILE_CHANGED, (failure as TagWriteException).failure)
            assertFalse(before.contentEquals(bytes()))
            assertTrue(writer.info(track).recovery)
            tagWriter(context).restore(track, uri) {}
            assertTrue(before.contentEquals(bytes()))
            assertFalse(writer.info(track).recovery)
        } finally {
            context.contentResolver.delete(uri, null, null)
            graph.library.refreshNow()
        }
    }

    private fun hash(uri: Uri): String = context.contentResolver.openInputStream(uri)!!.use {
        MessageDigest.getInstance("SHA-256").digest(it.readBytes()).toHexString()
    }
}
