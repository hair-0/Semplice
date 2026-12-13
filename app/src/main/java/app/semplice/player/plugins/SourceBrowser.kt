package app.semplice.player.plugins

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class BiliAction { PLAY, DOWNLOAD }

internal data class SourceSearchView(
    val keyword: String = "",
    val results: List<PluginSearchResult> = emptyList(),
    val nextPage: Int? = null,
    val sourceKeyword: String = keyword,
    val videoId: String? = null,
    val parts: List<PluginTrack> = emptyList(),
    val focusedPart: Int? = null,
    val submitted: Boolean = false,
    val loading: Boolean = false,
    val issue: PluginIssue? = null,
    val stale: Boolean = false,
    val cursor: YoutubeCursor? = null,
)

internal class SourceBrowser(
    private val source: PluginSearchProvider,
    private val scope: CoroutineScope,
    private val pacer: SearchPageCache = SearchPageCache(),
    private val onAction: (PluginTrack, BiliAction) -> Unit,
) {
    private val mutableView = MutableStateFlow(SourceSearchView())
    val view = mutableView.asStateFlow()
    val cooldown = pacer.cooldown
    fun cooldownRemaining() = ((cooldown.value?.untilMs ?: pacer.now()) - pacer.now()).coerceAtLeast(0L)
    private var generation = 0L
    private var activeKeyword: Pair<String, Int>? = null
    private var job: Job? = null
    private var cachedResults: SourceSearchView? = null
    private var retry: (() -> Unit)? = null

    fun search(input: String) {
        if (input.isBlank()) { clear(); return }
        cachedResults = null
        if (source.providerId == YOUTUBE_ID) {
            searchPage(input.trim(), 1)
            return
        }
        val query = try { parseBiliQuery(input) } catch (failure: PluginFailure) {
            stopPending()
            retry = null
            mutableView.value = SourceSearchView(submitted = true, issue = failure.issue)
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
        stopPending()
        retry = null
        mutableView.value = cachedResults ?: SourceSearchView()
        cachedResults = null
        return true
    }

    fun clear() {
        stopPending()
        retry = null
        cachedResults = null
        mutableView.value = SourceSearchView()
    }

    private fun searchPage(keyword: String, page: Int) {
        val key = searchKey(keyword) to page
        if (activeKeyword == key && job?.isActive == true) return
        retry = { searchPage(keyword, page) }
        val previous = if (page == 1) SourceSearchView(keyword = keyword, submitted = true) else view.value
        val epoch = pacer.revision
        launch(previous, key) {
            val term = if (page == 1) keyword else previous.sourceKeyword
            if (page == 1) pacer.preview(keyword)?.let { cached ->
                currentCoroutineContext().ensureActive()
                if (epoch == pacer.revision) mutableView.value = previous.copy(results = cached.results, loading = true)
            }
            val cursor = previous.cursor
            val first = pacer.search(term, page, keyword, epoch, cursor) {
                if (source is YouTubeProvider && cursor != null) source.next(term, page, cursor)
                else source.search(term, page)
            }
            val alternate = if (page == 1 && first.results.isEmpty() && !keyword.contains("://")) app.semplice.player.library.otherScript(keyword) else null
            val found = if (alternate != null) pacer.search(alternate, page, keyword, epoch) { source.search(alternate, page) } else first
            previous.copy(results = (previous.results + found.results).distinctBy { it.sourceId },
                stale = previous.stale || found.stale, nextPage = found.nextPage, sourceKeyword = alternate ?: term,
                cursor = found.youtubeCursor, loading = false, issue = null)
        }
    }

    private fun video(id: String, part: Int?, action: BiliAction?, fromResults: Boolean) {
        if (fromResults) cachedResults = view.value.copy(loading = false, issue = null)
        retry = { video(id, part, action, fromResults = false) }
        val target = SourceSearchView(videoId = id, focusedPart = part, submitted = true)
        launch(target) {
            val parts = source.tracks(id)
            if (part != null && parts.none { it.part == part }) throw PluginFailure(PluginIssue.INVALID)
            currentCoroutineContext().ensureActive()
            if (action != null && parts.size == 1) onAction(parts.single(), action)
            target.copy(parts = parts, loading = false)
        }
    }

    private fun stopPending() {
        generation++
        job?.cancel()
        job = null
        activeKeyword = null
    }

    private fun launch(before: SourceSearchView, keyword: Pair<String, Int>? = null, load: suspend () -> SourceSearchView) {
        stopPending()
        val request = generation
        activeKeyword = keyword
        mutableView.value = before.copy(loading = true, issue = null)
        job = scope.launch {
            val result = try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                before.copy(loading = false, issue = (e as? PluginFailure)?.issue ?: PluginIssue.NETWORK)
            }
            if (generation == request) {
                mutableView.value = result
                activeKeyword = null
            }
        }
    }
}
