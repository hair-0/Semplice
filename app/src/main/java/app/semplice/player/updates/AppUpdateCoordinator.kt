package app.semplice.player.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.core.content.edit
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

internal fun updateSnoozed(version: String, dismissed: String?, time: Long, now: Long) =
    version == dismissed && now >= time && now - time < 86_400_000L

/** Process-scoped recovery, opt-in startup checks and explicit user downloads. */
internal class AppUpdateCoordinator(
    context: Context,
    private val scope: CoroutineScope,
    private val source: UpdateSource,
    directory: File = File(context.filesDir, "app-updates"),
    private val reminder: android.content.SharedPreferences =
        context.applicationContext.getSharedPreferences("update-checks", Context.MODE_PRIVATE),
) {
    private val log = app.semplice.player.data.LocalLog(context.applicationContext)
    private val files = UpdateFiles(directory)
    private val partial = PartialDownload(directory)
    private var cancelRequested = false
    private val verifier = UpdateArchiveVerifier(context)
    private val installer = UpdateInstaller(context)
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Loading)
    val state = mutableState.asStateFlow()
    private val mutablePrompt = MutableStateFlow<UpdateOffer?>(null)
    val prompt = mutablePrompt.asStateFlow()
    private var startupChecked = false
    private var startupGeneration = 0
    private val mutableConfirmation = MutableStateFlow<InstallConfirmation?>(null)
    val confirmation = mutableConfirmation.asStateFlow()
    private var shownSession: Int? = null
    private var fallback: StagedUpdate? = null
    private var downloadJob: Job? = null

    private val recovery = scope.launch {
        try {
            val saved = withContext(Dispatchers.IO) {
                val record = files.recover(BuildConfig.VERSION_CODE.toLong())
                val session = record?.sessionId
                // Android may have finished or removed the session while our process was dead.
                // Retain the verified package, but don't suppress future checks indefinitely.
                if (session != null && !installer.owns(session))
                    record.copy(sessionId = null).also { files.record(it) }
                else record
            }
            val paused = withContext(Dispatchers.IO) { partial.restore(BuildConfig.VERSION_NAME) }
            if (saved != null && paused != null) fallback = saved
            mutableState.value = if (saved?.sessionId == null && paused != null) paused
                else saved?.let { UpdateState.Ready(it) } ?: UpdateState.Idle
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            mutableState.value = UpdateState.Failed(UpdateIssue.STORAGE)
        }
    }

    @MainThread
    suspend fun checkOnStart(force: Boolean = false) {
        val generation = startupGeneration
        recovery.join()
        if (generation != startupGeneration || (startupChecked && !force)) return
        startCheck(automatic = true)
    }

    @MainThread
    fun disableStartup() {
        startupGeneration++
        startupChecked = false
        mutablePrompt.value = null
    }

    @MainThread
    fun dismissPrompt(later: Boolean = false) {
        val offer = mutablePrompt.value ?: return
        if (later) reminder.edit {
            putString("version", offer.version.toString())
            putLong("dismissed", System.currentTimeMillis())
        }
        mutablePrompt.value = null
    }

    @MainThread
    fun check() = startCheck(automatic = false)

    private fun startCheck(automatic: Boolean) {
        if (state.value is UpdateState.Loading || state.value is UpdateState.Checking ||
            state.value is UpdateState.Downloading || state.value is UpdateState.Installing
        ) return
        val paused = (state.value as? UpdateState.Available)?.takeIf { it.partial > 0 }
        if (automatic && paused != null) return
        val ready = (state.value as? UpdateState.Ready)?.update ?: fallback
        if (ready?.sessionId != null) return
        fallback = ready
        val generation = startupGeneration
        if (automatic) startupChecked = true
        mutablePrompt.value = null
        mutableState.value = UpdateState.Checking
        scope.launch {
            try {
                val installed = InstalledVersion.parse(BuildConfig.VERSION_NAME) ?: throw UpdateFailure(UpdateIssue.BAD_RELEASE)
                val result = source.check(installed)
                log.event("updates", when (result) { ReleaseCheck.Current -> "current"; ReleaseCheck.NoRelease -> "no_release"; is ReleaseCheck.Available -> "available" })
                val next = when (result) {
                    ReleaseCheck.Current -> ready?.let { UpdateState.Ready(it) } ?: UpdateState.Current
                    ReleaseCheck.NoRelease -> ready?.let { UpdateState.Ready(it) } ?: UpdateState.NoRelease
                    is ReleaseCheck.Available -> result.offer.reconcile(ready, paused)
                }
                if (paused != null && ((next as? UpdateState.Available)?.partial ?: 0) == 0L)
                    withContext(Dispatchers.IO) { partial.clean() }
                mutableState.value = next
                if (automatic && generation == startupGeneration && next is UpdateState.Available &&
                    !updateSnoozed(next.offer.version.toString(), reminder.getString("version", null),
                        reminder.getLong("dismissed", 0), System.currentTimeMillis())) {
                    mutablePrompt.value = next.offer
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                val issue = failure.issueOr(UpdateIssue.NETWORK)
                if (automatic) startupChecked = false
                mutableState.value = paused?.copy(issue = issue) ?: ready?.let { UpdateState.Ready(it, issue) } ?: UpdateState.Failed(issue)
                log.event("updates", "check_" + issue.name.lowercase())
            }
        }
    }

    @MainThread
    fun download() {
        val available = state.value as? UpdateState.Available ?: return
        val offer = available.offer
        cancelRequested = false
        mutablePrompt.value = null
        mutableState.value = UpdateState.Downloading(offer, available.partial)
        downloadJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            var temporary: File? = null
            var promoted: StagedUpdate? = null
            var issue: UpdateIssue? = null
            try {
                val download = withContext(Dispatchers.IO) {
                    partial.prepare(offer).also { temporary = it }
                }
                val meter = UpdateTransferMeter(offer.size)
                source.download(offer, download) { received ->
                    val estimate = meter.sample(received, SystemClock.elapsedRealtime())
                    mutableState.update { current ->
                        if (current is UpdateState.Downloading && current.offer == offer)
                            current.copy(received = received, estimate = estimate)
                        else current
                    }
                }
                withContext(Dispatchers.IO) {
                    val record = verifier.verify(download, offer.version.toString(), offer.size, offer.sha256)
                        .copy(notes = offer.notes)
                    ensureActive()
                    files.promote(download, record)
                    promoted = record
                }
            } catch (_: CancellationException) {
                if (cancelRequested) issue = UpdateIssue.DOWNLOAD_CANCELED
            } catch (failure: Exception) {
                issue = failure.issueOr(if (temporary == null) UpdateIssue.STORAGE else UpdateIssue.NETWORK)
            } finally {
                // Returning directly from an IO context to a cancelled dispatcher drops the
                // result. Keep both the cleanup and the final UI transition non-cancellable.
                withContext(NonCancellable) {
                    val count = try {
                        val bytes = withContext(Dispatchers.IO) {
                            temporary?.length() ?: if (available.partial > 0) partial.retained(offer) else 0L
                        }
                        if (promoted != null || bytes <= 0 || cancelRequested ||
                            issue in setOf(UpdateIssue.BAD_APK, UpdateIssue.BAD_RELEASE)) {
                            withContext(Dispatchers.IO) { partial.clean() }
                            0L
                        } else bytes
                    } catch (_: Exception) {
                        issue = UpdateIssue.STORAGE
                        0L
                    }
                    if (cancelRequested && promoted == null && issue != UpdateIssue.STORAGE)
                        issue = UpdateIssue.DOWNLOAD_CANCELED
                    downloadJob = null
                    mutableState.value = promoted?.let { fallback = it; UpdateState.Ready(it) }
                        ?: if (count > 0L) UpdateState.Available(offer, issue, count)
                        else fallback?.let { UpdateState.Ready(it, issue) } ?: UpdateState.Available(offer, issue)
                    issue?.takeUnless { it == UpdateIssue.DOWNLOAD_CANCELED }?.let {
                        log.event("updates", "download_" + it.name.lowercase())
                    }
                }
            }
        }
    }

    @MainThread
    fun pauseDownload() {
        if (state.value is UpdateState.Downloading) downloadJob?.cancel()
    }

    @MainThread
    fun cancelDownload() {
        val current = state.value
        if (current is UpdateState.Downloading) {
            cancelRequested = true
            downloadJob?.cancel()
        } else if (current is UpdateState.Available && current.partial > 0) {
            mutableState.value = UpdateState.Loading
            scope.launch {
                mutableState.value = try {
                    withContext(Dispatchers.IO) { partial.clean() }
                    fallback?.let { UpdateState.Ready(it) }
                        ?: UpdateState.Available(current.offer, UpdateIssue.DOWNLOAD_CANCELED)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    current.copy(issue = UpdateIssue.STORAGE)
                }
            }
        }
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
                if (issue == UpdateIssue.BAD_APK) {
                    fallback = null
                    withContext(Dispatchers.IO) { runCatching { files.discard() } }
                    mutableState.value = UpdateState.Failed(issue)
                } else finishAttempt(ready, issue)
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
        if (current.update.sessionId == id) onInstallerResult(id, PackageInstaller.STATUS_FAILURE_BLOCKED, null)
    }

    private suspend fun finishAttempt(staged: StagedUpdate, issue: UpdateIssue) {
        val ready = staged.copy(sessionId = null)
        // Invalidate the old callback before suspending. A canceled installer must not
        // keep "Check for updates" disabled after returning to the app or restarting it.
        mutableConfirmation.value = null
        shownSession = null
        mutableState.value = UpdateState.Installing(ready)
        withContext(Dispatchers.IO) {
            runCatching { installer.abandon(staged.sessionId) }
            runCatching { files.record(ready) }
        }
        fallback = ready
        mutableState.value = UpdateState.Ready(ready, issue)
        if (issue != UpdateIssue.INSTALL_CANCELED) log.event("updates", issue.name.lowercase())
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
                if (status == PackageInstaller.STATUS_SUCCESS) {
                    fallback = null
                    mutableState.value = UpdateState.Loading
                    withContext(Dispatchers.IO) { runCatching { files.discard() } }
                    mutableState.value = UpdateState.Current
                } else finishAttempt(pending, when (status) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateIssue.INSTALL_CANCELED
                    PackageInstaller.STATUS_FAILURE_BLOCKED -> UpdateIssue.INSTALL_BLOCKED
                    PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateIssue.STORAGE
                    else -> UpdateIssue.INSTALL_FAILED
                })
            }
        }
    }
}

private fun Exception.issueOr(other: UpdateIssue): UpdateIssue = (this as? UpdateFailure)?.issue ?: other
