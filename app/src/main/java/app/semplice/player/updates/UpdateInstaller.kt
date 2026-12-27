package app.semplice.player.updates

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import app.semplice.player.sempliceGraph
import java.io.File

internal const val INSTALL_RESULT = "app.semplice.player.UPDATE_INSTALL_RESULT"

internal data class InstallConfirmation(val sessionId: Int, val intent: Intent)

internal class UpdateInstaller(private val context: Context) {
    private val installer get() = context.packageManager.packageInstaller

    fun allowed(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun stage(apk: File): Int {
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output, 64 * 1024) }
                    session.fsync(output)
                }
            }
        } catch (failure: Exception) {
            runCatching { installer.abandonSession(id) }
            throw failure
        }
        return id
    }

    fun commit(id: Int) {
        // PackageInstaller fills in the status extras. The callback targets only this private receiver.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val result = PendingIntent.getBroadcast(
            context, id, Intent(context, UpdateInstallReceiver::class.java).setAction(INSTALL_RESULT), flags,
        )
        installer.openSession(id).use { it.commit(result.intentSender) }
    }

    fun owns(id: Int) = installer.getSessionInfo(id)?.appPackageName == context.packageName

    fun abandon(id: Int?) {
        if (id != null && owns(id)) installer.abandonSession(id)
    }
}

class UpdateInstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != INSTALL_RESULT) return
        val job = context.sempliceGraph.updates.onInstallerResult(
            intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1),
            intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_INTENT),
        )
        if (job != null) {
            val pending = goAsync()
            job.invokeOnCompletion { pending.finish() }
        }
    }
}
