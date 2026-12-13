package app.semplice.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import androidx.test.espresso.IdlingPolicies
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EpsilonVisualDeviceTest {
    // Keep Espresso's own deadlines above the Compose first-frame timeout on software emulators.
    @org.junit.Before fun softwareEmulatorTimeouts() {
        if ("Emulator" in android.os.Build.MODEL || "sdk" in android.os.Build.PRODUCT) {
            IdlingPolicies.setMasterPolicyTimeout(240, java.util.concurrent.TimeUnit.SECONDS)
            IdlingPolicies.setIdlingResourceTimeout(180, java.util.concurrent.TimeUnit.SECONDS)
        }
    }
    @get:Rule val compose = createAndroidComposeRule<PlayerActivity>()

    @Test fun rapidTabReversalAndSwipeReturnToTheSameSongListBounds() {
        fun await(tag: String) {
            // A cold emulator can report RESUMED before the first Compose root is attached.
            // Treat only the missing root as "still loading", without suppressing failures.
            compose.waitUntil(90_000) {
                compose.onAllNodesWithTag(tag).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
        }
        fun settled(tab: String) {
            compose.waitUntil(90_000) {
                compose.onAllNodes(hasTestTag(tab) and isSelected())
                    .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            compose.waitForIdle()
            compose.onNodeWithTag(tab).assertIsSelected()
        }
        await("tab-Songs")
        compose.onNodeWithTag("tab-Songs").performClick()
        settled("tab-Songs")
        await("song-list")
        val songs = compose.onNodeWithTag("song-list")
        val first = songs.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        songs.performTouchInput { swipeLeft() }
        settled("tab-Library")
        compose.onNodeWithTag("tab-Settings").performClick()
        settled("tab-Settings")
        compose.onNodeWithTag("settings-open-THEME").performClick()
        await("settings-THEME")
        compose.mainClock.autoAdvance = false
        try {
            for (tab in listOf("Songs", "Search", "Library", "Settings", "Songs")) {
                compose.onNodeWithTag("tab-$tab").performClick()
                compose.mainClock.advanceTimeBy(48)
            }
            compose.mainClock.advanceTimeBy(400)
        } finally { compose.mainClock.autoAdvance = true }
        settled("tab-Songs")
        val finalBounds = songs.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(first.left, finalBounds.left, 1f)
        assertEquals(first.right, finalBounds.right, 1f)
    }
}
