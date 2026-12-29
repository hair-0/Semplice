package app.semplice.player.script

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class CatalogTransportTest {
    @Test fun signedSearchIsBoundToThePublisherMethodAndEndpoint() {
        for ((id, method, path) in listOf(
            Triple("youtube", "GET", "www.youtube.com/results?search_query=demo"),
            Triple("youtube", "POST", "www.youtube.com/youtubei/v1/search"),
            Triple("youtube", "GET", "www.youtube.com/watch?v=QaAudio0001"),
            Triple("youtube", "POST", "www.youtube.com/youtubei/v1/player"),
            Triple("youtube", "POST", "cdn.googlevideo.com/videoplayback?rn=1"),
            Triple("youtube", "GET", "i.ytimg.com/vi/QaAudio0001/hqdefault.jpg"),
            Triple("bilibili", "GET", "api.bilibili.com/x/web-interface/search/type"),
            Triple("bilibili", "GET", "api.bilibili.com/x/player/playurl"),
            Triple("bilibili", "GET", "i0.hdslb.com/bfs/archive/test.jpg"),
            Triple("online-lyrics", "GET", "lrclib.net/api/get/123"),
            Triple("online-lyrics", "GET", "lyrics.kugou.com/download"),
            Triple("online-lyrics", "GET", "c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg"),
            Triple("online-lyrics", "GET", "raw.githubusercontent.com/amll-dev/amll-ttml-db/refs/heads/main/am-lyrics/123.ttml"),
            Triple("online-lyrics", "GET", "lrclib.net/api/search")
        )) {
            val url = "https://$path".toHttpUrl()
            assertTrue(sourceLookup(id, true, method, url))
            assertFalse(sourceLookup(id, false, method, url))
            assertFalse(sourceLookup("other", true, method, url))
            assertFalse(sourceLookup(id, true, if (method == "GET") "POST" else "GET", url))
            for (modified in listOf("http://$path", "https://$path#frag", "https://user@$path"))
                assertFalse(sourceLookup(id, true, method, modified.toHttpUrl()))
        }
        for (path in listOf("www.youtube.com/watch", "www.youtube.com:8443/results",
            "www.youtube.com/results/other", "www.youtube.com.evil.org/results", "youtu.be/results"))
            assertFalse(sourceLookup("youtube", true, "GET", "https://$path".toHttpUrl()))
        for (path in listOf("lrclib.net/api/get/user", "lyrics.kugou.com/download/other",
            "raw.githubusercontent.com/another/repo/refs/heads/main/am-lyrics/123.ttml"))
            assertFalse(sourceLookup("online-lyrics", true, "GET", "https://$path".toHttpUrl()))
    }

    @Test fun onlySignedSegmentPostsCanUseTheLongerMediaUrlLimit() {
        val prefix = "https://cdn.googlevideo.com/videoplayback?token="
        val suffix = "&rn=2047"
        val url = (prefix.padEnd(16384 - suffix.length, 'a') + suffix).toHttpUrl()
        assertTrue(sourceLookup("youtube", true, "POST", url))
        assertFalse(sourceLookup("youtube", false, "POST", url))
        assertFalse(sourceLookup("youtube", true, "GET", url))
        assertFalse(sourceLookup("other", true, "POST", url))
        assertFalse(sourceLookup("youtube", true, "POST", (url.toString() + "0").toHttpUrl()))
        assertFalse(sourceLookup("youtube", true, "POST", url.newBuilder().encodedPath("/wrong").build()))
        val player = "https://www.youtube.com/youtubei/v1/player?v=".padEnd(8193, 'a')
        assertFalse(sourceLookup("youtube", true, "POST", player.toHttpUrl()))
    }

    @Test fun mediaRoutePinsTheExactProviderAndSecureCdn() {
        val yt = "https://cdn.googlevideo.com/videoplayback?itag=140".toHttpUrl()
        val bili = "https://a.bilivideo.cn:4483/audio.m4s".toHttpUrl()
        assertTrue(publisherMedia("youtube", yt))
        assertTrue(publisherMedia("bilibili", bili))
        assertFalse(publisherMedia("bilibili", yt))
        assertFalse(publisherMedia("youtube", bili))
        assertFalse(publisherMedia("other", yt))
        for (address in listOf("https://cdn.googlevideo.com/download", "http://cdn.googlevideo.com/videoplayback",
            "https://cdn.googlevideo.com.evil.org/videoplayback", "https://cdn.googlevideo.com:8080/videoplayback"))
            assertFalse(publisherMedia("youtube", address.toHttpUrl()))
        assertFalse(publisherMedia("bilibili", "https://a.bilivideo.cn:8080/file".toHttpUrl()))
        assertFalse(publisherMedia("bilibili", "https://user@a.bilivideo.cn/file".toHttpUrl()))
    }

    @Test fun vpnAnswersAreScopedAndMixedAnswersPreferPublicAddresses() {
        val fake = InetAddress.getByName("198.18.0.31")
        val public = InetAddress.getByName("1.1.1.1")
        val local = InetAddress.getByName("10.0.0.8")
        assertFalse(publicAddress(fake))
        assertThrows(UnknownHostException::class.java) { catalogAddresses(listOf(fake), false) }
        assertThrows(UnknownHostException::class.java) { catalogAddresses(listOf(fake, local), true) }
        assertThrows(UnknownHostException::class.java) { catalogAddresses(listOf(local), true) }
        assertEquals(listOf(fake), catalogAddresses(listOf(fake), true))
        assertEquals(listOf(public), catalogAddresses(listOf(public, fake, local), false))
        assertEquals(listOf(public), catalogAddresses(listOf(public, fake, local), true))
    }

    @Test fun onlyFixedHttpsQueriesAndVettedCoverRedirects() {
        for (url in listOf("https://itunes.apple.com/search?a=1", "https://api.deezer.com/search",
            "https://musicbrainz.org/ws/2/recording?fmt=json", "https://lrclib.net/api/get/44"))
            assertTrue(catalogEndpoint(url.toHttpUrl()))
        for (url in listOf("https://itunes.apple.com/search/more", "http://itunes.apple.com/search",
            "https://api.deezer.com:9443/search", "https://127.0.0.1/search", "https://user@lrclib.net/api/search",
            "https://musicbrainz.org.invalid/ws/2/recording", "https://other.example.org/search"))
            assertFalse(catalogEndpoint(url.toHttpUrl()))
        val art = "https://coverartarchive.org/release/1/front-500".toHttpUrl()
        val redirect = "http://ia800000.us.archive.org/art.png".toHttpUrl()
        assertEquals("https://ia800000.us.archive.org/art.png", coverRedirect(art, redirect).toString())
        for (url in listOf("http://archive.org:8000/file", "https://ia.archive.org.evil.org/image",
            "http://127.0.0.1/", "https://user@archive.org/image"))
            assertThrows(IllegalArgumentException::class.java) { coverRedirect(art, url.toHttpUrl()) }
    }

    @Test fun retryIsBoundedAndHonorsBackoff() {
        assertNull(catalogRetryMillis(401, null))
        assertNull(catalogRetryMillis(429, "60"))
        assertNull(catalogRetryMillis(502, "invalid"))
        assertEquals(2000L, catalogRetryMillis(429, "2"))
        assertEquals(3000L, catalogRetryMillis(503, "Thu, 1 Jan 1970 00:00:03 GMT", 0))
        assertEquals("address", catalogError(UnknownHostException("address")))
        assertEquals("dns", catalogError(UnknownHostException("name not found")))
    }
}
