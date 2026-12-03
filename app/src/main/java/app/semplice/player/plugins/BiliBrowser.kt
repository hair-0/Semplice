package app.semplice.player.plugins

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class BiliAction { PLAY, DOWNLOAD }

internal data class BiliSearchView(
    val keyword: String = "",
    val results: List<PluginSearchResult> = emptyList(),
    val nextPage: Int? = null,
    val videoId: String? = null,
    val parts: List<PluginTrack> = emptyList(),
    val focusedPart: Int? = null,
    val submitted: Boolean = false,
    val loading: Boolean = false,
    val issue: PluginIssue? = null,
)

internal class BiliBrowser(
    private val source: PluginSearchProvider,
    private val scope: CoroutineScope,
    private val onAction: (PluginTrack, BiliAction) -> Unit,
) {
    private val mutableView = MutableStateFlow(BiliSearchView())
    val view = mutableView.asStateFlow()
    private var job: Job? = null
    private var cachedResults: BiliSearchView? = null
    private var retry: (() -> Unit)? = null

    fun search(input: String) {
        if (input.isBlank()) { clear(); return }
        cachedResults = null
        val query = try { parseBiliQuery(input) } catch (failure: PluginFailure) {
            job?.cancel()
            retry = null
            mutableView.value = BiliSearchView(submitted = true, issue = failure.issue)
            return
        }
        when (query) {
            is BiliQuery.Keyword -> searchPage(query.text, 1)
            is BiliQuery.Video -> video(query.id, query.part, null, fromResults = false)
        }
    }

    fun more() {
        val current = view.value
        if (!current.loading && current.videoId == null) {
            current.nextPage?.let { searchPage(current.keyword, it) }
        }
    }

    fun open(id: String, action: BiliAction) = video(id, null, action, fromResults = true)
    fun retry() { if (!view.value.loading) retry?.invoke() }

    fun back(): Boolean {
        if (view.value.videoId == null) return false
        job?.cancel()
        retry = null
        mutableView.value = cachedResults ?: BiliSearchView()
        cachedResults = null
        return true
    }

    fun clear() {
        job?.cancel()
        retry = null
        cachedResults = null
        mutableView.value = BiliSearchView()
    }

    private fun searchPage(keyword: String, page: Int) {
        retry = { searchPage(keyword, page) }
        val previous = if (page == 1) BiliSearchView(keyword = keyword, submitted = true) else view.value
        launch(previous) {
            val found = source.search(keyword, page)
            previous.copy(results = (previous.results + found.results).distinctBy { it.sourceId },
                nextPage = found.nextPage, loading = false, issue = null)
        }
    }

    private fun video(id: String, part: Int?, action: BiliAction?, fromResults: Boolean) {
        if (fromResults) cachedResults = view.value.copy(loading = false, issue = null)
        retry = { video(id, part, action, fromResults = false) }
        val target = BiliSearchView(videoId = id, focusedPart = part, submitted = true)
        launch(target) {
            val parts = source.tracks(id)
            if (part != null && parts.none { it.part == part }) throw PluginFailure(PluginIssue.INVALID)
            if (action != null && parts.size == 1) onAction(parts.single(), action)
            target.copy(parts = parts, loading = false)
        }
    }

    private fun launch(before: BiliSearchView, load: suspend () -> BiliSearchView) {
        job?.cancel()
        mutableView.value = before.copy(loading = true, issue = null)
        job = scope.launch {
            mutableView.value = try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                before.copy(loading = false, issue = (e as? PluginFailure)?.issue ?: PluginIssue.NETWORK)
            }
        }
    }
}
