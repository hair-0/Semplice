package app.semplice.player

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import app.semplice.player.data.AppSettings
import app.semplice.player.design.PlaybackPanel
import app.semplice.player.design.SempliceTheme
import app.semplice.player.playback.AlarmPlan
import app.semplice.player.playback.NowPlaying
import app.semplice.player.playback.PlaybackAlarm
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AlarmPreviewDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun theRepeatDayUpdatesThePreviewWithoutSchedulingOrPlaying() {
        val context = ui.activity
        val before = AlarmPlan.scheduled(context)
        val model = ui.runOnIdle { ViewModelProvider(context)[MainViewModel::class.java] }
        val fixed = PlaybackAlarm(14, 25, 0, "preview-only", null, "Test")
        ui.setContent {
            SempliceTheme(AppSettings(fontPercent = 130), false) {
                PlaybackPanel(model, NowPlaying(), null, fixed, {}, {})
            }
        }
        ui.onNodeWithTag("playback-schedule").performScrollTo().performClick()
        ui.onNodeWithTag("alarm-next").performScrollTo().assertTextContains("14:25", substring = true)
        val locale = context.resources.configuration.locales[0]
        val date = LocalDate.now().plusDays(2)
        val day = date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
        ui.onNodeWithText(day).performScrollTo().performClick()
        val label = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        ui.onNodeWithTag("alarm-next").performScrollTo().assertIsDisplayed().assertTextContains(label, substring = true)
        ui.waitUntil(30_000) { ui.onAllNodesWithTag("alarm-no-local").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("alarm-save").performScrollTo().assertIsNotEnabled()
        assertEquals(before, AlarmPlan.scheduled(context))
    }
}
