package app.semplice.player

import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.espresso.IdlingPolicies
import java.util.concurrent.TimeUnit
import org.junit.Rule
import org.junit.rules.TestRule
import org.junit.runners.model.Statement

// With a software renderer the first frame, including shader compilation, can
// outlast Espresso's normal wait. Keep this change local to each emulator test.
internal fun emulatorTimeouts() = TestRule { test, _ ->
    if ("Emulator" !in android.os.Build.MODEL && "sdk" !in android.os.Build.PRODUCT) test
    else object : Statement() {
        override fun evaluate() {
            val master = IdlingPolicies.getMasterIdlingPolicy()
            val resources = IdlingPolicies.getDynamicIdlingResourceErrorPolicy()
            try {
                IdlingPolicies.setMasterPolicyTimeout(240, TimeUnit.SECONDS)
                IdlingPolicies.setIdlingResourceTimeout(180, TimeUnit.SECONDS)
                test.evaluate()
            } finally {
                IdlingPolicies.setIdlingResourceTimeout(resources.idleTimeout, resources.idleTimeoutUnit)
                IdlingPolicies.setMasterPolicyTimeout(master.idleTimeout, master.idleTimeoutUnit)
            }
        }
    }
}

abstract class PlayerSmokeFixture : PlaybackDeviceFixture() {
    @get:Rule(order = 0) val idling = emulatorTimeouts()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<PlayerActivity>()

    protected fun waitForSelectedTab(tab: String) {
        compose.waitUntil(10_000) {
            compose.onNodeWithTag("tab-$tab").fetchSemanticsNode().config
                .getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Selected) { false }
        }
    }

    protected fun waitForTag(tag: String) {
        try {
            compose.waitUntil(60_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Timed out waiting for UI element $tag", failure)
        }
    }
}
