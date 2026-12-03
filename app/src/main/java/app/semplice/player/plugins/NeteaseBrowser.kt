package app.semplice.player.plugins

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class NeteaseSearchState(
    val query: String = "",
    val results: List<PluginSearchResult> = emptyList(),
    val next: Int? = null,
    val loading: Boolean = false,
    val issue: PluginIssue? = null,
    val submitted: Boolean = false,
)

internal class NeteaseBrowser(private val provider: PluginSearchProvider, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(NeteaseSearchState())
    val view = mutable.asStateFlow()
    private var job: Job? = null
    private var generation = 0L
    private var requested: Pair<String, Int>? = null

    fun search(input: String) {
        if (input.isBlank()) clear()
        else request(input.trim(), 1, false)
    }
    fun more() {
        val state = view.value
        if (!state.loading && state.next != null) request(state.query, state.next, true)
    }
    fun retry() {
        val state = view.value
        if (!state.loading) requested?.let { (query, page) -> request(query, page, page > 1) }
    }
    fun clear() {
        generation++
        job?.cancel()
        requested = null
        mutable.value = NeteaseSearchState()
    }

    private fun request(query: String, page: Int, append: Boolean) {
        val key = query to page
        if (job?.isActive == true && requested == key) return
        job?.cancel()
        val ticket = ++generation
        requested = key
        val prior = if (append) mutable.value.results else emptyList()
        val initial = NeteaseSearchState(query, prior, loading = true, submitted = true)
        mutable.value = initial
        job = scope.launch {
            val next = try {
                val result = provider.search(query, page)
                initial.copy(results = (prior + result.results).distinctBy { it.sourceId },
                    next = result.nextPage, loading = false)
            } catch (e: CancellationException) { throw e }
            catch (e: PluginFailure) { initial.copy(loading = false, issue = e.issue) }
            catch (_: Exception) { initial.copy(loading = false, issue = PluginIssue.NETWORK) }
            if (ticket == generation) mutable.value = next
        }
    }
}
