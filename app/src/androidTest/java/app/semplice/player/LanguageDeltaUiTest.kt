package app.semplice.player

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.design.LanguageFilterButton
import app.semplice.player.design.SongLanguageDialog
import app.semplice.player.playback.DisplayLanguages
import app.semplice.player.playback.SongTextMode
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LanguageDeltaUiTest {
    @get:Rule val ui = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

    private fun clickInNewPicker(code: String) {
        val tag = "language-$code"
        // Opening the nested picker creates a new Android dialog window. On slow devices
        // the previous root may lose focus before the replacement has registered.
        ui.waitUntil(10_000) {
            try { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
            catch (missingRoot: IllegalStateException) {
                if (missingRoot.message?.contains("No compose hierarchies") != true) throw missingRoot
                false
            }
        }
        ui.onNodeWithTag(tag).performClick()
    }

    @Test fun fourLanguageChoicesStayIndependentAndOnlyApplyOnSave() {
        val id = UUID.randomUUID().toString()
        val languages = app.sempliceGraph.languages
        val previous = languages.own(null)
        try {
            languages.choose(id, SongTextMode())
            ui.setContent {
                val model = remember { MainViewModel(app) }
                var open by remember { mutableStateOf(true) }
                if (open) SongLanguageDialog(model, id, "Example") { open = false }
            }
            for ((slot, code) in listOf("title-primary" to "ja", "title-secondary" to "en",
                "lyrics-primary" to "ko", "lyrics-secondary" to "zh-Hans")) {
                ui.onNodeWithTag(slot).performScrollTo().performClick()
                clickInNewPicker(code)
            }
            assertEquals(SongTextMode(), languages.own(id))
            ui.onNodeWithTag("language-save").performClick()
            ui.runOnIdle {
                assertEquals(DisplayLanguages("ja", "en", "ko", "zh-Hans"), languages.mode(id).options)
                assertEquals(previous, languages.own(null))
            }
        } finally { languages.choose(id, null) }
    }

    @Test fun filterSelectsMultipleScriptTagsWithoutApplyingUnconfirmedChanges() {
        var result = emptyList<String>()
        ui.setContent {
            LanguageFilterButton(emptyList(), emptyList(), emptyList()) { title, _, _ -> result = title }
        }
        ui.onNodeWithTag("songs-languages-filter").performClick()
        ui.onNodeWithTag("filter-title").performClick()
        clickInNewPicker("zh-Hant")
        ui.onNodeWithTag("language-ja").performClick()
        ui.onNodeWithTag("language-selection-done").performClick()
        assertTrue(result.isEmpty())
        ui.onNodeWithTag("language-filter-done").performClick()
        ui.runOnIdle { assertEquals(listOf("zh-Hant", "ja"), result) }
    }
}
