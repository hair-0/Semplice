package app.semplice.player

import android.appwidget.AppWidgetManager
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.library.Playlist
import app.semplice.player.library.PlaylistEntry
import app.semplice.player.library.StarredPlaylist
import app.semplice.player.library.Track
import app.semplice.player.playback.HistoryEntry
import app.semplice.player.widget.widgetShortcuts
import app.semplice.player.widget.widgetForSpace
import app.semplice.player.widget.widgetVariants
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class WidgetLayoutDeviceTest {
    @Test fun shortcutsHideClearedOrDisabledHistoryAndSkipEmptyPlaylists(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val library = database.library()
            val history = database.history()
            val tracks = listOf("one", "two", "three", "plugin:youtube:test")
            library.upsertTracks(tracks.take(3).map { Track(it, "content://example/$it", title = it) })
            tracks.forEachIndexed { index, id ->
                history.save(HistoryEntry(id, index.toLong(), id, "", null, null))
            }
            val empty = library.createPlaylist(Playlist(name = "A"))
            val playable = library.createPlaylist(Playlist(name = "B"))
            library.starPlaylist(StarredPlaylist(empty))
            library.starPlaylist(StarredPlaylist(playable))
            library.addPlaylistEntries(listOf(PlaylistEntry(playable, "one", 0)))

            val recording = MutableStateFlow(true)
            val rows = widgetShortcuts(recording, history.recentLocalTracks(), library.firstStarredPlaylist()).produceIn(this)
            try {
                withTimeout(30_000) {
                    val initial = rows.receive()
                    assertEquals(listOf("three", "two"), initial.recent.map { it.mediaId })
                    assertEquals(playable, initial.favorite?.id)
                    recording.value = false
                    assertTrue(rows.receive().recent.isEmpty())
                    recording.value = true
                    assertEquals(initial, rows.receive())
                    history.remove("three")
                    assertEquals(listOf("two", "one"), rows.receive().recent.map { it.mediaId })
                    history.clear()
                    assertTrue(rows.receive().recent.isEmpty())
                    library.unstarPlaylists(listOf(playable))
                    assertNull(rows.receive().favorite)
                }
            } finally { rows.cancel() }
        } finally { database.close() }
    }

    @Test fun launcherCanReapplyAllSizesWithoutAnOverlappingButton() {
        val runner = InstrumentationRegistry.getInstrumentation()
        runBlocking(Dispatchers.Main) {
            for (language in listOf(Locale.ENGLISH, Locale.forLanguageTag("ar"))) {
                val context = runner.targetContext.createConfigurationContext(Configuration().apply {
                    setLocale(language)
                    fontScale = 1.5f
                })
                val host = FrameLayout(context).apply {
                    layoutDirection = context.resources.configuration.layoutDirection
                }
                val density = context.resources.displayMetrics.density
                fun px(dp: Int) = (dp * density).roundToInt()
                val view = widgetForSpace(250, 110, 0).createViews(context).apply(context, host) as ViewGroup
                host.addView(view)
                for ((width, height) in listOf(90 to 50, 188 to 50, 120 to 120,
                        250 to 110, 260 to 210, 270 to 340, 90 to 50)) {
                    val layout = widgetForSpace(width, height, 0, 1.5f)
                    layout.createViews(context).reapply(context, view)
                    host.measure(View.MeasureSpec.makeMeasureSpec(px(width), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(px(height), View.MeasureSpec.EXACTLY))
                    host.layout(0, 0, px(width), px(height))
                    val controls = listOf(R.id.widget_toggle, R.id.widget_settings, R.id.widget_previous, R.id.widget_next)
                        .map { view.findViewById<View>(it) }.filter { it.visibility == View.VISIBLE }
                    assertEquals(if (layout.showTrackNavigation) 4 else 2, controls.size)
                    val bounds = controls.map { child ->
                        Rect(0, 0, child.width, child.height).also { view.offsetDescendantRectToMyCoords(child, it) }
                    }
                    val description = "$language $width × $height $bounds"
                    bounds.forEachIndexed { index, button ->
                        assertTrue(description, button.width() >= px(40) && button.height() >= px(40))
                        assertTrue(description, Rect(0, 0, view.width, view.height).contains(button))
                        assertFalse(description, bounds.take(index).any { Rect.intersects(it, button) })
                    }
                }
            }
        }
    }

    @Test fun launcherGetsTheAppropriateVariantWhenRotated() {
        val variants = widgetVariants(Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 260)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 420)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 60)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 290)
        }, 0, 1f)
        val runner = InstrumentationRegistry.getInstrumentation()
        val views = variants.render { it.createViews(runner.targetContext) }
        runBlocking(Dispatchers.Main) {
            for (portrait in listOf(true, false)) {
                val context = runner.targetContext.createConfigurationContext(Configuration().apply {
                    orientation = if (portrait) Configuration.ORIENTATION_PORTRAIT else Configuration.ORIENTATION_LANDSCAPE
                })
                val root = views.apply(context, FrameLayout(context))
                assertEquals(if (portrait) View.VISIBLE else View.GONE, root.findViewById<View>(R.id.widget_lyric).visibility)
            }
        }
    }
}
