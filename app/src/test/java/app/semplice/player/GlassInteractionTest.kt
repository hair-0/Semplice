package app.semplice.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import app.semplice.player.data.AccentMode
import app.semplice.player.data.GlassQuality
import app.semplice.player.data.VisualStyle
import app.semplice.player.design.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class GlassInteractionTest {
    @Test fun whiteLabelsHaveContrastOnThemeAndArtworkAccentsWithoutRetintingDarkFills() {
        val accents = buildList {
            for (mode in AccentMode.entries) for (dark in listOf(false, true)) add(fixedAccent(mode, dark))
            for (red in 0..4) for (green in 0..4) for (blue in 0..4)
                add(Color(red / 4f, green / 4f, blue / 4f))
            add(Color(0x66FFF9CD))
        }
        for (accent in accents) {
            val fill = selectedPillFill(accent)
            assertEquals(1f, fill.alpha, 0f)
            assertTrue("Unreadable fill for $accent", contrastRatio(fill.luminance(), 1f) >= 4.5f)
            assertEquals(fill, selectedPillFill(fill))
            if (contrastRatio(accent.luminance(), 1f) >= 4.5f) assertEquals(accent.copy(alpha = 1f), fill)
            else assertTrue("Over-darkened $accent", fill.luminance() > .17f)
        }
    }

    @Test fun shortAlphabetRailsNeverRepeatLabelsOrSkipADragTarget() {
        val labels = listOf("0") + ('A'..'Z').map(Char::toString) + "#"
        for (n in 2..labels.size) for (highlight in labels + "unknown") {
            val sections = railSections(n, highlight)
            assertEquals(n, sections.size)
            assertTrue(sections.zipWithNext().all { (a, b) -> a < b })
            assertEquals(0, sections.first())
            assertEquals(labels.lastIndex, sections.last())
            if (n >= 3 && highlight in labels) assertTrue(labels.indexOf(highlight) in sections)
            if (n >= 5) assertTrue(1 in sections && 26 in sections)
            sections.forEachIndexed { slot, letter ->
                val y = (slot + .5f) / n
                assertEquals(letter, railSectionAt(sections, y, dragging = false))
                assertEquals(letter, railSectionAt(sections, y, dragging = true))
            }
            val drag = (-1..601).map { railSectionAt(sections, it / 600f, dragging = true) }
            assertEquals(labels.indices.toList(), drag.distinct())
            assertTrue(drag.zipWithNext().all { (a, b) -> a <= b })
        }
    }

    @Test fun smallScreensWrapEveryTabAndStrongTicksFollowSpeedInBothDirections() {
        assertEquals(listOf(0..3), tabRows(listOf(54, 54, 54, 54), 216))
        assertEquals(listOf(0..1, 2..3), tabRows(listOf(54, 54, 54, 54), 170))
        assertEquals(listOf(0..0, 1..1), tabRows(listOf(300, 400), 160))
        for (width in 1..520) {
            val labels = listOf(90, 75, 56, 72, 130, 65, 97, 48)
            val rows = tabRows(labels, width)
            assertEquals(labels.indices.toList(), rows.flatMap { it.toList() })
            assertTrue(rows.all { row -> row.count() == 1 || row.sumOf { labels[it] } <= width })
        }
        val steps = (0..10).map { tabAmplitude(it / 10f) }
        assertTrue(steps.zipWithNext().all { it.first < it.second })
        assertEquals(steps.last(), tabAmplitude(-1f))
        assertEquals(steps.first(), tabAmplitude(Float.NaN))
    }

    @Test fun oldProgressStylesRetainTheirDefaultsAndOverridesAreBounded() {
        for (style in 0..2) {
            val legacy = Json.decodeFromString<VisualStyle>("""{"seekStyle":$style}""")
            assertEquals(if (style == 1) 9 else 3, legacy.seekThickness)
            assertEquals(2, legacy.copy(seekThicknessDp = -5).seekThickness)
            assertEquals(12, legacy.copy(seekThicknessDp = 99).seekThickness)
            assertEquals(6, legacy.copy(seekThicknessDp = 6).seekThickness)
        }
    }

    private val bounds = listOf(SegmentBounds(2,0,50), SegmentBounds(1,50,180), SegmentBounds(0,230,60))

    @Test fun localPhysicalCoordinatesHandleDifferentWidthsAndRtlOrdering() {
        assertEquals(2, segmentAt(bounds, -17f)?.index)
        assertEquals(1, segmentAt(bounds, 54f)?.index)
        assertEquals(0, segmentAt(bounds, 255f)?.index)
        assertEquals(0, segmentAt(bounds, 500f)?.index)
        assertEquals(2, segmentAt(bounds, 51f, previous = 2)?.index)
        assertEquals(1, segmentAt(bounds, 51f, previous = 1)?.index)
        assertEquals(1, segmentAt(bounds, 55f, previous = 2)?.index)
        assertNull(segmentAt(emptyList(),0f))
        assertNull(segmentPreview(bounds,Float.NaN))
        assertEquals(bounds.first(),segmentPreview(bounds,-1f))
        assertEquals(bounds.last(),segmentPreview(bounds,999f))
        for (i in 25..260) {
            val preview = requireNotNull(segmentPreview(bounds,i.toFloat()))
            assertEquals(i.toFloat(), preview.center, .8f)
            assertTrue(preview.width in 50..180)
            assertTrue(preview.left >= 0 && preview.left + preview.width <= 290)
        }
    }

    @Test fun fallbackChoicesDoNotRewriteAHighDetailPreferenceOrOldEcoPresets() {
        val high = VisualStyle().withGlassQuality(GlassQuality.HIGH)
        val legacy = Json.decodeFromString<VisualStyle>("""{"efficientGlass":true}""")
        assertEquals(GlassQuality.ECO, legacy.glassQuality)
        assertEquals(GlassQuality.BALANCED, VisualStyle().glassQuality)
        assertEquals(GlassQuality.ECO, effectiveGlass(high.glassQuality,36,true))
        assertEquals(GlassQuality.ECO, effectiveGlass(high.glassQuality,30,false))
        assertEquals(GlassQuality.BALANCED, effectiveGlass(high.glassQuality,32,false))
        assertEquals(GlassQuality.HIGH, effectiveGlass(high.glassQuality,33,false))
        GlassQuality.entries.forEach { value ->
            val copy = legacy.withGlassQuality(value)
            assertEquals(value, Json.decodeFromString<VisualStyle>(Json.encodeToString(copy)).glassQuality)
        }
    }

    @Test fun sensorNoiseCannotProduceInvalidLayerScales() {
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(1f, pillScaleY(56f,320f,1f,1f,invalid,0f,0f),0f)
            assertEquals(1f, pillScaleY(56f,320f,1f,1f,.4f,invalid,0f),0f)
            assertEquals(0f, pillVelocity(invalid,0f,20),0f)
        }
    }
}
