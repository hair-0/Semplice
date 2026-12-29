package app.semplice.player

import app.semplice.player.data.ContrastMode
import app.semplice.player.data.SurfaceMaterial
import app.semplice.player.data.VisualStyle
import app.semplice.player.design.panelTreatment
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PanelTreatmentTest {
    @Test fun olderThemesUseClearDefaultsAndEachWindowGetsItsOwnBlurRadius() {
        val old = Json.decodeFromString<VisualStyle>("{}")
        assertEquals(92, old.panelOpacity)
        assertEquals(65, old.panelFrost)
        for (material in listOf(SurfaceMaterial.LIQUID, SurfaceMaterial.FROSTED)) {
            val sheet = panelTreatment(old, material, true)
            val menu = panelTreatment(old, material, true, menu = true)
            assertEquals(92, sheet.effectiveOpacity(true))
            assertEquals(92, menu.effectiveOpacity(true))
            assertEquals(78, sheet.radiusPx)
            assertEquals(21, menu.radiusPx)
        }
    }

    @Test fun lossOfBlurAndContrastPoliciesDoNotChangeSavedPreferences() {
        val saved = VisualStyle(panelOpacity = 56, panelFrost = 78)
        for (menu in listOf(false, true)) {
            fun resolve(style: VisualStyle = saved, available: Boolean = true) =
                panelTreatment(style, SurfaceMaterial.LIQUID, available, menu)
            assertEquals(96, resolve().effectiveOpacity(false))
            assertEquals(96, resolve(available = false).effectiveOpacity(true))
            assertEquals(96, resolve(saved.copy(panelFrost = 0)).effectiveOpacity(true))
            assertEquals(98, resolve(saved.copy(panelOpacity = 98), false).effectiveOpacity(false))
            assertEquals(92, resolve(saved.copy(contrastMode = ContrastMode.BACKED)).effectiveOpacity(true))
            val high = resolve(saved.copy(contrastMode = ContrastMode.HIGH))
            assertEquals(100, high.effectiveOpacity(true))
            assertEquals(0, high.radiusPx)
            val solid = panelTreatment(saved, SurfaceMaterial.SOLID, true, menu)
            assertEquals(high, solid)
            assertEquals(56, resolve().effectiveOpacity(true))
        }
        assertEquals(saved, Json.decodeFromString<VisualStyle>(Json.encodeToString(saved)))
    }

    @Test fun outOfRangePreferencesCannotRequestInvalidBlurOrInvisiblePanels() {
        val style = VisualStyle(panelOpacity = Int.MIN_VALUE, panelFrost = Int.MAX_VALUE)
        val sheet = panelTreatment(style, SurfaceMaterial.FROSTED, true)
        assertEquals(120, sheet.radiusPx)
        assertEquals(50, sheet.effectiveOpacity(true))
        assertEquals(32, panelTreatment(style, SurfaceMaterial.FROSTED, true, menu = true).radiusPx)
        assertEquals(0, panelTreatment(style.copy(panelFrost = Int.MIN_VALUE), SurfaceMaterial.LIQUID, true).radiusPx)
        val opaque = panelTreatment(style.copy(panelOpacity = Int.MAX_VALUE), SurfaceMaterial.LIQUID, true)
        assertEquals(0, opaque.radiusPx)
        assertEquals(100, opaque.effectiveOpacity(false))
    }
}
