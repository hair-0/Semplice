package app.semplice.player.library

import android.content.Context
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION as READ
import android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION as WRITE
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val BOTH = READ or WRITE

/** Android pools grants by URI. Track exactly the bits that were acquired solely for backups. */
internal data class BackupGrant(val tree: String?, val owned: Int = 0) {
    fun musicFlags(uri: String, granted: Int): Int =
        granted and BOTH and if (tree == uri) owned.inv() else BOTH

    fun replacing(uri: String, prior: Int) =
        BackupGrant(uri, BOTH and musicFlags(uri, prior).inv())

    fun shared(uri: String, granted: Int) =
        if (uri == tree) copy(owned = owned and granted.inv()) else this
}

internal data class MusicGrant(val uri: Uri, val isWritePermission: Boolean)

internal class FolderGrants(context: Context) {
    private val prefs = context.getSharedPreferences("original-backup-folder", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver
    private companion object {
        val edits = Mutex()
        @Volatile var pending: BackupGrant? = null
    }

    private fun read(): BackupGrant {
        val data = prefs.all
        return BackupGrant(data["tree"] as? String, ((data["backupBits"] as? Int) ?: 0) and BOTH)
    }

    val backup get() = read().tree?.toUri()

    fun ensureMusicWrite(uri: Uri) {
        val key = treeKey(uri) ?: return
        fun backupOnly(grant: BackupGrant) = grant.owned and WRITE != 0 &&
            grant.tree?.toUri()?.let(::treeKey) == key
        if (backupOnly(read()) || pending?.let(::backupOnly) == true)
            throw SecurityException("Folder authorized for backups only")
    }

    private fun save(value: BackupGrant) {
        val editor = prefs.edit()
        editor.putString("tree", value.tree).putInt("backupBits", value.owned)
        if (!editor.commit()) throw IOException("Cannot save folder access")
    }

    private fun flags(uri: Uri): Int {
        val permission = resolver.persistedUriPermissions.firstOrNull { it.uri == uri } ?: return 0
        return (if (permission.isReadPermission) READ else 0) or (if (permission.isWritePermission) WRITE else 0)
    }

    /** A backup folder must not become an implicit source of music or permission to edit it. */
    fun music(reviewing: Uri? = null): List<MusicGrant> {
        val current = read()
        return resolver.persistedUriPermissions.mapNotNull { permission ->
            if (!permission.isReadPermission || !DocumentsContract.isTreeUri(permission.uri)) return@mapNotNull null
            val granted = READ or if (permission.isWritePermission) WRITE else 0
            val uri = permission.uri.toString()
            val active = pending?.takeIf { it.tree == uri } ?: current
            val usable = if (permission.uri == reviewing) granted else active.musicFlags(uri, granted)
            if (usable and READ == 0) null else MusicGrant(permission.uri, usable and WRITE != 0)
        }
    }

    private fun release(uri: Uri, bits: Int) {
        if (bits == 0) return
        val actual = flags(uri) and bits
        if (actual != 0) resolver.releasePersistableUriPermission(uri, actual)
    }

    suspend fun selectBackup(tree: Uri?, checkFolder: (Uri) -> Unit) = edits.withLock {
        val old = read()
        val previous = tree?.let(::flags) ?: 0
        var accepted = false
        try {
            val next = if (tree == null) BackupGrant(null) else old.replacing(tree.toString(), previous)
            if (tree != null) {
                require(treeKey(tree) != null)
                pending = next
                resolver.takePersistableUriPermission(tree, BOTH)
                check(flags(tree) == BOTH)
                checkFolder(tree)
            }
            if (old.tree != null && old.tree != next.tree) release(old.tree.toUri(), old.owned)
            save(next)
            accepted = true
        } finally {
            if (!accepted && tree != null) runCatching { release(tree, BOTH and previous.inv()) }
            pending = null
        }
    }

    suspend fun authorizeMusic(tree: Uri, requireWrite: Boolean, accept: suspend () -> Boolean): Boolean = edits.withLock {
        require(treeKey(tree) != null)
        val old = read()
        val previous = flags(tree)
        var accepted = false
        try {
            val acquired = try {
                resolver.takePersistableUriPermission(tree, BOTH)
                BOTH
            } catch (denied: SecurityException) {
                if (requireWrite) throw denied
                resolver.takePersistableUriPermission(tree, READ)
                READ
            }
            check(flags(tree) and acquired == acquired)
            if (!accept()) return@withLock false
            val updated = old.shared(tree.toString(), acquired)
            if (updated != old) save(updated)
            accepted = true
            true
        } finally {
            if (!accepted) runCatching { release(tree, BOTH and previous.inv()) }
        }
    }

    suspend fun removeMusic(tree: Uri) = edits.withLock {
        val old = read()
        if (old.tree == tree.toString()) save(old.copy(owned = flags(tree))) else release(tree, BOTH)
    }
}
