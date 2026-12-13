package app.semplice.player

import androidx.compose.ui.text.font.FontFamily
import app.semplice.player.data.*
import app.semplice.player.design.styledScripts
import app.semplice.player.library.LibraryCategory
import app.semplice.player.playback.parseLyrics
import app.semplice.player.plugins.DirectLyrics
import app.semplice.player.plugins.LyricsRateLimit
import app.semplice.player.plugins.LyricSource
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class DiscoverAndAppearanceTest {
    @Test fun newAndOlderSettingsDefaultToListsAndRetainExplicitGridChoices() {
        for (style in listOf(AppSettings().visual,
            Json.decodeFromString<VisualStyle>("""{"coverRadius":8}"""))) {
            assertTrue(style.inlineShortcuts)
            assertTrue(style.gridLibrary.isEmpty())
        }
        val chosen = Json.decodeFromString<VisualStyle>("""{"inlineShortcuts":true,"gridLibrary":["ALBUMS"]}""")
        assertTrue(chosen.inlineShortcuts)
        assertEquals(setOf("ALBUMS"), chosen.gridLibrary)
        assertEquals(chosen, Json.decodeFromString<VisualStyle>(Json.encodeToString(chosen)))
    }

    @Test fun oldPresetsAndIndividualCardsKeepTheirInheritedValues() {
        val legacy = Json.decodeFromString<ThemeAppearance>("""{"glass":false,"theme":"SYSTEM","dayTheme":"LIGHT","nightTheme":"DARK","accent":"BLUE","corners":"SMALL"}""")
        assertFalse(legacy.visual.inlineShortcuts)
        assertTrue(legacy.visual.gridLibrary.isEmpty())
        assertEquals("script", legacy.visual.numbers)
        assertEquals(8, legacy.visual.card(null, legacy.corners.radius, 70).radius)
        assertEquals(LibraryCategory.PLAYLISTS, AppSettings().defaultLibrary)
        val style = VisualStyle(cards = CardTuning(18, 65, SurfaceMaterial.FROSTED),
            history = CardTuning(opacity = 35), downloads = CardTuning(material = SurfaceMaterial.LIQUID))
        assertEquals(CardTuning(18, 35, SurfaceMaterial.FROSTED), style.card(HomeCard.HISTORY, 8, 100))
        assertEquals(CardTuning(18, 65, SurfaceMaterial.LIQUID), style.card(HomeCard.DOWNLOADS, 8, 100))
        assertEquals(style, Json.decodeFromString<VisualStyle>(Json.encodeToString(style)))
        assertEquals(listOf(DiscoverModule.AI, DiscoverModule.BILIBILI, DiscoverModule.LYRICS, DiscoverModule.YOUTUBE, DiscoverModule.BATCH, DiscoverModule.STATS, DiscoverModule.INFO, DiscoverModule.AI_STATS),
            restoredOrder("AI,unknown,AI", DiscoverModule.entries))
    }

    @Test fun mixedFontsPreserveSupplementaryCharactersAndLatinPositions() {
        val text = "Aria 夜曲，𠀀 09"
        val styled = styledScripts(text, FontFamily.Serif)
        assertEquals(text, styled.text)
        assertEquals(listOf("夜曲，𠀀"), styled.spanStyles.map { text.substring(it.start, it.end) })
    }

    private fun lookup(reply: (Request, Response.Builder) -> Response.Builder): DirectLyrics =
        DirectLyrics(OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            reply(req, Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")).build()
        }.build())

    @Test fun lrclibOffersUntimedAndTimedVersionsSeparately() = runTest {
        val client = lookup { request, response ->
            assertEquals("A & B", request.url.queryParameter("track_name"))
            assertTrue(request.header("User-Agent")!!.contains("Semplice/"))
            response.body("""[{"id":9,"trackName":"A & B","artistName":"Artist","plainLyrics":"one\ntwo","syncedLyrics":"[00:01]one\n[00:02]two"}]""".toResponseBody())
        }
        val result = client.search(LyricSource.LRCLIB, "A & B", "Artist", 4000).single()
        val versions = client.read(result)
        assertEquals(listOf(null, null), parseLyrics(versions.plain).map { it.timeMs })
        assertEquals(listOf(1000L, 2000L), parseLyrics(versions.timed).map { it.timeMs })
    }

    @Test fun sameTitleByAnotherArtistAlwaysRequiresReviewInAWorkflow() = runTest {
        val client = lookup { _, response ->
            response.body("""[{"id":9,"trackName":"Orbit","artistName":"Different artist","syncedLyrics":"[00:01]one"}]""".toResponseBody())
        }
        assertFalse(requireNotNull(client.bestMatch("Orbit", "Artist", 4000, listOf(LyricSource.LRCLIB))).verified)
        assertTrue(requireNotNull(client.bestMatch("Orbit", "Different artist", 4000, listOf(LyricSource.LRCLIB))).verified)
    }

    @Test fun kugouDownloadsOnlyTheChosenMatchAndRespectsRetryAfter() = runTest {
        val calls = AtomicInteger()
        val encoded = Base64.getEncoder().encodeToString("[00:04]Example".encodeToByteArray())
        val client = lookup { req, response ->
            calls.incrementAndGet()
            when (req.url.encodedPath) {
                "/download" -> {
                    assertEquals("123", req.url.queryParameter("id"))
                    assertEquals("fixture", req.url.queryParameter("accesskey"))
                    response.body("""{"content":"$encoded"}""".toResponseBody())
                }
                else -> if (req.url.queryParameter("keyword") == "limited")
                    response.code(429).header("Retry-After", "60").body("".toResponseBody())
                else response.body("""{"candidates":[{"id":123,"song":"Example","singer":"Singer","accesskey":"fixture"}]}""".toResponseBody())
            }
        }
        val match = client.search(LyricSource.KUGOU, "Example", "Singer", 9000).single()
        assertEquals(1, calls.get())
        assertEquals("Example", client.read(match).plain)
        repeat(2) {
            assertTrue(runCatching { client.search(LyricSource.KUGOU, "limited", "", 0) }.exceptionOrNull() is LyricsRateLimit)
        }
        assertEquals(3, calls.get())
    }
}
