package app.semplice.player.script

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class CatalogTransportTest {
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
