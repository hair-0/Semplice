package app.semplice.player

import app.semplice.player.data.ListRank
import app.semplice.player.data.PlaylistHeader
import app.semplice.player.data.VisualStyle
import app.semplice.player.design.centerDelta
import app.semplice.player.design.Glyph
import app.semplice.player.design.SettingsPage
import app.semplice.player.design.closestSongHeight
import app.semplice.player.design.collectionSections
import app.semplice.player.design.songHeights
import app.semplice.player.design.songMetrics
import app.semplice.player.design.songPageOffset
import app.semplice.player.library.TrackOrder
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class LibraryDisplayTest {
    @Test fun separateActionsHaveDistinctIcons() {
        val settings = SettingsPage.entries.map { it.icon }
        val extra = listOf(Glyph.Language, Glyph.SongLanguage, Glyph.MediaAccess, Glyph.Launcher, Glyph.Install,
            Glyph.Import, Glyph.Restore, Glyph.ExportConfig, Glyph.Download, Glyph.DownloadManager, Glyph.Pin,
            Glyph.StarOn, Glyph.Queue, Glyph.ListView, Glyph.Grid, Glyph.Settings, Glyph.Lyrics, Glyph.Translate)
        assertEquals(settings.size + extra.size, (settings + extra).toSet().size)
        assertEquals(Glyph.entries.size, Glyph.entries.map { it.image }.toSet().size)
    }

    @Test fun oldSettingsKeepExistingDensityAndEnablePinching() {
        val previous = Json.decodeFromString<VisualStyle>("{}")
        assertTrue(previous.pinchSongRows)
        assertEquals(65, previous.songRowHeight)
        assertEquals(PlaylistHeader.SIDE, previous.playlistHeader)
        val dense = previous.copy(pinchSongRows = false, songRowHeight = 48, playlistHeader = PlaylistHeader.CENTER)
        assertEquals(dense, Json.decodeFromString<VisualStyle>(Json.encodeToString(VisualStyle.serializer(), dense)))
    }

    @Test fun pinchIsContinuousAndSnapsToTheFiveSizes() {
        assertEquals(listOf(48, 56, 65, 76, 88), songHeights)
        assertEquals(listOf(30, 34, 38, 48, 58), songHeights.map { songMetrics(it.toFloat()).cover.toInt() })
        assertEquals(listOf(85, 92, 100, 108, 116), songHeights.map { Math.round(songMetrics(it.toFloat()).font * 100) })
        assertEquals(32f, songMetrics(52f).cover, .001f)
        assertEquals(48, closestSongHeight(15f))
        assertEquals(76, closestSongHeight(78f))
        assertEquals(88, closestSongHeight(105f))
        for (i in 48..88) {
            val density = songMetrics(i.toFloat())
            assertTrue(density.height - 2 * density.inset.value >= 48)
        }
    }

    @Test fun centersRelativeToTheUnobscuredViewport() {
        assertEquals(-217.5f, centerDelta(0, 65, 640, 140), .001f)
        assertEquals(0f, centerDelta(226, 48, 640, 140), .001f)
        assertEquals(235f, centerDelta(500, 70, 600, 0), .001f)
        assertEquals(0f, centerDelta(270, 60, 600, 0), .001f)
    }

    @Test fun pageRestorationRespectsHeadersAndOnlyLiveJumpRequests() {
        assertNull(songPageOffset(0, 2, null, root = true))
        assertEquals(0, songPageOffset(1, 2, null, root = false))
        assertEquals(505, songPageOffset(507, 2, null, root = false))
        assertEquals(506, songPageOffset(507, 1, null, root = true))
        assertEquals(42, songPageOffset(507, 2, 42, root = true))
        assertEquals(0, songPageOffset(507, 2, 0, root = true))
    }

    @Test fun alphabetSkipsPinnedPrefixAndCustomSort() {
        val rows = listOf("Zero", "1", "A", "Another", "Étude", "🎵")
        val ranks = mapOf("Zero" to ListRank("test", "Zero", pinned = true))
        assertEquals(mapOf("0" to 1, "A" to 2, "E" to 4, "#" to 5),
            collectionSections(rows, ranks, TrackOrder.TITLE, { it }, { it }))
        assertTrue(collectionSections(rows, ranks, TrackOrder.CUSTOM, { it }, { it }).isEmpty())
    }
}
