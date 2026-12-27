package app.semplice.player.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.PublishedDownload
import app.semplice.player.downloads.CoverCandidate
import app.semplice.player.downloads.CoverStatus
import app.semplice.player.downloads.coverStatus
import kotlinx.coroutines.CancellationException

@Composable
internal fun SourcePictureStatus(row: PublishedDownload) {
    val label = when (row.coverStatus) {
        CoverStatus.UNKNOWN -> R.string.cover_unknown
        CoverStatus.DISABLED -> R.string.cover_disabled
        CoverStatus.PENDING -> R.string.cover_pending
        CoverStatus.EMBEDDED -> R.string.cover_ok
        CoverStatus.LOCAL -> R.string.cover_saved
        CoverStatus.FAILED -> R.string.source_cover_failed
        CoverStatus.CUSTOM -> R.string.cover_custom
    }
    ScriptText(stringResource(label), color = if (row.coverStatus == CoverStatus.FAILED)
        MaterialTheme.colors.error else supportingColor(), style = MaterialTheme.typography.caption)
}

@Composable
internal fun DownloadPictureChecks(model: MainViewModel, publications: List<PublishedDownload>) {
    var checking by remember { mutableStateOf<List<PublishedDownload>?>(null) }
    val pending = publications.count { it.coverStatus == CoverStatus.PENDING }
    val failed = publications.count { it.coverStatus == CoverStatus.FAILED }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PillAction({ checking = publications }, Modifier.weight(1f, fill = false).testTag("check-source-covers")) {
            ScriptText(stringResource(R.string.cover_rescan))
        }
        if (pending + failed > 0) ScriptText(stringResource(R.string.cover_waiting_total, pending, failed),
            style = MaterialTheme.typography.caption, color = supportingColor())
    }
    checking?.let { snapshot -> CoverReview(model, snapshot) { checking = null } }
}

@Composable
private fun CoverReview(model: MainViewModel, snapshot: List<PublishedDownload>, close: () -> Unit) {
    var checked by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var candidates by remember { mutableStateOf<List<CoverCandidate>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(snapshot) {
        try { candidates = model.downloadCovers.preview(snapshot) { checked = it } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val items = candidates.orEmpty()
    GlassAlert(close, title = { ScriptText(stringResource(R.string.cover_review_title)) }, text = {
        Column {
            when {
                failed -> ScriptText(stringResource(R.string.action_failed))
                candidates == null -> {
                    LinearProgressIndicator(checked.toFloat() / snapshot.size.coerceAtLeast(1), Modifier.fillMaxWidth())
                    ScriptText(stringResource(R.string.cover_review_count, checked, snapshot.size))
                }
                items.isEmpty() -> ScriptText(stringResource(R.string.cover_review_empty))
                else -> {
                    ScriptText(stringResource(R.string.cover_review_note), style = MaterialTheme.typography.body2)
                    val all = selected.size == items.size
                    SmallAction({ selected = if (all) emptySet() else items.mapTo(hashSetOf()) { it.row.trackKey } },
                        Modifier.testTag("cover-select-all")) {
                        ScriptText(stringResource(if (all) R.string.cover_unmark_all else R.string.cover_mark_all))
                    }
                    TrackedColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                        items(items, key = { it.row.trackKey }) { item ->
                            val id = item.row.trackKey
                            val toggle = { selected = if (id in selected) selected - id else selected + id }
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = toggle),
                                verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(id in selected, { toggle() })
                                val url by produceState(item.preview, item) {
                                    if (value == null) value = model.downloadCovers.previewUrl(item)
                                }
                                SearchArtwork(model, url, Modifier.size(40.dp))
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    ScriptText(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    ScriptText(listOf(item.row.sourceId.removePrefix("plugin:"), item.artist)
                                        .filter(String::isNotBlank).joinToString(" · "), color = supportingColor(),
                                        style = MaterialTheme.typography.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        if (items.isNotEmpty()) PillAction({
            model.repairDownloadCovers(items.filter { it.row.trackKey in selected }); close()
        }, Modifier.testTag("confirm-cover-repair"), enabled = selected.isNotEmpty()) {
            ScriptText(stringResource(R.string.cover_restore_selected, selected.size))
        }
    }, dismissButton = {
        SmallAction(close) { ScriptText(stringResource(if (candidates != null && items.isEmpty()) R.string.done else R.string.cancel)) }
    })
}
