package app.semplice.player.design

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun LogScene(model: MainViewModel, bottom: Dp) {
    val context = LocalContext.current
    var generation by remember { mutableIntStateOf(0) }
    val log by produceState("", generation) { value = model.diagnostics.read() }
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            try { withContext(Dispatchers.IO) { requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(log.encodeToByteArray()) } } }
            catch (e: java.io.IOException) { model.showMessage(R.string.action_failed) }
        }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row {
            SmallAction({ save.launch("Semplice.log") }) { Text(stringResource(R.string.export_log)) }
            SmallAction({ scope.launch { model.diagnostics.clear(); generation++ } }) { Text(stringResource(R.string.clear_log)) }
        }
        Text(log, Modifier.verticalScroll(rememberScrollState()).padding(bottom = bottom + 8.dp), style = MaterialTheme.typography.caption)
    }
}
