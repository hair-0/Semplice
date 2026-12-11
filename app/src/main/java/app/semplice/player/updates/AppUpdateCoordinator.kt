package app.semplice.player.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.annotation.MainThread
import app.semplice.player.BuildConfig
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Process-scoped. Recover local files at startup but never check GitHub without a user action. */
internal class AppUpdateCoordinator(
    context: Context,
    private val scope: CoroutineScope,
    private val source: UpdateSource,
    directory: File = File(context.filesDir, "app-updates"),
) {
    private val log = app.semplice.player.data.LocalLog(context.applicationContext)
    private val files = UpdateFiles(directory)
    private val verifier = UpdateArchiveVerifier(context)
    private val installer = UpdateInstaller(context)
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Loading)
    val state = mutableState.asStateFlow()
    private val mutableConfirmation = MutableStateFlow<InstallConfirmation?>(null)
    val confirmation = mutableConfirmation.asStateFlow()
    private var shownSession: Int? = null
    private var fallback: StagedUpdate? = null
    private var downloadJob: Job? = null

    private val recovery = scope.launch {
        try {
            val saved = withContext(Dispatchers.IO) { files.recover(BuildConfig.VERSION_CODE.toLong()) }
            mutableState.value = if (saved == null) UpdateState.Idle else UpdateState.Ready(saved)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            mutableState.value = UpdateState.Failed(UpdateIssue.STORAGE)
        }
    }

    suspend fun checkOnStart() {
        recovery.join()
        check()
    }

    @MainThread
    fun check() {
        if (state.value is UpdateState.Loading || state.value is UpdateState.Checking ||
            state.value is UpdateState.Downloading || state.value is UpdateState.Installing
        ) return
        val ready = (state.value as? UpdateState.Ready)?.update ?: fallback
        if (ready?.sessionId != null) return
        fallback = ready
        mutableState.value = UpdateState.Checking
        scope.launch {
            try {
                val installed = InstalledVersion.parse(BuildConfig.VERSION_NAME) ?: throw UpdateFailure(UpdateIssue.BAD_RELEASE)
                val result = source.check(installed)
                log.event("updates", when (result) { ReleaseCheck.Current -> "current"; ReleaseCheck.NoRelease -> "no_release"; is ReleaseCheck.Available -> "available" })
                mutableState.value = when (result) {
                    ReleaseCheck.Current -> ready?.let { UpdateState.Ready(it) } ?: UpdateState.Current
                    ReleaseCheck.NoRelease -> ready?.let { UpdateState.Ready(it) } ?: UpdateState.NoRelease
                    is ReleaseCheck.Available -> if (ready != null && StableVersion.parse(ready.versionName)?.let { it >= result.offer.version } == true)
                        UpdateState.Ready(ready) else UpdateState.Available(result.offer)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                val issue = failure.issueOr(UpdateIssue.NETWORK)
                mutableState.value = ready?.let { UpdateState.Ready(it, issue) } ?: UpdateState.Failed(issue)
            }
        }
    }

    @MainThread
    fun download() {
        val offer = (state.value as? UpdateState.Available)?.offer ?: return
        mutableState.value = UpdateState.Downloading(offer, 0)
        downloadJob = scope.launch {
            var temporary: File? = null
            var promoted: StagedUpdate? = null
            val next = try {
                val download = withContext(Dispatchers.IO) { files.temporary(offer.size).also { temporary = it } }
                source.download(offer, download) { received ->
                    mutableState.update { current ->
                        if (current is UpdateState.Downloading && current.offer == offer) current.copy(received = received)
                        else current
                    }
                }
                val verified = withContext(Dispatchers.IO) {
                    val record = verifier.verify(download, offer.version.toString(), offer.size, offer.sha256)
                    ensureActive()
                    files.promote(download, record)
                    promoted = record
                    record
                }
                fallback = verified
                UpdateState.Ready(verified)
            } catch (_: CancellationException) {
                promoted?.let { UpdateState.Ready(it) } ?: fallback?.let { UpdateState.Ready(it, UpdateIssue.DOWNLOAD_CANCELED) } ?: UpdateState.Available(offer, UpdateIssue.DOWNLOAD_CANCELED)
            } catch (failure: Exception) {
                val issue = failure.issueOr(UpdateIssue.NETWORK)
                fallback?.let { UpdateState.Ready(it, issue) } ?: UpdateState.Available(offer, issue)
            } finally {
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) { temporary?.delete() }
                    downloadJob = null
                }
            }
            mutableState.value = next
        }
    }

    @MainThread
    fun cancelDownload() {
        if (state.value is UpdateState.Downloading) downloadJob?.cancel()
    }

    /** Returns true when the foreground UI needs to open Android's source permission settings. */
    @MainThread
    fun install(): Boolean {
        val ready = (state.value as? UpdateState.Ready)?.update ?: return false
        val allowed = runCatching { installer.allowed() }.getOrElse {
            mutableState.value = UpdateState.Ready(ready, UpdateIssue.INSTALL_BLOCKED)
            return false
        }
        if (!allowed) {
            mutableState.value = UpdateState.Ready(ready, UpdateIssue.INSTALL_PERMISSION)
            return true
        }
        mutableState.value = UpdateState.Installing(ready.copy(sessionId = null))
        scope.launch {
            var session: Int? = null
            try {
                val staged = withContext(Dispatchers.IO) {
                    verifier.verify(files.apk, ready.versionName, ready.size, ready.sha256)
                    installer.abandon(ready.sessionId)
                    val id = installer.stage(files.apk).also { session = it }
                    ready.copy(sessionId = id).also { files.record(it) }
                }
                shownSession = null
                mutableState.value = UpdateState.Installing(staged)
                withContext(Dispatchers.IO) { installer.commit(checkNotNull(staged.sessionId)) }
            } catch (failure: Exception) {
                withContext(NonCancellable + Dispatchers.IO) { runCatching { installer.abandon(session) } }
                if (failure is CancellationException) throw failure
                val issue = failure.issueOr(when (failure) {
                    is SecurityException -> UpdateIssue.INSTALL_BLOCKED
                    is IOException -> UpdateIssue.STORAGE
                    else -> UpdateIssue.INSTALL_FAILED
                })
                mutableState.value = if (issue == UpdateIssue.BAD_APK) {
                    withContext(Dispatchers.IO) { runCatching { files.discard() } }
                    UpdateState.Failed(issue)
                } else UpdateState.Ready(ready.copy(sessionId = null), issue)
            }
        }
        return false
    }

    @MainThread
    fun permissionSettingsClosed() {
        val ready = state.value as? UpdateState.Ready ?: return
        if (ready.issue == UpdateIssue.INSTALL_PERMISSION && runCatching { installer.allowed() }.getOrDefault(false)) {
            mutableState.value = ready.copy(issue = null)
        }
    }

    @MainThread
    fun permissionSettingsUnavailable() {
        val ready = state.value as? UpdateState.Ready ?: return
        mutableState.value = ready.copy(issue = UpdateIssue.INSTALL_BLOCKED)
    }

    @MainThread
    fun discardDownload() {
        val ready = (state.value as? UpdateState.Ready)?.update ?: return
        fallback = null
        mutableState.value = UpdateState.Loading
        scope.launch {
            mutableState.value = try {
                withContext(Dispatchers.IO) {
                    installer.abandon(ready.sessionId)
                    files.discard()
                }
                UpdateState.Idle
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                UpdateState.Ready(ready, UpdateIssue.STORAGE)
            }
        }
    }

    @MainThread
    fun takeConfirmation(id: Int): Intent? {
        val request = confirmation.value?.takeIf { it.sessionId == id } ?: return null
        shownSession = id
        mutableConfirmation.value = null
        return request.intent
    }

    @MainThread
    fun confirmationUnavailable(id: Int) {
        val current = state.value as? UpdateState.Installing ?: return
        if (current.update.sessionId == id) mutableState.value = UpdateState.Ready(current.update, UpdateIssue.INSTALL_BLOCKED)
    }

    internal fun onInstallerResult(id: Int, status: Int, continuation: Intent?): Job? {
        if (id < 0) return null
        return scope.launch {
            recovery.join()
            val pending = when (val current = state.value) {
                is UpdateState.Installing -> current.update
                is UpdateState.Ready -> current.update // Callback can start a recovered app process.
                else -> null
            }?.takeIf { it.sessionId == id } ?: return@launch
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && continuation != null) {
                if (shownSession != id) {
                    mutableState.value = UpdateState.Installing(pending)
                    mutableConfirmation.value = InstallConfirmation(id, continuation)
                }
            } else {
                mutableConfirmation.value = null
                mutableState.value = when (status) {
                    PackageInstaller.STATUS_SUCCESS -> {
                        withContext(Dispatchers.IO) { runCatching { files.discard() } }
                        UpdateState.Current
                    }
                    PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateState.Ready(pending, UpdateIssue.INSTALL_CANCELED)
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateState.Ready(pending, UpdateIssue.INSTALL_BLOCKED)
                    PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateState.Ready(pending, UpdateIssue.STORAGE)
                    else -> UpdateState.Ready(pending, UpdateIssue.INSTALL_FAILED)
                }
            }
        }
    }
}

private fun Exception.issueOr(other: UpdateIssue): UpdateIssue = (this as? UpdateFailure)?.issue ?: other
