package app.semplice.player

import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import app.semplice.player.design.CandidateList
import app.semplice.player.design.CandidateRow
import app.semplice.player.design.DetailPanel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ZetaCandidatePanelTest {
    @get:Rule val ui = createComposeRule()

    @Test fun largeTypeAndWrappedReleasesStillLeaveTheConfirmActionReachable() {
        val title = "Expanded edition · Chinese edition with alternate cover · 跨语言的同名录音（纪念再版）"
        var saved = false
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                MaterialTheme {
                    DetailPanel("Choose edition", {}, footer = {
                        TextButton({ saved = true }) { Text("Confirm edition") }
                    }) {
                        CandidateList(listOf(title), { it }) { i, item ->
                            CandidateRow(i, 1, item, subtitle = "Long Artist Name · 合作艺人",
                                detail = "2026 · JP · 03:30", selected = true) {}
                        }
                    }
                }
            }
        }
        ui.onNodeWithText(title, useUnmergedTree = true).assertIsDisplayed()
        ui.onNodeWithText("Confirm edition").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(true, saved) }
    }

    @Test fun scrollingAndChoosingAReleaseKeepsTheFooterVisibleUntilConfirmation() {
        val entries = List(100) { "Record $it" }
        var applied = ""
        ui.setContent {
            var choice by remember { mutableStateOf(entries.first()) }
            MaterialTheme {
                DetailPanel("Select a release", {}, footer = {
                    TextButton({ applied = choice }) { Text("Confirm") }
                }) {
                    CandidateList(entries, { it }, Modifier.testTag("edition-picker")) { index, title ->
                        CandidateRow(index, entries.size, title, Modifier.testTag("entry-$index"),
                            subtitle = "Artist · 演唱者", album = "Collection", detail = "2026 · MusicBrainz",
                            selected = choice == title) { choice = title }
                    }
                }
            }
        }
        ui.onNodeWithText("01", useUnmergedTree = true).assertIsDisplayed()
        ui.onNodeWithTag("edition-picker").performScrollToIndex(99)
        ui.onNodeWithText("100", useUnmergedTree = true).assertIsDisplayed()
        ui.onNodeWithTag("entry-99").performClick().assertIsSelected()
        ui.onNodeWithText("Select a release").assertIsDisplayed()
        ui.runOnIdle { assertEquals("", applied) }
        ui.onNodeWithText("Confirm").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(entries.last(), applied) }
    }
}
