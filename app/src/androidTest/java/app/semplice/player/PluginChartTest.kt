package app.semplice.player

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.semplice.player.data.AppSettings
import app.semplice.player.design.PluginChart
import app.semplice.player.design.SempliceTheme
import java.time.LocalDate
import kotlinx.serialization.json.*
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
