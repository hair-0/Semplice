package app.semplice.player.script

import android.net.Uri
import java.io.FileNotFoundException
import java.net.UnknownHostException
import java.util.zip.ZipException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal val PLUGIN_FILE_TYPES = setOf(
    "application/zip", "application/x-zip", "application/x-zip-compressed",
    "application/javascript", "application/x-javascript", "text/javascript",
)

internal enum class ImportStep { CHOOSE, LINK, RESTORE, HELP, BATCH, REVIEW, COMPLETE }
/** Only lives while another package is being reviewed. No grant or preview is carried over. */
internal class IncomingFiles(val files: List<Uri>, val inferType: Boolean)

internal data class FileProgress(val number: Int, val total: Int)
internal data class ImportState(
    val step: ImportStep = ImportStep.CHOOSE,
    val url: String = "",
    val browser: String? = null,
    val issue: String? = null,
    val busy: Boolean = false,
    val checking: FileProgress? = null,
    val preview: PackagePreview? = null,
    val grants: Set<String> = emptySet(),
    val duplicate: Boolean = false,
    val previous: InstalledPlugin? = null,
    val queue: List<ImportItem> = emptyList(),
    val reviewing: Int? = null,
)

internal data class ImportLink(val download: String?, val browser: String?)

// Accept a repository or release page as guidance, never as executable code.
// The browser is responsible for signing in. No tokens are collected by the app.
internal fun importLink(raw: String): ImportLink {
    require(raw.length <= 4096 && raw.trim().none { it.isISOControl() }) { "https" }
    val value = raw.trim()
    val githubClone = Regex("""git@github\.com:([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)""").matchEntire(value)
    val normalized = githubClone?.let { "https://github.com/" + it.groupValues[1] } ?: value
    val url = requireNotNull(normalized.toHttpUrlOrNull()) { "https" }
    require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
        url.queryParameterNames.none { it.lowercase() in setOf("access_token", "token", "auth", "authorization") }) { "https" }
    if (url.host != "github.com") return ImportLink(url.toString(), null)
    val parts = url.pathSegments
    require(url.port == 443 && parts.size >= 2 && parts.take(2).all { it.matches(Regex("[A-Za-z0-9_.-]+")) }) { "github" }
    val repo = parts[1].removeSuffix(".git")
    require(repo.isNotEmpty() && repo != "." && repo != "..") { "github" }
    val releases = "https://github.com/" + parts[0] + "/" + repo + "/releases"
    val direct = when (parts.getOrNull(2)) {
        "releases" -> parts.size >= 6 && (parts[3] == "download" ||
            parts[3] == "latest" && parts[4] == "download")
        "raw" -> parts.size >= 5
        else -> false
    } && parts.last().isNotBlank()
    val page = if (parts.getOrNull(2) == "releases" && parts.getOrNull(3) == "tag")
        url.newBuilder().query(null).build().toString() else releases
    return ImportLink(if (direct) url.toString() else null, page)
}

internal fun importFailure(e: Exception, ioIssue: String = "network"): String = when (e) {
    is SecurityException, is FileNotFoundException -> if (ioIssue == "install") "install" else "uri"
    is DocumentReadTimeout -> "slow_file"
    is ZipException -> "damaged"
    is UnknownHostException -> if (e.message == "address") "address" else "network"
    is java.io.IOException -> when (e.message) {
        "http_401", "http_403", "http_404" -> "access"
        else -> ioIssue
    }
    else -> e.message?.takeIf { it in setOf("uri", "signature", "changed", "conflict", "version", "domain",
        "retired", "address", "api", "webpage", "source_zip", "size", "header", "github", "https", "installed", "limit", "count") } ?: "damaged"
}

/** An import survives rotation and the system document picker. Keep links and bytes only in memory. */
internal class PluginImport(
    private val store: PackageStore,
    private val scope: CoroutineScope,
    private val validate: suspend (String) -> Unit,
) {
    private val mutable = MutableStateFlow<ImportState?>(null)
    val state = mutable.asStateFlow()
    private val waiting = MutableStateFlow<IncomingFiles?>(null)
    val incoming = waiting.asStateFlow()
    private var job: Job? = null

    fun show(step: ImportStep = ImportStep.CHOOSE) {
        if (mutable.value?.busy != true) mutable.value = ImportState(step)
    }
    fun close() {
        if (mutable.value?.let { it.busy && it.step == ImportStep.REVIEW } == true) return
        job?.cancel()
        waiting.value = null
        mutable.value = null
    }
    fun fail(code: String) {
        if (mutable.value?.busy != true) mutable.value = (mutable.value ?: ImportState()).copy(issue = code)
    }
    fun link(value: String) {
        if (mutable.value?.busy != true) mutable.value = ImportState(ImportStep.LINK,
            url = value.take(4097), issue = if (value.length > 4096) "https" else null)
    }
    fun selectGrants(permissions: Set<String>) {
        val state = mutable.value ?: return
        val manifest = state.preview?.manifest ?: return
        if (state.step == ImportStep.REVIEW && !state.busy && manifest.permissions.containsAll(permissions)) {
            mutable.compareAndSet(state, state.copy(grants = permissions.toSet()))
        }
    }

    fun toggle(permission: String) {
        val state = mutable.value ?: return
        if (!state.busy && permission in state.preview?.manifest?.permissions.orEmpty()) {
            mutable.value = state.copy(grants = if (permission in state.grants)
                state.grants - permission else state.grants + permission)
        }
    }

    private fun perform(
        ioIssue: String = "uri",
        block: suspend (ImportState, (FileProgress) -> Unit) -> ImportState,
    ) {
        val start = mutable.value ?: return
        if (start.busy || waiting.value != null) return
        var working = start.copy(busy = true, issue = null)
        mutable.value = working
        job = scope.launch {
            val result = try {
                block(start) { progress ->
                    val next = working.copy(checking = progress)
                    if (mutable.compareAndSet(working, next)) working = next
                }
            } catch (e: CancellationException) {
                // An isolated validator can time out while the import screen is still active.
                currentCoroutineContext().ensureActive()
                start.copy(issue = "interrupted")
            } catch (e: Exception) {
                start.copy(issue = importFailure(e, ioIssue))
            }
            currentCoroutineContext().ensureActive()
            mutable.compareAndSet(working, result)
        }
    }

    private fun review(pkg: PackagePreview): ImportState {
        val existing = store.installed.value.firstOrNull { it.manifest.id == pkg.manifest.id }
        val same = existing?.digest == pkg.digest
        return ImportState(if (same) ImportStep.COMPLETE else ImportStep.REVIEW, preview = pkg,
            grants = if (existing == null || existing.pendingReview) pkg.manifest.permissions.toSet()
                else inheritedGrants(existing, pkg), duplicate = same, previous = existing)
    }

    fun receive(uris: List<Uri>, inferType: Boolean = false) {
        val current = mutable.value
        if (current != null && (current.busy || current.step == ImportStep.REVIEW ||
                current.step == ImportStep.BATCH || current.url.isNotBlank() || waiting.value != null)) {
            // A second share must never silently replace a review or its permission choices.
            waiting.value = IncomingFiles(uris.take(MAX_IMPORT_FILES + 1), inferType)
        } else {
            waiting.value = null
            openMany(uris, inferType)
        }
    }

    fun resolve(offer: IncomingFiles, accept: Boolean) {
        if (accept && mutable.value?.let { it.step == ImportStep.REVIEW && it.busy } == true) return
        if (!waiting.compareAndSet(offer, null) || !accept || offer.files.size !in 1..MAX_IMPORT_FILES) return
        // Stay in the import flow. A transient null would signal that the sheet has
        // closed and allow deferred work (e.g. binding the playback service) to start.
        job?.cancel()
        mutable.value = ImportState()
        openMany(offer.files, offer.inferType)
    }

    fun openMany(uris: List<Uri>, inferType: Boolean = false) {
        if (mutable.value?.busy == true) return
        if (uris.size > MAX_IMPORT_FILES) {
            mutable.value = ImportState(issue = "limit")
            return
        }
        val files = uris.distinct()
        if (files.size <= 1) return open(files.singleOrNull(), inferType)
        show(ImportStep.BATCH)
        perform { _, progress ->
            val labels = Array(files.size) { "" }
            val rows = inspectPackages(files.size) { i ->
                progress(FileProgress(i + 1, files.size))
                labels[i] = store.displayName(files[i])
                store.preview(files[i], inferType)
            }
            ImportState(ImportStep.BATCH, queue = rows.mapIndexed { i, row -> row.copy(fileName = labels[i]) })
        }
    }

    fun inspect(number: Int) {
        val start = mutable.value ?: return
        if (start.busy || start.step != ImportStep.BATCH) return
        val item = start.queue.firstOrNull { it.number == number } ?: return
        val pkg = item.preview ?: return
        val next = review(pkg)
        if (item.problem(next.previous) == null)
            mutable.value = next.copy(queue = start.queue, reviewing = number)
    }

    fun back() {
        val s = mutable.value ?: return
        when {
            s.busy || s.step in setOf(ImportStep.CHOOSE, ImportStep.COMPLETE, ImportStep.BATCH) -> close()
            s.reviewing != null -> mutable.value = ImportState(ImportStep.BATCH, queue = s.queue)
            else -> show()
        }
    }

    fun open(uri: Uri?, inferType: Boolean = false) {
        if (mutable.value?.busy == true) return
        // A failed share must never leave the previous file ready to install.
        if (uri == null) {
            mutable.value = ImportState(issue = "uri")
            return
        }
        show()
        perform { _, _ -> review(store.preview(uri, inferType)) }
    }
    fun restore(id: String) = perform("install") { _, _ -> review(store.previewBundled(id)) }
    fun fetch() = perform("network") { state, _ ->
        val target = importLink(state.url)
        if (target.download == null) state.copy(browser = target.browser, issue = "github")
        else try { review(store.preview(target.download)) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            state.copy(browser = target.browser, issue = importFailure(e))
        }
    }
    fun confirm() = perform("install") { state, _ ->
        val pkg = requireNotNull(state.preview)
        require(state.step == ImportStep.REVIEW)
        store.installReviewed(pkg, state.grants, state.previous, validate)
        if (state.reviewing == null) state.copy(step = ImportStep.COMPLETE, issue = null)
        else ImportState(ImportStep.BATCH, queue = state.queue.map {
            if (it.number == state.reviewing) it.copy(preview = null, installed = true) else it
        })
    }
}
