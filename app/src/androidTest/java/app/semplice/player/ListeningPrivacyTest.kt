package app.semplice.player

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import app.semplice.player.design.ListeningPrivacy
import app.semplice.player.design.SempliceTheme
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ListeningPrivacyTest {
    @get:Rule val ui = createComposeRule()

    @Test fun disabledPluginStillAllowsClearingOldHoursWithoutAffectingDailyData() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val unique = "privacy-test-" + UUID.randomUUID()
        val sandbox = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences(unique, Context.MODE_PRIVATE)
        }
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val insights = LocalInsights(sandbox, db)
            runBlocking {
                db.listening().save(ListeningDay("demo", 5, "track", "Test", "", "", 18_000, 1))
                db.features().addHour(ListeningHour(5, 1, 12_000))
                insights.dailyMix(true)
            }
            ui.setContent {
                SempliceTheme(AppSettings(), false) {
                    ListeningPrivacy(insights, canRecord = false)
                }
            }
            ui.onNodeWithTag("setting-listening-data").performClick()
            ui.onNodeWithTag("setting-hourly").assertIsNotEnabled().assertIsOff()
            ui.onNodeWithTag("setting-daily-mix").assertIsOn()
            ui.waitUntil(30_000) { ui.onAllNodesWithTag("clear-all-hours").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithTag("clear-all-hours").performScrollTo().performClick()
            ui.onNodeWithTag("cancel-clear-hours").performClick()
            assertTrue(runBlocking { insights.hasHours.first() })
            ui.onNodeWithTag("clear-all-hours").performScrollTo().performClick()
            ui.onNodeWithTag("confirm-clear-hours").performClick()
            ui.waitUntil(30_000) {
                ui.onAllNodesWithTag("setting-daily-mix").fetchSemanticsNodes().isNotEmpty() &&
                    ui.onAllNodesWithTag("clear-all-hours").fetchSemanticsNodes().isEmpty()
            }
            ui.onNodeWithTag("setting-daily-mix").assertIsOn()
            ui.onNodeWithTag("listening-data-done").performClick()
            ui.waitForIdle()
            runBlocking {
                assertFalse(insights.hasHours.first())
                assertEquals(18_000L, db.listening().daily(5, 5).first().single().elapsed)
                assertEquals(InsightOptions(hourly = false, dailyMix = true), LocalInsights(sandbox, db).options.value)
            }
        } finally {
            db.close()
            context.deleteSharedPreferences(unique)
        }
    }
}
