package app.semplice.player.design

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material.MaterialTheme
import androidx.compose.material.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp

internal fun selectionState(selected: Int, total: Int): ToggleableState = when {
    total <= 0 || selected <= 0 -> ToggleableState.Off
    selected == total -> ToggleableState.On
    else -> ToggleableState.Indeterminate
}

@Composable
internal fun SelectAll(
    selected: Int, total: Int, modifier: Modifier = Modifier, enabled: Boolean = true,
    label: String? = null, change: (Boolean) -> Unit,
) {
    val state = selectionState(selected, total)
    val active = enabled && total > 0
    val t = labels()
    Row(modifier.heightIn(min = 48.dp).triStateToggleable(state, active, Role.Checkbox) {
        change(state != ToggleableState.On)
    }, verticalAlignment = Alignment.CenterVertically) {
        TriStateCheckbox(state, null, enabled = active)
        ScriptText((label ?: t("全选", "Select all")) + "  " + selected + " / " + total,
            Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.body2)
    }
}
