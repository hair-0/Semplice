package app.semplice.player.design

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.BuildConfig
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.AppSettings

@Composable
internal fun SettingsScene(
    model: MainViewModel, settings: AppSettings, bottom: Dp, onBack: () -> Unit,
    onPermissions: () -> Unit, onImport: () -> Unit,
) {
    TopLine(stringResource(R.string.settings), onBack)
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        item {
            SectionLabel(stringResource(R.string.appearance))
            SwitchRow(stringResource(R.string.glass),
                stringResource(if (Build.VERSION.SDK_INT >= 33) R.string.glass_description else R.string.glass_unsupported),
                settings.glass && Build.VERSION.SDK_INT >= 33, Build.VERSION.SDK_INT >= 33,
                { model.setGlass(it) }, "setting-glass")
            SwitchRow(stringResource(R.string.dynamic_color),
                stringResource(if (Build.VERSION.SDK_INT >= 31) R.string.dynamic_color_description else R.string.dynamic_unavailable),
                settings.dynamicColor, Build.VERSION.SDK_INT >= 31, { model.setDynamicColor(it) }, "setting-dynamic")
        }
        item {
            Divider(Modifier.padding(horizontal = 20.dp))
            SectionLabel(stringResource(R.string.local_storage))
            Text(stringResource(R.string.storage_help), Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.body2, color = supportingColor())
            TextButton(onClick = onPermissions, modifier = Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.permissions_settings))
            }
            TextButton(onClick = onImport, modifier = Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.import_audio))
            }
        }
        item {
            Divider(Modifier.padding(horizontal = 20.dp))
            SectionLabel(stringResource(R.string.about))
            Text(stringResource(R.string.version_name, BuildConfig.VERSION_NAME),
                Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.body2)
        }
    }
}

@Composable
private fun SectionLabel(title: String) {
    Text(title, Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp),
        color = MaterialTheme.colors.primary, style = MaterialTheme.typography.subtitle1)
}

@Composable
private fun SwitchRow(
    title: String, detail: String, checked: Boolean, enabled: Boolean, onChecked: (Boolean) -> Unit, tag: String,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChecked)
            .testTag(tag).padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.subtitle1)
            Text(detail, color = supportingColor(), style = MaterialTheme.typography.body2)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
