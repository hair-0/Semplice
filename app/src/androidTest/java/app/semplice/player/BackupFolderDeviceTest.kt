package app.semplice.player

import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.HealthRow
import app.semplice.player.data.ScanState
import app.semplice.player.library.CoverCache
import app.semplice.player.library.HealthInspector
import app.semplice.player.library.Track
import app.semplice.player.library.BackupUnavailable
import app.semplice.player.library.FileTags
import app.semplice.player.library.FolderGrants
import app.semplice.player.library.externalTreeChildId
import app.semplice.player.library.OriginalBackups
import app.semplice.player.playback.SidecarIssue
import app.semplice.player.playback.LyricAudit
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricsChanged
import app.semplice.player.playback.LyricsStore
import app.semplice.player.playback.portableLyrics
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Explicit opt-in on an empty emulator. The Android picker must return the named, empty fixture directory. */
class BackupFolderDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver get() = context.contentResolver

    private fun children(tree: Uri): List<Pair<String, Uri>> {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root)
        val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID)
        return requireNotNull(resolver.query(list, columns, null, null, null)).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0) to
                    DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(1)))
            }
        }
    }

    @Test fun verifiedCopyAndScopedAccessWithAndroidPicker(): Unit = runBlocking(Dispatchers.IO) {
        val nonce = InstrumentationRegistry.getArguments().getString("qaBackupFolder").orEmpty()
        assumeTrue(nonce.matches(Regex("[0-9a-f]{12}")))
        val authority = "com.android.externalstorage.documents"
        val path = "primary:Documents/Semplice-QA-$nonce"
        val allowed = setOf(DocumentsContract.buildTreeDocumentUri(authority, path),
            DocumentsContract.buildTreeDocumentUri(authority, "home:Semplice-QA-$nonce"))
        val grants = FolderGrants(context)
        assertNull(grants.backup)
        assertTrue(resolver.persistedUriPermissions.none { it.uri in allowed })
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            suspend fun pick(attempt: Int): Uri {
                val result = CompletableDeferred<Uri?>()
                scenario.onActivity { activity ->
                    val picker = activity.activityResultRegistry.register("qa-folder-$attempt", ActivityResultContracts.OpenDocumentTree()) {
                        result.complete(it)
                    }
                    picker.launch(DocumentsContract.buildDocumentUri(authority, path))
                }
                val selected = requireNotNull(withTimeout(180_000) { result.await() })
                assertTrue("Unexpected folder $selected", selected in allowed)
                assertTrue(children(selected).isEmpty())
                return selected
            }
            val tree = pick(1)
            val backups = OriginalBackups(context)
            val original = File.createTempFile("qa-original-", ".bin", context.cacheDir)
            val bytes = ByteArray(150_000) { (it % 223).toByte() }
            original.writeBytes(bytes)
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
            val target = Uri.fromFile(original)
            try {
                val refused = runCatching { grants.selectBackup(tree) { throw BackupUnavailable() } }
                assertTrue(refused.exceptionOrNull() is BackupUnavailable)
                assertTrue(resolver.persistedUriPermissions.none { it.uri == tree })
                // Releasing the rejected grant can also revoke the right to persist it again.
                assertEquals(tree, pick(2))
                backups.choose(tree)
                assertEquals(tree, grants.backup)
                assertTrue(grants.music().none { it.uri == tree })
                assertTrue(runCatching { grants.ensureMusicWrite(tree) }.exceptionOrNull() is SecurityException)
                backups.audio(target, original, sha)
                backups.sidecar(target, bytes)
                val records = children(tree)
                assertEquals(2, records.size)
                for ((name, uri) in records) {
                    assertTrue(name.endsWith(".bak"))
                    assertArrayEquals(bytes, resolver.openInputStream(uri)!!.use { it.readBytes() })
                }
                val corrupt = runCatching { backups.audio(target, original, "0".repeat(64)) }
                assertTrue(corrupt.exceptionOrNull() is BackupUnavailable)
                assertEquals(records.toSet(), children(tree).toSet())
                assertTrue(grants.authorizeMusic(tree, requireWrite = true) { true })
                assertTrue(grants.music().any { it.uri == tree && it.isWritePermission })
                checkCompanionLyrics(tree, backups, nonce)
                backups.choose(null)
                assertTrue(grants.music().any { it.uri == tree && it.isWritePermission })
                backups.choose(tree)
                grants.removeMusic(tree)
                assertTrue(grants.music().none { it.uri == tree })
                assertEquals(records.toSet(), children(tree).toSet())
                for ((_, uri) in records) assertTrue(DocumentsContract.deleteDocument(resolver, uri))
                backups.choose(null)
                assertTrue(resolver.persistedUriPermissions.none { it.uri == tree })
                assertTrue(runCatching { backups.audio(target, original, sha) }.exceptionOrNull() is BackupUnavailable)
            } finally {
                original.delete()
                backups.choose(null)
                grants.removeMusic(tree)
            }
        }
    }

    private suspend fun checkCompanionLyrics(tree: Uri, backups: OriginalBackups, nonce: String) {
        val existing = children(tree).map { it.second }.toSet()
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val audio = requireNotNull(DocumentsContract.createDocument(resolver, folder, "audio/mpeg", "fixture.mp3"))
        val id = "qa-sidecar-$nonce"
        val store = LyricsStore(context, documentFor = { audio }, backup = backups::sidecar)
        val rows = listOf(LyricLine(300L, "Fixture A"))
        val other = listOf(LyricLine(500L, "Fixture B"))
        fun read(uri: Uri) = requireNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
        fun write(uri: Uri, bytes: ByteArray) = requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
        fun companion() = children(tree).singleOrNull { it.first == "fixture.lrc" }?.second
        try {
            // Change only the companion, including equal-length edits made in the same second.
            val sample = InstrumentationRegistry.getInstrumentation().context.assets.open("audio/qa.mp3").use { it.readBytes() }
            write(audio, sample)
            val inspector = HealthInspector(context, CoverCache(context), store) { audio }
            val track = Track(id, audio.toString(), audio.toString(), title = "Fixture", size = sample.size.toLong())
            val tags = FileTags(context)
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val fullId = "primary:Documents/Semplice-QA-$nonce/fixture.mp3"
            val childId = requireNotNull(externalTreeChildId(rootId, fullId))
            assertArrayEquals(sample, read(DocumentsContract.buildDocumentUriUsingTree(tree, childId)))
            fun document(id: String) = DocumentsContract.buildDocumentUri(requireNotNull(tree.authority), id)
            assertTrue(tags.sameFile(track, document(fullId)))
            assertTrue(tags.sameFile(track, document("home:Semplice-QA-$nonce/fixture.mp3")))
            assertFalse(tags.sameFile(track, document("home:Other-$nonce/fixture.mp3")))
            assertFalse(tags.sameFile(track, DocumentsContract.buildDocumentUri("other.provider", fullId)))
            var previous: HealthRow? = null
            suspend fun scan(token: Long, expectedMissing: Boolean) {
                val row = inspector.read(track, null, previous, ScanState(token = token, total = 1, status = "running"),
                    false, null, inspector.newScanIndex()) { true }
                assertEquals(token, row.scan)
                assertTrue(row.flags, row.stamp.isNotEmpty())
                assertFalse(row.stamp.contains(nonce))
                assertEquals(row.flags, expectedMissing, "|lyrics|" in row.flags)
                previous = row
            }
            scan(1, true)
            val sidecar = requireNotNull(DocumentsContract.createDocument(resolver, folder, "application/octet-stream", "fixture.lrc"))
            val text = portableLyrics(rows)
            write(sidecar, text)
            scan(2, false)
            scan(3, false)
            write(sidecar, ByteArray(text.size) { 32 })
            scan(4, true)
            write(sidecar, text)
            scan(5, false)
            assertTrue(DocumentsContract.deleteDocument(resolver, sidecar))
            scan(6, true)
            assertArrayEquals(sample, read(audio))

            // Creating and undoing a new LRC requires proof of its identity.
            val fresh = LyricAudit(id)
            assertTrue(withContext(fresh) { store.saveDraft(id, rows, localOnly = false) })
            val created = requireNotNull(fresh.edit)
            assertNull(created.before.sibling)
            assertNotNull(created.document)
            assertArrayEquals(portableLyrics(rows), read(requireNotNull(companion())))
            for (unrelated in listOf(null, "other-document")) {
                assertTrue(runCatching { store.restoreCopy(id, created.before, created.after, unrelated) }
                    .exceptionOrNull() is LyricsChanged)
                assertNotNull(companion())
            }
            store.restoreCopy(id, created.before, created.after, created.document)
            assertNull(companion())
            assertTrue(children(tree).any { (name, uri) ->
                name.endsWith(".bak") && uri !in existing && read(uri).contentEquals(portableLyrics(rows))
            })

            // An existing empty file is not a newly created file. Undo must leave it in place.
            val empty = requireNotNull(DocumentsContract.createDocument(resolver, folder, "application/octet-stream", "fixture.lrc"))
            val rewrite = LyricAudit(id)
            assertTrue(withContext(rewrite) { store.saveDraft(id, rows, localOnly = false) })
            val replaced = requireNotNull(rewrite.edit)
            assertEquals("", replaced.before.sibling)
            store.restoreCopy(id, replaced.before, replaced.after, replaced.document)
            assertEquals(empty, companion())
            assertEquals(0, read(empty).size)

            // Edits confined to the app and their undo leave external changes alone.
            write(empty, portableLyrics(rows))
            val local = LyricAudit(id)
            assertFalse(withContext(local) { store.saveDraft(id, other) })
            val localEdit = requireNotNull(local.edit)
            assertNull(localEdit.before.sibling)
            assertNull(localEdit.after.sibling)
            write(empty, portableLyrics(other))
            store.restoreCopy(id, localEdit.before, localEdit.after)
            assertArrayEquals(portableLyrics(other), read(empty))

            // A backup failure must preserve both the user's external copy and the app draft.
            val offline = LyricsStore(context, documentFor = { audio }, backup = { _, _ -> throw java.io.IOException() })
            val failed = offline.saveDraftResult(id, rows, localOnly = false)
            assertFalse(failed.mirrored)
            assertEquals(SidecarIssue.BACKUP, failed.issue)
            assertEquals(rows, store.load(id, audio).lines)
            assertArrayEquals(portableLyrics(other), read(empty))
            store.clear(id)

            // Simulate a second editor saving during backup.
            val racing = LyricsStore(context, documentFor = { audio }, backup = { uri, original ->
                backups.sidecar(uri, original)
                write(uri, "External edit".encodeToByteArray())
            })
            assertTrue(runCatching { racing.saveDraft(id, rows, localOnly = false) }.exceptionOrNull() is LyricsChanged)
            assertArrayEquals("External edit".encodeToByteArray(), read(empty))
            assertNull(store.copyForHistory(id).local)

            // Repeated exports must ask for a new destination.
            assertTrue(store.exportVersion(id, rows, "en", "Fixture"))
            val export = children(tree).single { it.first == "fixture.en.lrc" }.second
            val first = read(export)
            assertFalse(store.exportVersion(id, other, "en", "Different"))
            assertFalse(store.exportVersion(id, other, "en", "Different", export))
            assertFalse(store.exportCopy(export, other))
            assertArrayEquals(first, read(export))
            assertTrue(DocumentsContract.deleteDocument(resolver, export))
            val copy = requireNotNull(DocumentsContract.createDocument(resolver, folder, "application/octet-stream", "fixture.en.lrc"))
            assertTrue(store.exportCopy(copy, other))
            assertArrayEquals(portableLyrics(other), read(copy))
            assertArrayEquals(sample, read(audio))
        } finally {
            store.clear(id)
            children(tree).filter { (name, uri) ->
                uri !in existing && (name in setOf("fixture.mp3", "fixture.lrc", "fixture.en.lrc") ||
                    name.endsWith("-fixture.lrc.bak"))
            }.forEach { (_, uri) -> assertTrue(DocumentsContract.deleteDocument(resolver, uri)) }
        }
    }
}
