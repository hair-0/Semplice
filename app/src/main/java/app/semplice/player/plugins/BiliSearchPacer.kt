package app.semplice.player.plugins

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SearchCooldown(val untilMs: Long, val issue: PluginIssue)

internal fun historyKeyword(text: String) = text.trim().replace(Regex("""\s+"""), " ").lowercase(Locale.ROOT)

internal fun retryAfterMillis(header: String?, wallTime: Long = System.currentTimeMillis()): Long? {
    val value = header?.trim() ?: return null
    val seconds = value.toLongOrNull()
    if (seconds != null) return seconds.takeIf { it >= 0 }?.coerceAtMost(604800L)?.times(1000L)
    return runCatching {
        ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - wallTime
    }.getOrNull()?.coerceIn(0L, 604800_000L)
}

internal class BiliSearchPacer(internal val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val pause: suspend (Long) -> Unit = { delay(it) }) {
    private data class Cached(val page: PluginSearchPage, val at: Long)
    private val recent = LinkedHashMap<Pair<String, Int>, Cached>()
    private val gate = Mutex()
    private var lastStart: Long? = null
    private val mutable = MutableStateFlow<SearchCooldown?>(null)
    val cooldown = mutable.asStateFlow()

    suspend fun search(keyword: String, page: Int, fetch: suspend () -> PluginSearchPage): PluginSearchPage = gate.withLock {
        val key = historyKeyword(keyword) to page
        recent[key]?.takeIf { now() - it.at < 300_000L }?.let { return@withLock it.page }
        val time = now()
        mutable.value?.let {
            if (it.untilMs > time) throw PluginFailure(it.issue, retryAfterMs = it.untilMs - time)
            mutable.value = null
        }
        lastStart?.let { started -> (1000L - (time - started)).takeIf { it > 0 }?.let { pause(it) } }
        lastStart = now()
        try {
            fetch().also {
                recent[key] = Cached(it, now())
                if (recent.size > 40) recent.keys.firstOrNull()?.let(recent::remove)
            }
        } catch (e: PluginFailure) {
            if (e.issue == PluginIssue.VERIFY || e.issue == PluginIssue.LIMIT) {
                mutable.value = SearchCooldown(now() + (e.retryAfterMs ?: 60_000L).coerceAtLeast(1000L), e.issue)
            }
            throw e
        }
    }
}
