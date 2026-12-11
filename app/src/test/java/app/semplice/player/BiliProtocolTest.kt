package app.semplice.player

import app.semplice.player.library.AlphabetBucket
import app.semplice.player.library.alphabetPositions
import app.semplice.player.library.alphabetSortKey
import app.semplice.player.plugins.BiliQuery
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.allowedBiliMedia
import app.semplice.player.plugins.bilibiliSearchPage
import app.semplice.player.plugins.biliArtwork
import app.semplice.player.plugins.parseBiliQuery
import app.semplice.player.plugins.parseBiliTrackKey
import app.semplice.player.plugins.readBiliAudio
import app.semplice.player.plugins.readBiliEnvelope
import app.semplice.player.plugins.readBiliSearch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BiliProtocolTest {
    private val id = "BV1r7411p7R4"

    @Test fun verificationAndSchemaChangesAreNotEmptyVideoResults() {
        val cases = listOf(
            """{"code":0,"data":{"v_voucher":"fixture"}}""" to PluginIssue.VERIFY,
            """{"code":-352}""" to PluginIssue.VERIFY,
            """{"code":-509}""" to PluginIssue.LIMIT,
            """{"code":0,"data":{}}""" to PluginIssue.PROTOCOL,
            """{"code":0,"data":{"result":[{"type":"video","id":3}]}}""" to PluginIssue.PROTOCOL,
            "<html>Unexpected page</html>" to PluginIssue.PROTOCOL,
        )
        for ((body, want) in cases) assertEquals(want, assertThrows(PluginFailure::class.java) {
            readBiliSearch(readBiliEnvelope(body), 1)
        }.issue)
        val empty = readBiliSearch(readBiliEnvelope("""{"code":0,"data":{"numPages":0,"result":[]}}"""), 1)
        assertTrue(empty.results.isEmpty())
        assertNull(empty.nextPage)
    }

    @Test fun preservesPublicVideoOrderAndBoundsArtworkAndOfficialLinks() {
        val data = readBiliEnvelope("""{"code":0,"data":{"numPages":8,"result":[
            {"type":"video","bvid":"BV1xpQKBpEW7","title":"<em>钢琴</em> &amp; 合奏","author":"乐团","duration":"175:57","pic":"//i0.hdslb.com/bfs/c.png"},
            {"type":"video","bvid":"$id","title":"News, not music","author":"QA","duration":"2:31","pic":"https://hdslb.com.evil.invalid/pic.png"},
            {"type":"video","bvid":"$id","title":"Duplicate"}
            ]}}""")
        val first = readBiliSearch(data, 1)
        assertEquals(listOf("BV1xpQKBpEW7", id), first.results.map { it.sourceId })
        assertEquals("钢琴 & 合奏", first.results.first().title)
        assertEquals(10_557_000, first.results.first().durationMs.toInt())
        assertEquals("https://i0.hdslb.com/bfs/c.png", first.results.first().artwork.toString())
        assertNull(first.results.last().artwork)
        assertNull(biliArtwork("https://me@i0.hdslb.com/p"))
        val page = bilibiliSearchPage("钢琴 & Bossa Nova")
        assertEquals("search.bilibili.com", page.host)
        assertEquals("/video", page.encodedPath)
        assertEquals("钢琴 & Bossa Nova", page.queryParameter("keyword"))
        assertEquals(2, first.nextPage)
    }

    @Test fun totalCountIsUsedWhenPaginationFieldsAreMissing() {
        val empty = readBiliSearch(readBiliEnvelope("""{"code":0,"data":{"numResults":0}}"""), 1)
        assertTrue(empty.results.isEmpty())
        val data = readBiliEnvelope("""{"code":0,"data":{"numResults":21,"result":[{"type":"video","bvid":"$id","title":"hit"}]}}""")
        assertEquals(2, readBiliSearch(data, 1).nextPage)
        assertNull(readBiliSearch(data, 2).nextPage)
    }

    @Test fun youtubePrimaryFeedIgnoresUnrelatedVideosAndCursors() {
        fun video(id: String) = """{"videoRenderer":{"videoId":"$id","title":{"runs":[{"text":"sample"}]}}}"""
        fun cursor(token: String) = """{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"$token"}}}}"""
        val main = video("eRsGyueVLvQ")
        val side = video("YE7VzlLtp-4")
        val shelf = """{"shelfRenderer":{"content":{"horizontalListRenderer":{"items":[${video("QWERTY12345")}]}}}}"""
        val feed = """[{"itemSectionRenderer":{"contents":[$main,$main,$shelf,${cursor("shelf")}]}},${cursor("page2")}]"""
        val page = Json.parseToJsonElement("""{"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":$feed}},"secondaryContents":[$side,${cursor("sidebar")}]}}}""")
        val (hits, token) = app.semplice.player.plugins.readYoutubeSearch(page)
        assertEquals(listOf("eRsGyueVLvQ", "QWERTY12345"), hits.map { it.sourceId })
        assertEquals("page2", token)
        val continuation = Json.parseToJsonElement("""{"onResponseReceivedCommands":[{"appendContinuationItemsAction":{"continuationItems":[$side]}}]}""")
        assertEquals("YE7VzlLtp-4", app.semplice.player.plugins.readYoutubeSearch(continuation).first.single().sourceId)
        assertThrows(PluginFailure::class.java) { app.semplice.player.plugins.readYoutubeSearch(Json.parseToJsonElement("{}")) }
    }

    @Test fun sharedOfficialLinksKeepVideoAndPartOrOpenAnOfficialShortLink() {
        fun share(s: String) = app.semplice.player.plugins.biliSharedLink(s)?.toString()
        assertEquals("https://www.bilibili.com/video/$id?p=3", share("【标题】 https://m.bilibili.com/video/$id?p=3&share_source=copy"))
        assertEquals("https://b23.tv/AbC1234", share("视频分享 https://b23.tv/AbC1234?from=share"))
        assertEquals("https://www.bilibili.com/video/$id", share(id))
        assertNull(share("https://b23.tv.evil.invalid/AbC1234"))
        assertNull(share("https://www.bilibili.com:8443/video/$id"))
        assertNull(share("https://fake@www.bilibili.com/video/$id"))
        assertFalse(app.semplice.player.plugins.biliOfficialNavigation("http://www.bilibili.com".toHttpUrl()))
        assertTrue(app.semplice.player.plugins.biliOfficialNavigation("https://passport.bilibili.com/".toHttpUrl()))
    }

    @Test fun canonicalLinksAreRecognizedWithoutFollowingUntrustedUrls() {
        assertEquals(BiliQuery.Keyword("钢琴"), parseBiliQuery("  钢琴 "))
        assertEquals(BiliQuery.Video(id, null), parseBiliQuery(id))
        assertEquals(BiliQuery.Video(id, 2), parseBiliQuery("https://www.bilibili.com/video/$id/?p=2"))
        for (url in listOf("https://bilibili.com.invalid/video/$id", "http://bilibili.com/video/$id",
            "https://www.bilibili.com/video/$id?p=-1", "https://b23.tv/abc", "https://www.bilibili.com@elsewhere.invalid/video/$id")) {
            assertThrows(PluginFailure::class.java) { parseBiliQuery(url) }
        }
        assertEquals("1234", parseBiliTrackKey("$id:1234")?.trackId)
        assertNull(parseBiliTrackKey("$id:0"))
    }

    @Test fun choosesBestAvailableAacAndRejectsVideoOrUnapprovedHosts() {
        val data = Json.parseToJsonElement("""{"dash":{"audio":[
            {"codecs":"mp4a.40.2","bandwidth":128000,"base_url":"https://audio.bilivideo.com/low.m4s"},
            {"codecs":"ec-3","bandwidth":500000,"baseUrl":"https://audio.bilivideo.com/dolby.m4s"},
            {"codecs":"mp4a.40.2","bandwidth":192000,"baseUrl":"https://audio.bilivideo.com.evil.invalid/x",
             "backup_url":["https://test.bilivideo.cn:4483/high.m4s"]}]}}""").jsonObject
        val audio = readBiliAudio(data, id)
        assertEquals("https://test.bilivideo.cn:4483/high.m4s", audio.urls.single().toString())
        assertFalse(allowedBiliMedia("http://audio.bilivideo.com/x".toHttpUrl()))
        assertFalse(allowedBiliMedia("https://a@audio.bilivideo.com/x".toHttpUrl()))
        assertTrue(allowedBiliMedia("https://audio.bilivideo.com/x".toHttpUrl()))
        val videoOnly = Json.parseToJsonElement("""{"durl":[{"url":"https://audio.bilivideo.com/video.mp4"}]}""").jsonObject
        assertEquals(PluginIssue.UNAVAILABLE, assertThrows(PluginFailure::class.java) {
            readBiliAudio(videoOnly, id)
        }.issue)
        val preview = Json.parseToJsonElement("""{"is_preview":1}""").jsonObject
        assertEquals(PluginIssue.RESTRICTED, assertThrows(PluginFailure::class.java) {
            readBiliAudio(preview, id)
        }.issue)
    }

    @Test fun buildsAlphabetRanksFromCountsWithoutLoadingTrackRows() {
        assertEquals('E', alphabetSortKey("Écho").first())
        assertEquals('0', alphabetSortKey("３ Kings").first())
        assertEquals('~', alphabetSortKey("• Untitled").first())
        assertEquals(mapOf("0" to 0, "A" to 2, "Z" to 13_002, "#" to 13_005),
            alphabetPositions(listOf(AlphabetBucket("0", 2), AlphabetBucket("A", 13_000),
                AlphabetBucket("Z", 3), AlphabetBucket("~", 2))))
    }
}
