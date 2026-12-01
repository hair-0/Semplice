package app.semplice.player.design

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.R

@Composable
internal fun SearchScene(bottom: Dp, onManagePlugins: () -> Unit) {
    TopLine(stringResource(R.string.nav_search))
    LazyColumn(
        contentPadding = PaddingValues(top = 16.dp, bottom = bottom + 8.dp),
        modifier = Modifier.fillMaxWidth().testTag("search-placeholder"),
    ) {
        item {
            EmptyScene(Glyph.Search, stringResource(R.string.no_plugins), stringResource(R.string.plugin_search_placeholder)) {
                TextButton(onClick = onManagePlugins, modifier = Modifier.testTag("search-manage-plugins")) {
                    Text(stringResource(R.string.plugin_management))
                }
            }
        }
    }
}
