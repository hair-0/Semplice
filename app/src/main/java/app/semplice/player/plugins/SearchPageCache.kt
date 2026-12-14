package app.semplice.player.plugins

import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SearchCooldown(val untilMs: Long, val issue: PluginIssue)

internal fun historyKeyword(text: String) = text.trim().replace(Regex("""\s+"""), " ").lowercase(Locale.ROOT)

// Video links contain case-sensitive IDs even when ordinary keywords do not.
internal fun searchKey(text: String) = if (text.contains("://")) text.trim() else historyKeyword(text)

internal fun retryAfterMillis(header: String?, wallTime: Long = System.currentTimeMillis()): Long? {
    val value = header?.trim() ?: return null
    val seconds = value.toLongOrNull()
    if (seconds != null) return seconds.takeIf { it >= 0 }?.coerceAtMost(604800L)?.times(1000L)
    return runCatching {
        ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - wallTime
    }.getOrNull()?.coerceIn(0L, 604800_000L)
}

internal class SearchPageCache(private val saved: SavedSearchPages? = null,
    internal val now: () -> Long = { System.nanoTime() / 1_000_000L }) {
    constructor(clock: () -> Long) : this(null, clock)
    private data class Cached(val page: PluginSearchPage, val at: Long, val owner: String, val parent: SearchCursor?)
    @Volatile var revision = 0L
        private set
    private val recent = LinkedHashMap<Pair<String, Int>, Cached>(16, 0.75f, true)
    private val gate = Mutex()
    private val mutable = MutableStateFlow<SearchCooldown?>(null)
    val cooldown = mutable.asStateFlow()

    private fun cached(key: Pair<String, Int>, maxAge: Long, parent: SearchCursor?): PluginSearchPage? = synchronized(recent) {
        recent[key]?.takeIf { it.parent === parent && now() - it.at < maxAge }?.page
    }

    suspend fun preview(keyword: String) = saved?.read(keyword)

    suspend fun forget(keywords: Set<String>? = null) {
        val keys = keywords?.mapTo(hashSetOf(), ::searchKey)
        synchronized(recent) {
            revision++
            recent.entries.removeAll { keys == null || it.value.owner in keys || it.key.first in keys }
        }
        saved?.remove(keys)
    }

    suspend fun search(keyword: String, page: Int, owner: String = keyword, epoch: Long = revision,
        parent: SearchCursor? = null, fetch: suspend () -> PluginSearchPage): PluginSearchPage {
        val key = searchKey(keyword) to page
        cached(key, 300_000L, parent)?.let { return it }
        return gate.withLock {
            cached(key, 300_000L, parent)?.let { return@withLock it }
            try {
                mutable.value?.let {
                    val remaining = it.untilMs - now()
                    if (remaining > 0) throw PluginFailure(it.issue, retryAfterMs = remaining)
                    mutable.value = null
                }
                fetch().also {
                    synchronized(recent) {
                        if (revision == epoch) {
                            recent[key] = Cached(it, now(), searchKey(owner), parent)
                            if (recent.size > 40) recent.remove(recent.keys.first())
                        }
                    }
                    if (page == 1) saved?.write(owner, it) { revision == epoch }
                }
            } catch (e: IOException) {
                val failure = e as? PluginFailure
                if (failure?.issue == PluginIssue.VERIFY || failure?.issue == PluginIssue.LIMIT) {
                    failure.retryAfterMs?.takeIf { it > 0 }?.let { mutable.value = SearchCooldown(now() + it, failure.issue) }
                } else if (failure != null && failure.issue != PluginIssue.NETWORK) throw e
                cached(key, 86_400_000L, parent)?.takeIf { it.results.isNotEmpty() }?.let { old ->
                    old.copy(stale = true, nextPage = old.nextPage.takeIf { old.cursor == null })
                }
                    ?: (if (page == 1 && revision == epoch) preview(owner) else null) ?: throw e
            }
        }
    }
}
