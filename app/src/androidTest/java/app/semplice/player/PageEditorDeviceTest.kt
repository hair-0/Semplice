package app.semplice.player

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.test.espresso.Espresso
import app.semplice.player.data.BackgroundSource
import app.semplice.player.data.PlayerBackground
import app.semplice.player.data.PlayerLayout
import app.semplice.player.data.ThemeMode
import app.semplice.player.data.ThemePack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PageEditorDeviceTest : PlayerSmokeFixture() {
    private fun saved() = runBlocking { graph.settings.settings.first() }

    @Test fun coverPanelStagesColorAndAllLayoutsKeepItAfterApply() {
        val before = saved()
        val player = connect()
        try {
            runBlocking {
                graph.settings.setTheme(ThemeMode.LIGHT)
                graph.settings.editVisual {
                    it.copy(globalWallpaper = true, playerBackgrounds = mapOf(
                        "LIGHT" to PlayerBackground(BackgroundSource.GLOBAL),
                        "DARK" to PlayerBackground(BackgroundSource.COVER)))
                }
            }
            val id = trackId(fixture("qa.wav", "audio/wav"))
            waitForTag("track:$id")
            compose.onNodeWithTag("track:$id").performClick()
            waitPlaying(player, id)
            onPlayerLooper { player.pause() }
            waitForTag("open-full-player")
            compose.onNodeWithTag("open-full-player").performClick()
            waitForTag("player-more")
            compose.onNodeWithTag("player-more").performClick()
            waitForTag("player-panel-MORE")
            compose.onNodeWithTag("player-playlist").performScrollTo().assertIsDisplayed()
            Espresso.pressBack()
            waitForTag("player-cover")
            compose.onNodeWithTag("player-cover").performClick()
            waitForTag("player-background")
            compose.onNodeWithTag("player-background").performScrollTo().performClick()
            waitForTag("background-source-SOLID")
            compose.onNodeWithTag("background-source-SOLID").performScrollTo().performClick()
            val field = compose.onNodeWithTag("solid-hex")
            field.performScrollTo().performTextReplacement("#FF123456")
            compose.onNodeWithTag("page-apply").assertIsNotEnabled()
            field.performTextReplacement("#376B90")
            Espresso.closeSoftKeyboard()
            compose.onNodeWithTag("page-apply").assertIsEnabled()
            assertEquals(BackgroundSource.GLOBAL, saved().visual.playerBackgrounds["LIGHT"]?.source)
            compose.onNodeWithTag("page-apply").performClick()
            compose.waitUntil(60_000) { compose.onAllNodesWithTag("page-editor-PLAYER").fetchSemanticsNodes().isEmpty() }
            assertEquals(PlayerBackground(BackgroundSource.SOLID, 0xff376b90.toInt()), saved().visual.playerBackgrounds["LIGHT"])
            assertEquals(BackgroundSource.COVER, saved().visual.playerBackgrounds["DARK"]?.source)
            for (layout in PlayerLayout.choices) {
                compose.onNodeWithTag("cover-layout-$layout").performScrollTo().performClick()
                compose.waitUntil(60_000) { saved().visual.playerLayout == layout }
                assertEquals(BackgroundSource.SOLID, saved().visual.playerBackgrounds["LIGHT"]?.source)
            }
            compose.onNodeWithTag("cover-done").performClick()
            waitForTag("player-solid")
            val image = compose.onNodeWithTag("player-solid").captureToImage().toPixelMap()
            assertEquals(0xff376b90.toInt(), image[2, image.height / 2].toArgb())
        } finally {
            runBlocking {
                graph.settings.editVisual { before.visual }
                graph.settings.setTheme(before.theme)
            }
        }
    }

    @Test fun directoryEditorRetainsItsDraftAcrossRecreationAndCanDiscard() {
        val initial = saved()
        waitForTag("tab-Settings")
        compose.onNodeWithTag("tab-Settings").performClick()
        waitForTag("settings-open-THEME")
        compose.onNodeWithTag("settings-open-THEME").performClick()
        waitForTag("settings-THEME")
        compose.onNodeWithTag("settings-THEME").performScrollToNode(hasTestTag("settings-open-PAGES"))
        compose.onNodeWithTag("settings-open-PAGES").performClick()
        waitForTag("theme-background-editor")
        compose.onNodeWithTag("theme-background-editor").performScrollToNode(hasTestTag("edit-page-PLAYER"))
        compose.onNodeWithTag("edit-page-PLAYER").performClick()
        waitForTag("page-editor-PLAYER")
        val mode = initial.effectiveTheme(context.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        val choice = if (initial.visual.playerBackgrounds[mode.name]?.source == BackgroundSource.COVER)
            BackgroundSource.GLOBAL else BackgroundSource.COVER
        compose.onNodeWithTag("background-source-$choice").performScrollTo().performClick()
        compose.activityRule.scenario.recreate()
        waitForTag("page-editor-PLAYER")
        compose.onNodeWithTag("background-source-$choice").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("page-cancel").performClick()
        waitForTag("page-discard")
        compose.onNodeWithTag("page-discard").performClick()
        compose.waitUntil(60_000) { compose.onAllNodesWithTag("page-editor-PLAYER").fetchSemanticsNodes().isEmpty() }
        assertEquals(initial.snapshot(), saved().snapshot())
    }
}
