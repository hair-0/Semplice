package app.semplice.player.design

import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.Divider
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.downloads.DownloadError
import app.semplice.player.downloads.DownloadStage

@Composable
internal fun DownloadsScene(model: MainViewModel, bottom: Dp) {
    val tasks by model.pluginDownloads.collectAsStateWithLifecycle()
    val config by model.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LazyColumn(contentPadding = PaddingValues(top = 6.dp, bottom = bottom + 8.dp),
        modifier = Modifier.fillMaxWidth().testTag("plugin-downloads")) {
        if (tasks.isEmpty()) item { EmptyScene(Glyph.Download, stringResource(R.string.download_empty)) }
        items(tasks, key = { it.trackId }) { task ->
            val state = task.state
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 9.dp)) {
                Text(task.title, style = MaterialTheme.typography.subtitle1)
                if (task.artist.isNotEmpty()) Text(task.artist, color = supportingColor(), style = MaterialTheme.typography.caption)
                val status = when (state) {
                    DownloadStage.QUEUED -> R.string.download_queued
                    DownloadStage.DOWNLOADING -> R.string.download_active
                    DownloadStage.FINISHING -> R.string.download_finishing
                    DownloadStage.COMPLETE -> R.string.bili_downloaded
                    DownloadStage.CANCELLED -> R.string.download_cancelled
                    DownloadStage.FAILED -> when (task.error) {
                        DownloadError.RATE_LIMITED.name -> R.string.bili_limited
                        DownloadError.STORAGE.name -> R.string.download_storage
                        DownloadError.INVALID_AUDIO.name -> R.string.download_invalid_audio
                        DownloadError.FILE_LIMIT.name -> R.string.download_size_limit
                        DownloadError.SOURCE_UNAVAILABLE.name -> R.string.bili_unavailable
                        else -> R.string.download_failed
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(status), Modifier.weight(1f), style = MaterialTheme.typography.body2, color = supportingColor())
                    when (state) {
                        DownloadStage.QUEUED, DownloadStage.DOWNLOADING ->
                            TextButton(onClick = { model.cancelDownload(task) }) { Text(stringResource(R.string.cancel)) }
                        DownloadStage.FAILED, DownloadStage.CANCELLED ->
                            TextButton(onClick = { model.retryDownload(task) }, enabled = config.bilibiliEnabled) { Text(stringResource(R.string.retry)) }
                        DownloadStage.COMPLETE ->
                            TextButton(onClick = { model.playDownload(task) }) { Text(stringResource(R.string.play)) }
                        DownloadStage.FINISHING -> Unit
                    }
                }
                if (state == DownloadStage.DOWNLOADING) {
                    if (task.total > 0) {
                        LinearProgressIndicator((task.received.toDouble() / task.total).toFloat().coerceIn(0f, 1f),
                            Modifier.fillMaxWidth())
                        Text(stringResource(R.string.update_downloading, Formatter.formatFileSize(context, task.received),
                            Formatter.formatFileSize(context, task.total)), Modifier.padding(top = 5.dp),
                            style = MaterialTheme.typography.caption)
                    } else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            Divider()
        }
    }
}
