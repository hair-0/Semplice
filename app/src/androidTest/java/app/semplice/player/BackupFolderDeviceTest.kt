package app.semplice.player

import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.library.BackupUnavailable
import app.semplice.player.library.FolderGrants
import app.semplice.player.library.OriginalBackups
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
        val expected = DocumentsContract.buildTreeDocumentUri(authority, path)
        val grants = FolderGrants(context)
        assertNull(grants.backup)
        assertTrue(resolver.persistedUriPermissions.none { it.uri == expected })
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val result = CompletableDeferred<Uri?>()
            scenario.onActivity { activity ->
                val picker = activity.activityResultRegistry.register("qa-folder", ActivityResultContracts.OpenDocumentTree()) {
                    result.complete(it)
                }
                picker.launch(DocumentsContract.buildDocumentUri(authority, path))
            }
            val tree = requireNotNull(withTimeout(180_000) { result.await() })
            assertEquals(expected, tree)
            assertTrue(children(tree).isEmpty())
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
}
