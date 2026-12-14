package app.semplice.player

import app.semplice.player.data.AppSettings
import app.semplice.player.data.CoverPresentation
import app.semplice.player.data.DiscoverModule
import app.semplice.player.data.PlayerLayout
import app.semplice.player.data.VisualStyle
import app.semplice.player.design.stylusAngle
import app.semplice.player.design.Capability
import app.semplice.player.design.ExtensionEntry
import app.semplice.player.design.MediaSource
import app.semplice.player.design.playerSource
import app.semplice.player.design.registerExtensions
import app.semplice.player.playback.QueueSong
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class ZetaPlayerTest {
    @Test fun savedQueueCannotEnableOrImpersonateAMissingSource() {
        var calls = 0
        val source = MediaSource("bilibili", { id, part ->
            calls++
            "https://example.org/video/$id?p=$part".toHttpUrl()
        })
        fun entry(id: DiscoverModule, capabilities: Set<Capability>) =
            ExtensionEntry(id, "test", capabilities, mediaSource = source) { _, _ -> }
        val stream = entry(DiscoverModule.BILIBILI, setOf(Capability.STREAM))
        val withoutStream = entry(DiscoverModule.BILIBILI, setOf(Capability.DOWNLOAD))
        val registry = registerExtensions(listOf(stream))
        val song = QueueSong("plugin:bilibili:BV1r7411p7R4:123", "", "", "", sourcePart = 3)
        val enabled = AppSettings(bilibiliEnabled = true)
        assertNull(enabled.playerSource(song, emptyMap()))
        assertNull(enabled.playerSource(song, registerExtensions(listOf(withoutStream))))
        assertNull(enabled.copy(bilibiliEnabled = false).playerSource(song, registry))
        assertNull(enabled.playerSource(song.copy(id = "plugin:bilibili:../file:123"), registry))
        assertNull(enabled.playerSource(song.copy(id = "local:123"), registry))
        assertEquals(0, calls)
        val active = requireNotNull(enabled.playerSource(song, registry))
        assertEquals("https://example.org/video/BV1r7411p7R4?p=3", active.url)
        assertFalse(active.download)
        assertNull(active.comments)
        assertEquals(1, calls)
        assertThrows(IllegalArgumentException::class.java) {
            registerExtensions(listOf(stream, entry(DiscoverModule.YOUTUBE, setOf(Capability.STREAM))))
        }
    }

    @Test fun oldLayoutsAreDecodableAndNormalizeOnlyOnce() {
        val old = Json.decodeFromString<VisualStyle>(
            """{"playerLayout":"VINYL","coverPresentation":"STATIC","vinylSpectrum":true,"playerCoverRadius":27}"""
        )
        val migrated = old.normalizedCoverStyle()
        assertEquals(PlayerLayout.CLASSIC, migrated.playerLayout)
        assertEquals(CoverPresentation.VINYL, migrated.coverPresentation)
        assertTrue(migrated.spectrumEnabled)
        assertEquals(27, migrated.playerRadius)
        assertEquals(migrated, migrated.normalizedCoverStyle())
        assertEquals(migrated, Json.decodeFromString<VisualStyle>(Json.encodeToString(migrated)))
        val legacy = old.copy(coverPresentation = CoverPresentation.SPECTRUM).normalizedCoverStyle()
        assertTrue(legacy.vinylSpectrum && legacy.staticSpectrum)
        assertTrue(legacy.vinylCover)
        assertEquals(legacy, legacy.normalizedCoverStyle())
    }

    @Test fun threeLayoutsCanEachUseEitherPresentation() {
        assertEquals(listOf(PlayerLayout.CLASSIC, PlayerLayout.IMMERSIVE, PlayerLayout.MINIMAL), PlayerLayout.choices)
        for (layout in PlayerLayout.choices) for (vinyl in listOf(true, false)) {
            val mode = if (vinyl) CoverPresentation.VINYL else CoverPresentation.STATIC
            val style = VisualStyle(playerLayout = layout, coverPresentation = mode, staticSpectrum = true,
                vinylSpectrum = false, roundCover = false, playerRoundCover = true)
            assertEquals(style, style.normalizedCoverStyle())
            assertEquals(vinyl, style.vinylCover)
            assertEquals(!vinyl, style.spectrumEnabled)
            assertTrue(style.playerCoverIsRound)
            assertFalse(style.roundCover)
        }
    }

    @Test fun cartridgeTipStaysBetweenRunInAndLabelAndHardwareStaysOnScreen() {
        for (percent in 0..100) for (lift in 0..10) {
            val theta = Math.toRadians(stylusAngle(percent / 100f, lift / 10f).toDouble())
            fun project(x: Double, y: Double) =
                (.886 + x * cos(theta) - y * sin(theta)) to (.118 + x * sin(theta) + y * cos(theta))
            fun shell(x: Double, y: Double): Pair<Double, Double> {
                val angle = Math.toRadians(18.0)
                return project(.55262 + x * cos(angle) - y * sin(angle), -.02287 + x * sin(angle) + y * cos(angle))
            }
            val (tipX, tipY) = shell(.074, 0.0)
            if (lift == 10) assertTrue(hypot(tipX - .5, tipY - .5) in 0.295..0.49)
            val points = listOf(project(-.092, -.024), project(-.092, .024), shell(.03, -.034),
                shell(.061, -.016), shell(.061, .016), project(.446, -.055), project(.499, -.04))
            assertTrue(points.all { (x, y) -> x in 0.0025..0.9975 && y in 0.0025..0.9975 })
        }
    }
}
