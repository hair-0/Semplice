package app.semplice.player.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

internal const val PLUGIN_SELECTION_LIMIT = 500

/** A refresh or back navigation must not restore choices the user has explicitly cleared. */
internal class PluginSelectionDefaults(private val explicit: Boolean) {
    private val visited = hashSetOf<String>()
    private var scope: String? = null
    var overflow = false
        private set

    fun page(current: Set<String>, eligible: Set<String>, group: String): Set<String> {
        overflow = false
        if (eligible.isEmpty() || explicit) return current
        val prior = if (scope == group) current else {
            visited.clear()
            scope = group
            emptySet()
        }
        val unseen = eligible - visited
        val next = prior + unseen
        overflow = next.size > PLUGIN_SELECTION_LIMIT
        if (overflow) return prior
        visited.addAll(eligible)
        return next
    }
}

internal fun togglePluginSelection(selected: Set<String>, ids: Set<String>): Set<String>? {
    if (selected.containsAll(ids)) return selected - ids
    if (selected.size + ids.count { it !in selected } > PLUGIN_SELECTION_LIMIT) return null
    return selected + ids
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginSelectionBar(
    ids: Set<String>, selected: Set<String>, enabled: Boolean,
    toggle: (Set<String>) -> Unit, clear: () -> Unit,
) {
    val t = labels()
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SelectAll(ids.count(selected::contains), ids.size, Modifier.testTag("plugin-select-page"), enabled,
            t("全选本页", "Select page")) { toggle(ids) }
        if (selected.isNotEmpty()) {
            SmallAction(clear, Modifier.testTag("plugin-clear-selection"), enabled = enabled) {
                ScriptText(t("清空已选", "Clear selection") + " · " + selected.size)
            }
        }
    }
}
