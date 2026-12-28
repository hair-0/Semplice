package app.semplice.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.semplice.player.data.AppSettings
import app.semplice.player.design.BubbleTabs
import app.semplice.player.design.SempliceTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BubbleTabsDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun dragCommitsOnceOnReleaseAndDoesNotChangeSelectionWhenCancelled() {
        var selected by mutableIntStateOf(0)
        var calls = 0
        var enabled by mutableStateOf(true)
        ui.setContent {
            SempliceTheme(AppSettings(), false) {
                BubbleTabs(listOf("Today", "近七天", "Month"),selected,enabled) { selected = it; calls++ }
            }
        }
        val row = ui.onNodeWithTag("bubble-tabs")
        row.performTouchInput {
            down(Offset(width * .15f,centerY))
            moveTo(Offset(width * .55f,centerY))
            moveTo(Offset(width * .88f,centerY))
        }
        ui.runOnIdle { assertEquals(0, calls) }
        row.performTouchInput { up() }
        ui.onNodeWithText("Month").assertIsSelected()
        ui.runOnIdle { assertEquals(1,calls) }
        row.performTouchInput {
            down(Offset(width * .86f,centerY))
            moveTo(Offset(width * .3f,centerY))
            cancel()
        }
        ui.runOnIdle { assertEquals(1,calls); enabled = false }
        row.performTouchInput { swipeLeft() }
        ui.onNodeWithText("Month").assertIsSelected().assertIsNotEnabled()
        ui.runOnIdle { assertEquals(1,calls) }
    }

    @Test fun naturalWidthsSupportRtlAndButtonsRemainAccessibleWithoutAnimations() {
        var selected by mutableIntStateOf(0)
        val labels = listOf("曲库助手", "提示词", "编辑流程")
        ui.setContent {
            SempliceTheme(AppSettings(),false) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    BubbleTabs(labels, selected) { selected = it }
                }
            }
        }
        ui.onNodeWithText(labels.first()).assertIsSelected()
        ui.onNodeWithTag("bubble-tabs").performTouchInput { swipeLeft() }
        ui.onNodeWithText(labels.last()).assertIsSelected()
        ui.onNodeWithText(labels[1]).performClick().assertIsSelected()
    }

    @Test fun longLabelsWrapAndAllOptionsRemainVisibleAtLargeFontSizes() {
        var selected by mutableIntStateOf(0)
        val labels = listOf("Library assistant", "Edit workflow", "Recommendations", "Last month")
        ui.setContent {
            SempliceTheme(AppSettings(fontPercent = 130),false) {
                Box(Modifier.width(216.dp)) { BubbleTabs(labels,selected) { selected = it } }
            }
        }
        labels.forEach { ui.onNodeWithText(it).assertIsDisplayed() }
        ui.onNodeWithText(labels.last()).performClick()
        ui.onNodeWithText(labels.last()).assertIsSelected().assertIsDisplayed()
        ui.runOnIdle { selected = 0 }
        ui.onNodeWithText(labels.first()).assertIsDisplayed()
    }
}
