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
        PillAction({ toggle(ids) }, Modifier.testTag("plugin-select-page"), enabled = enabled) {
            ScriptText(if (selected.containsAll(ids)) t("取消全选本页", "Deselect page") else t("全选本页", "Select page"))
        }
        if (selected.isNotEmpty()) {
            SmallAction(clear, Modifier.testTag("plugin-clear-selection"), enabled = enabled) {
                ScriptText(t("清空已选", "Clear selection") + " · " + selected.size)
            }
        }
    }
}
