package app.semplice.player.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.downloads.CommonsRecording
import app.semplice.player.downloads.DownloadTask
import kotlinx.coroutines.CancellationException

@Composable
internal fun CommonsCopyDialog(model: MainViewModel, task: DownloadTask, close: () -> Unit) {
    var copies by remember(task.token) { mutableStateOf<List<CommonsRecording>?>(null) }
    var failed by remember(task.token) { mutableStateOf(false) }
    var request by remember { mutableIntStateOf(0) }
    var selected by remember { mutableIntStateOf(0) }
    LaunchedEffect(task.token, request) {
        failed = false
        try { copies = model.commonsCopies(task) } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
    }
    val copy = copies?.getOrNull(selected)
    GlassAlert(onDismissRequest = close, title = { Text(stringResource(R.string.commons_lookup)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            when {
                failed -> Text(stringResource(R.string.commons_error))
                copies == null -> LinearProgressIndicator()
                copy == null -> Text(stringResource(R.string.commons_no_copy))
                else -> {
                    if (copies.orEmpty().size > 1) copies.orEmpty().forEachIndexed { i, item ->
                        ChoicePill(item.title, selected == i, { selected = i }, Modifier.fillMaxWidth())
                    }
                    Text(copy.title, style = MaterialTheme.typography.subtitle1)
                    Text(copy.artist); Text(copy.license); Text(copy.page)
                }
            }
        }
    }, confirmButton = {
        if (copy != null) PillAction(onClick = { model.downloadCommons(task, copy); close() }) { Text(stringResource(R.string.commons_save)) }
        else if (failed) SmallAction(onClick = { request++ }) { Text(stringResource(R.string.retry)) }
    }, dismissButton = { SmallAction(onClick = close) { Text(stringResource(R.string.cancel)) } })
}
