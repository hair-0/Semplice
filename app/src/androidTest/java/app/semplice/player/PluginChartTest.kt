package app.semplice.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.semplice.player.data.AppSettings
import app.semplice.player.design.PluginChart
import app.semplice.player.design.SempliceTheme
import java.time.LocalDate
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PluginChartTest {
    @get:Rule val ui = createComposeRule()

    private fun chart(kind: String, count: Int) = buildJsonObject {
        put("kind", kind)
        put("title", "Demo")
        putJsonArray("points") {
            repeat(count) { index ->
                addJsonObject {
                    put("label", LocalDate.of(2024, 1, 1).plusDays(index.toLong()).toString())
                    put("detail", "Point " + (index + 1))
                    put("value", index + 1)
                    put("failed", index % 2)
                }
            }
        }
    }

    @Test fun aYearFitsWholeWeeksAndTheLastWeekMatchesTouchInEitherDirection() {
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val year = chart("calendar", 364) // Monday through Sunday, exactly 52 weeks.
        ui.setContent {
            SempliceTheme(AppSettings(fontPercent = 150), false) {
                CompositionLocalProvider(LocalLayoutDirection provides direction.value) {
                    Box(Modifier.width(287.dp)) { PluginChart(year) }
                }
            }
        }
        val plot = ui.onNodeWithContentDescription("Demo")
        val viewport = ui.onNodeWithTag("chart-weeks")
        for (rtl in listOf(false, true)) {
            ui.runOnIdle { direction.value = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr }
            ui.waitForIdle()
            val step = plot.fetchSemanticsNode().boundsInRoot.height / 7
            val width = viewport.fetchSemanticsNode().boundsInRoot.width
            assertEquals(0f, width % step, 0.01f)
            val day = if (rtl) 3 else 0
            viewport.performTouchInput {
                click(Offset(if (rtl) step / 2 else width - step / 2, height - step * (6.5f - day)))
            }
            val expected = LocalDate.of(2024, 12, 23).plusDays(day.toLong())
            plot.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
                "$expected · Point ${358 + day}"))
        }
    }

    @Test fun trendSwitchesAndPointsRemainSelectableAcrossChartKinds() {
        val data = mutableStateOf(chart("bar", 7))
        ui.setContent { SempliceTheme(AppSettings(), false) { PluginChart(data.value) } }
        val plot = ui.onNodeWithContentDescription("Demo")
        fun selected(day: Int) {
            val date = LocalDate.of(2024, 1, day)
            plot.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "$date · Point $day"))
        }
        selected(7)
        plot.performTouchInput { click(Offset(width / 14f, centerY)) }
        selected(1)
        val line = ui.onNode(hasText("折线图") or hasText("Line"))
        line.assertIsNotSelected().performClick().assertIsSelected()
        selected(1)
        plot.performTouchInput { click(center) }
        selected(4)
        plot.performTouchInput { swipeRight() }
        selected(7)

        ui.runOnIdle { data.value = chart("ring", 3) }
        selected(1)
        ui.onNodeWithText("2024-01-03").performClick()
        selected(3)
        plot.performTouchInput { click(Offset(width * .87f, centerY)) }
        selected(2)

        ui.runOnIdle { data.value = chart("calendar", 14) }
        selected(14)
        plot.performTouchInput { click(Offset(width * .25f, height / 14f)) }
        selected(1)
        plot.performTouchInput { click(Offset(width * .75f, centerY)) }
        selected(11)
    }
}
