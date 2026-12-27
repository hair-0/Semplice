package app.semplice.player

import app.semplice.player.data.GlassQuality
import app.semplice.player.data.VisualStyle
import app.semplice.player.design.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class GlassInteractionTest {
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
