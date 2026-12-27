package app.semplice.player

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Rule

abstract class PlayerSmokeFixture : PlaybackDeviceFixture() {
    @get:Rule val compose = createAndroidComposeRule<PlayerActivity>()

    protected fun waitForSelectedTab(tab: String) {
        compose.waitUntil(10_000) {
            compose.onNodeWithTag("tab-$tab").fetchSemanticsNode().config
                .getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Selected) { false }
        }
    }

    protected fun waitForTag(tag: String) {
        compose.waitUntil(60_000) {
            runCatching { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)
        }
    }
}
