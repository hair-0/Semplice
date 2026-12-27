package app.semplice.player.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import app.semplice.player.R
import kotlin.math.ceil
import kotlin.math.roundToInt

// The layout numbers are also the saved choices in WidgetStyleActivity.
internal fun widgetLayout(width: Int, height: Int, preferred: Int, fontScale: Float = 1f): Int {
    if (height < 96 || preferred == 1) return 1
    if (width < 200 || preferred == 2) return 2
    if (preferred == 4) return 4
    val text = fontScale.coerceIn(1f, 2f)
    if (height >= maxOf(224, 52 + ceil(149 * text).toInt()) && preferred != 3) return 5
    if (height >= 132 + ceil(42 * text).toInt() && preferred != 5) return 3
    return 4
}

internal data class WidgetLayout(val kind: Int, val showTrackNavigation: Boolean, val artist: Boolean) {
    val showsProgress get() = kind >= 3

    fun createViews(context: Context): RemoteViews = RemoteViews(context.packageName, R.layout.player_widget).apply {
        fun show(view: Int, visible: Boolean) = setViewVisibility(view, if (visible) View.VISIBLE else View.GONE)
        show(R.id.widget_info, kind != 1)
        show(R.id.widget_titles, kind != 2)
        show(R.id.widget_artist, artist)
        show(R.id.widget_previous, showTrackNavigation)
        show(R.id.widget_next, showTrackNavigation)
        show(R.id.widget_progress, showsProgress)
        show(R.id.widget_cover, kind != 5)
        show(R.id.widget_record, kind == 5)
        show(R.id.widget_lyric, kind == 5)
        show(R.id.widget_recent, kind == 3)
        show(R.id.widget_starred, kind == 3)

        // Hosts can reapply a RemoteViews to the existing hierarchy after a resize.
        // Reset both edges and reserve the end for Settings in the one-row layout.
        val resources = context.resources
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        fun px(dp: Int) = (dp * resources.displayMetrics.density).roundToInt()
        val start = px(if (kind == 1) 0 else 8)
        val end = px(if (kind == 1) 40 else 8)
        setViewPadding(R.id.widget_body, if (rtl) end else start, 0, if (rtl) start else end, 0)
    }
}

internal fun widgetForSpace(width: Int, height: Int, preferred: Int, fontScale: Float = 1f): WidgetLayout {
    val kind = widgetLayout(width, height, preferred, fontScale)
    // Three 48dp buttons plus Settings, with room for density rounding.
    val showTrackNavigation = kind != 2 && (kind != 1 || width >= 188)
    val artist = kind != 4 || height >= 52 + ceil(42 * fontScale.coerceIn(1f, 2f)).toInt()
    return WidgetLayout(kind, showTrackNavigation, artist)
}

internal data class WidgetVariants(val portrait: WidgetLayout, val landscape: WidgetLayout) {
    val showsShortcuts get() = portrait.kind == 3 || landscape.kind == 3
    val needsLyrics get() = portrait.kind == 5 || landscape.kind == 5
    val showsProgress get() = portrait.showsProgress || landscape.showsProgress

    fun render(create: (WidgetLayout) -> RemoteViews): RemoteViews {
        val upright = create(portrait)
        return if (portrait == landscape) upright else RemoteViews(create(landscape), upright)
    }
}

internal fun widgetVariants(options: Bundle, preferred: Int, fontScale: Float): WidgetVariants {
    val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
    val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110)
    return WidgetVariants(
        widgetForSpace(width, height, preferred, fontScale),
        widgetForSpace(
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height),
            preferred, fontScale,
        ),
    )
}
