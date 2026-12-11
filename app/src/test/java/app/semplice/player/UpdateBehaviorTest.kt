package app.semplice.player

import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.ai.AiProfile
import app.semplice.player.ai.AiProtocol
import app.semplice.player.ai.aiAdapter
import app.semplice.player.ai.apiEndpoint
import app.semplice.player.ai.candidateIndex
import app.semplice.player.data.ListRank
import app.semplice.player.data.ScanExclusion
import app.semplice.player.library.TrackOrder
import app.semplice.player.library.effectiveExclusions
import app.semplice.player.library.excludedPath
import app.semplice.player.library.orderItems
import app.semplice.player.playback.moveQueueGroup
import app.semplice.player.plugins.SourceBrowser
import app.semplice.player.plugins.SearchPageCache
import app.semplice.player.plugins.PluginAudio
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.PluginSearchPage
import app.semplice.player.plugins.PluginSearchProvider
import app.semplice.player.plugins.PluginSearchResult
import app.semplice.player.plugins.PluginTrack
import app.semplice.player.plugins.PluginTrackId
import app.semplice.player.plugins.retryAfterMillis
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateBehaviorTest {
    @Test fun rulesAreCaseInsensitiveButNeverSubstringMatches() {
        val saved = ScanExclusion("preset:alarms", "Alarms", false)
        val rules = effectiveExclusions(listOf(saved))
        val active = rules.filter { it.enabled }.map { it.key.removePrefix("preset:") }.toSet()
        assertEquals(4, rules.size)
        assertTrue(excludedPath("Music/notification/SomeAlarm", active))
        assertTrue(excludedPath("Music/NoTiFiCaTiOnS", active))
        assertTrue(excludedPath("Ringtones/Phone", active))
        assertFalse(excludedPath("Music/MyNotificationsMusic", active))
        assertFalse(excludedPath("Alarms", active))
    }

    @Test fun customOrderKeepsPinsAndAppendsUnrankedItems() {
        val rows = listOf("c", "b", "d", "a")
        val ranks = listOf(ListRank("test", "d", pinned = true, position = 2), ListRank("test", "c", position = 1),
            ListRank("test", "b", position = 0)).associateBy { it.itemId }
        assertEquals(listOf("d", "b", "c", "a"), orderItems(rows, ranks, TrackOrder.CUSTOM, { it }, { it }))
        assertEquals(listOf("d", "a", "b", "c"), orderItems(rows, ranks, TrackOrder.TITLE, { it }, { it }))
    }

    @Test fun groupedQueueUsesEntryIdentityAndKeepsRelativeOrder() {
        val keys = listOf("same-1", "same-2", "b", "c", "d")
        assertEquals(listOf("same-2", "same-1", "c", "b", "d"),
            moveQueueGroup(keys, setOf("c", "same-1"), "c", 1))
        assertEquals(listOf("same-1", "b", "same-2", "c", "d"),
            moveQueueGroup(keys, setOf("c"), "same-2", 1))
        assertEquals(keys, moveQueueGroup(keys, setOf("same-1"), "removed", 1))
    }

    @Test fun paceCoalescesSamePagesAndRespectsRetryHeaders() = runTest {
        val pacer = SearchPageCache({ testScheduler.currentTime })
        val first = PluginSearchPage(listOf(PluginSearchResult("BV1r7411p7R4", "Piano")), 2)
        var fetched = 0
        val ready = CompletableDeferred<Unit>()
        val a = async { pacer.search("Piano", 1) { fetched++; ready.await(); first } }
        val b = async { pacer.search(" piano ", 1) { fetched++; first } }
        runCurrent()
        assertEquals(1, fetched)
        ready.complete(Unit)
        assertEquals(first, a.await())
        assertEquals(first, b.await())
        val blocked = runCatching {
            pacer.search("Piano", 2) { throw PluginFailure(PluginIssue.LIMIT, retryAfterMs = 7000L) }
        }.exceptionOrNull() as PluginFailure
        assertEquals(0L, testScheduler.currentTime)
        assertEquals(7000L, blocked.retryAfterMs)
        assertEquals(7000L, pacer.cooldown.value?.untilMs)
        assertEquals(PluginIssue.LIMIT, (runCatching {
            pacer.search("other", 1) { error("should not call the provider") }
        }.exceptionOrNull() as PluginFailure).issue)
        advanceTimeBy(7000)
        assertEquals(first, pacer.search("other", 1) { first })
        assertEquals(7_000L, retryAfterMillis("7"))
        assertEquals(11_000L, retryAfterMillis("Thu, 01 Jan 1970 00:00:12 GMT", 1_000L))
    }

    @Test fun networkAndRateLimitsCanServeEarlierResultsWithinOneDay() = runTest {
        val cache = SearchPageCache { testScheduler.currentTime }
        val page = PluginSearchPage(listOf(PluginSearchResult("hit", "Title")), 2)
        cache.search("title", 1) { page }
        advanceTimeBy(300_001L)
        val rateLimited = cache.search("title", 1) { throw PluginFailure(PluginIssue.LIMIT, retryAfterMs = 7000) }
        assertEquals(page.copy(stale = true), rateLimited)
        assertEquals(rateLimited, cache.search("TITLE", 1) { error("source still limited") })
        advanceTimeBy(7001)
        assertEquals(rateLimited, cache.search("title", 1) { throw java.io.IOException("offline") })
        val denied = runCatching { cache.search("title", 1) { throw PluginFailure(PluginIssue.RESTRICTED) } }
        assertEquals(PluginIssue.RESTRICTED, (denied.exceptionOrNull() as PluginFailure).issue)
        advanceTimeBy(86_400_000L)
        assertTrue(runCatching { cache.search("title", 1) { throw java.io.IOException("offline") } }.isFailure)
    }

    @Test fun cachedQueriesReturnWhileAnotherKeywordIsWaitingForTheNetwork() = runTest {
        val cache = SearchPageCache { testScheduler.currentTime }
        val first = PluginSearchPage(listOf(PluginSearchResult("upper", "Upper")), null)
        val other = PluginSearchPage(listOf(PluginSearchResult("lower", "Lower")), null)
        val a = "https://youtu.be/ABCdef12345"
        val b = "https://youtu.be/abcdef12345"
        assertEquals(first, cache.search(a, 1) { first })
        val wait = CompletableDeferred<Unit>()
        val active = async { cache.search(b, 1) { wait.await(); other } }
        runCurrent()
        val hit = async { cache.search(a, 1) { error("wrong key") } }
        runCurrent()
        assertTrue(hit.isCompleted)
        assertEquals(first, hit.await())
        wait.complete(Unit)
        assertEquals(other, active.await())
    }

    @Test fun lateSearchCannotRestoreClearedResults() = runTest {
        val ready = CompletableDeferred<Unit>()
        val source = object : PluginSearchProvider {
            override val providerId = "bilibili"
            override suspend fun search(keyword: String, page: Int): PluginSearchPage = withContext(NonCancellable) {
                ready.await()
                PluginSearchPage(listOf(PluginSearchResult("BV1r7411p7R4", "Stale result")), null)
            }
            override suspend fun tracks(sourceId: String): List<PluginTrack> = error("unexpected")
            override suspend fun resolveAudio(id: PluginTrackId): PluginAudio = error("unexpected")
        }
        val browser = SourceBrowser(source, backgroundScope, SearchPageCache({ testScheduler.currentTime })) { _, _ -> }
        browser.search("one")
        runCurrent()
        assertTrue(browser.view.value.loading)
        browser.clear()
        ready.complete(Unit)
        runCurrent()
        assertFalse(browser.view.value.submitted)
        assertEquals(emptyList<PluginSearchResult>(), browser.view.value.results)
    }

    @Test fun adaptersKeepCredentialsOutOfPayloadsAndOnlyAcceptCandidateIds() {
        val openai = AiProfile(AiProtocol.OPENAI, "https://example.invalid/gateway/v1/", "test", "local-key")
        val anthropic = openai.copy(protocol = AiProtocol.ANTHROPIC, base = "https://example.invalid/v1/messages")
        val first = aiAdapter(openai.protocol).request(openai, "system", "prompt")
        val second = aiAdapter(anthropic.protocol).request(anthropic, "system", "prompt")
        assertEquals("/gateway/v1/chat/completions", first.url.encodedPath)
        assertEquals("/v1/messages", second.url.encodedPath)
        assertEquals("Bearer local-key", first.header("Authorization"))
        assertEquals("local-key", second.header("x-api-key"))
        assertNull(first.header("x-api-key"))
        assertNull(second.header("Authorization"))
        assertFalse(Buffer().also { first.body!!.writeTo(it) }.readUtf8().contains("local-key"))
        assertFalse(Buffer().also { second.body!!.writeTo(it) }.readUtf8().contains("local-key"))
        assertEquals("C2", aiAdapter(openai.protocol).parse(Json.parseToJsonElement(
            """{"choices":[{"message":{"content":"C2"}}]}""").jsonObject))
        assertEquals("NONE", aiAdapter(anthropic.protocol).parse(Json.parseToJsonElement(
            """{"content":[{"type":"text","text":"NONE"}]}""").jsonObject))
        assertEquals(1, candidateIndex(" C2 ", 3))
        assertNull(candidateIndex("NONE", 3))
        assertEquals(AiIssue.PROTOCOL, (runCatching { candidateIndex("C99", 3) }.exceptionOrNull() as AiFailure).issue)
        assertEquals(AiIssue.CONFIGURATION, (runCatching { apiEndpoint("http://example.invalid", openai.protocol) }
            .exceptionOrNull() as AiFailure).issue)
    }
}
