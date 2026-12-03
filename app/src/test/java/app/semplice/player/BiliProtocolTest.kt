package app.semplice.player

import app.semplice.player.library.AlphabetBucket
import app.semplice.player.library.alphabetPositions
import app.semplice.player.library.alphabetSortKey
import app.semplice.player.plugins.BiliQuery
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.allowedBiliMedia
import app.semplice.player.plugins.parseBiliQuery
import app.semplice.player.plugins.parseBiliTrackKey
import app.semplice.player.plugins.readBiliAudio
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
