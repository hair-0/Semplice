package app.semplice.player.widget

import app.semplice.player.AppGraph
import app.semplice.player.playback.HistoryEntry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal data class WidgetShortcuts(
    val recent: List<HistoryEntry> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun widgetShortcuts(
    recording: Flow<Boolean>,
    tracks: Flow<List<HistoryEntry>>,
): Flow<WidgetShortcuts> {
    val history = recording.distinctUntilChanged().flatMapLatest { enabled ->
        if (enabled) tracks else flowOf(emptyList())
    }
    return history.map(::WidgetShortcuts).distinctUntilChanged()
}

internal fun AppGraph.widgetShortcuts() = widgetShortcuts(
    settings.settings.map { it.recordHistory },
    db.history().recentLocalTracks(),
)
