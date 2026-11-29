package app.semplice.player.design

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.downloads.DownloadError
import app.semplice.player.downloads.DownloadStage
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.library.TrackSelection
import app.semplice.player.sources.CatalogItem
import app.semplice.player.sources.SourceSummary
import kotlinx.coroutines.delay

@Composable
internal fun SearchScene(
    model: MainViewModel, playingId: String?, sourcesMode: Boolean, sourceId: String, bottom: Dp,
    onMode: (Boolean) -> Unit, onSource: (String) -> Unit,
) {
    val sources by model.catalog.sources.collectAsStateWithLifecycle(emptyList())
    val actualSource = sourceId.takeIf { id -> sources.any { it.id == id } }.orEmpty()
    val keyboard = LocalSoftwareKeyboardController.current
    var localText by rememberSaveable { mutableStateOf("") }
    var sourcesText by rememberSaveable { mutableStateOf("") }
    val text = if (sourcesMode) sourcesText else localText
    var query by remember { mutableStateOf(text) }
    val update: (String) -> Unit = { input ->
        if (sourcesMode) sourcesText = input.take(240) else localText = input.take(240)
    }
    LaunchedEffect(text, sourcesMode) { delay(200); query = text.trim() }

    val header: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        item("search-header") {
            SectionTitle(stringResource(R.string.search_eyebrow), stringResource(R.string.nav_search))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChoicePill(stringResource(R.string.filter_local), !sourcesMode, { onMode(false) }, Modifier.testTag("search-local"))
                ChoicePill(stringResource(R.string.filter_sources), sourcesMode, { onMode(true) }, Modifier.testTag("search-sources"))
            }
        }
        item("search-field") {
            OutlinedTextField(
                value = text, onValueChange = update,
                placeholder = { Text(stringResource(if (sourcesMode) R.string.source_search_hint else R.string.search_hint)) },
                leadingIcon = { GlyphIcon(Glyph.Search) },
                trailingIcon = if (text.isEmpty()) null else ({
                    GlyphButton(Glyph.Close, stringResource(R.string.clear_search), { update(""); query = "" })
                }),
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).testTag("search-field"),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { query = text.trim(); keyboard?.hide() }),
            )
            if (sourcesMode && sources.isNotEmpty()) SourcePicker(sources, actualSource, onSource)
        }
    }
    if (sourcesMode) CatalogResults(model, actualSource, query, bottom, sources.isEmpty(), header)
    else SongList(model, TrackSelection(query = query), playingId, bottom,
        R.string.no_results, R.string.no_results_detail, header = header)
}

@Composable
private fun SourcePicker(sources: List<SourceSummary>, active: String, onSelect: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 14.dp)) {
        TextButton(onClick = { visible = true }) {
            Text(sources.find { it.id == active }?.name ?: stringResource(R.string.all_sources),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            GlyphIcon(Glyph.Down, size = 17.dp)
        }
        DropdownMenu(visible, { visible = false }) {
            DropdownMenuItem({ onSelect(""); visible = false }) { Text(stringResource(R.string.all_sources)) }
            sources.forEach { source ->
                DropdownMenuItem({ onSelect(source.id); visible = false }) { Text(source.name) }
            }
        }
    }
}

@Composable
private fun CatalogResults(
    model: MainViewModel, id: String, query: String, bottom: Dp, noSources: Boolean,
    header: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val results = remember(id, query) { model.catalog.search(id, query) }.collectAsLazyPagingItems()
    val tasks by model.downloads.collectAsStateWithLifecycle()
    val downloads = remember(tasks) { tasks.associateBy { it.sourceId to it.trackId } }
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        header()
        if (results.itemCount == 0 && results.loadState.refresh is LoadState.NotLoading) item {
            EmptyScene(Glyph.Source,
                stringResource(if (noSources) R.string.source_empty else R.string.no_results),
                stringResource(if (noSources) R.string.source_empty_detail else R.string.no_results_detail))
        }
        items(results.itemCount, key = results.itemKey { it.sourceId + ":" + it.id }) { position ->
            val item = results[position] ?: return@items
            val task = downloads[item.sourceId to item.id]
            CatalogResultRow(item, task) { model.download(item, task) }
        }
        val load = if (results.loadState.refresh is LoadState.NotLoading) results.loadState.append else results.loadState.refresh
        pageLoadState(load, results::retry)
    }
}

@Composable
private fun CatalogResultRow(item: CatalogItem, task: DownloadTask?, onAction: () -> Unit) {
    val state = task?.state
    val active = state in setOf(DownloadStage.QUEUED, DownloadStage.DOWNLOADING, DownloadStage.FINISHING)
    val completed = state == DownloadStage.COMPLETE
    val failed = state == DownloadStage.FAILED || state == DownloadStage.CANCELLED
    Row(Modifier.fillMaxWidth().heightIn(min = 67.dp).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(Glyph.Music, tint = MaterialTheme.colors.primary, size = 22.dp)
        Column(Modifier.weight(1f).padding(horizontal = 13.dp, vertical = 7.dp)) {
            Text(item.title, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(item.artist, item.sourceName).filter(String::isNotBlank).joinToString("  ·  "),
                style = MaterialTheme.typography.caption, color = supportingColor())
            if (active && task != null) {
                Text(stringResource(task.state.label), style = MaterialTheme.typography.caption, color = MaterialTheme.colors.primary)
            }
        }
        GlyphButton(
            when { completed -> Glyph.Play; failed -> Glyph.Reload; else -> Glyph.Download },
            stringResource(when { completed -> R.string.download_play; failed -> R.string.retry; else -> R.string.download }),
            onAction, modifier = Modifier.testTag("download:" + item.id), enabled = !active,
            tint = MaterialTheme.colors.primary,
        )
    }
    Divider(Modifier.padding(start = 55.dp), color = MaterialTheme.colors.onSurface.copy(alpha = .08f))
}

@Composable
internal fun SourcesScene(model: MainViewModel, bottom: Dp, onDownloads: () -> Unit, onBrowse: (String) -> Unit) {
    val sources by model.catalog.sources.collectAsStateWithLifecycle(emptyList())
    val tasks by model.downloads.collectAsStateWithLifecycle()
    val isImporting by model.importing.collectAsStateWithLifecycle()
    val active = tasks.count { it.state in setOf(DownloadStage.QUEUED, DownloadStage.DOWNLOADING, DownloadStage.FINISHING) }
    var urlDialog by rememberSaveable { mutableStateOf(false) }
    var removeId by rememberSaveable { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { model.importSource(it) }
    }
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        item {
            SectionTitle(stringResource(R.string.sources_eyebrow), stringResource(R.string.nav_sources),
                stringResource(R.string.sources_intro))
            Surface(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                elevation = 1.dp, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
                    Text(stringResource(R.string.source_help), style = MaterialTheme.typography.body2, color = supportingColor())
                    TextButton(enabled = !isImporting, onClick = {
                        picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                    }) {
                        GlyphIcon(Glyph.Import, size = 18.dp)
                        Text(stringResource(R.string.source_file), Modifier.padding(start = 9.dp))
                    }
                    TextButton(enabled = !isImporting, onClick = { urlDialog = true }) {
                        GlyphIcon(Glyph.Source, size = 18.dp)
                        Text(stringResource(R.string.source_url), Modifier.padding(start = 9.dp))
                    }
                    TextButton(enabled = !isImporting, onClick = { model.importDemo() }, modifier = Modifier.testTag("demo-source")) {
                        GlyphIcon(Glyph.Plus, size = 18.dp)
                        Text(stringResource(R.string.source_demo), Modifier.padding(start = 9.dp))
                    }
                    if (isImporting) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onDownloads).testTag("downloads-route")
                    .padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                GlyphIcon(Glyph.Download, tint = MaterialTheme.colors.primary)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(stringResource(R.string.downloads), style = MaterialTheme.typography.subtitle1)
                    if (active > 0) Text(pluralStringResource(R.plurals.downloads_active, active, active),
                        style = MaterialTheme.typography.caption)
                }
                GlyphIcon(Glyph.Forward, tint = supportingColor(), size = 18.dp)
            }
            Divider(Modifier.padding(horizontal = 20.dp))
            Text(stringResource(R.string.sources_installed), Modifier.padding(start = 20.dp, top = 14.dp, bottom = 6.dp),
                style = MaterialTheme.typography.subtitle1)
        }
        if (sources.isEmpty()) item {
            EmptyScene(Glyph.Source, stringResource(R.string.source_empty), stringResource(R.string.source_empty_detail))
        }
        items(sources, key = { it.id }) { item ->
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.Source, tint = MaterialTheme.colors.primary, size = 21.dp)
                Column(Modifier.weight(1f).clickable(onClickLabel = stringResource(R.string.search_in_source)) { onBrowse(item.id) }
                    .padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(item.name, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(pluralStringResource(R.plurals.track_count, item.count, item.count),
                        style = MaterialTheme.typography.caption, color = supportingColor())
                }
                GlyphButton(Glyph.Trash, stringResource(R.string.source_remove), { removeId = item.id })
            }
        }
    }
    if (urlDialog) InputDialog(stringResource(R.string.source_url), stringResource(R.string.source_url_label),
        stringResource(R.string.import_button), maxLength = 4096, onClose = { urlDialog = false },
        onSubmit = { urlDialog = false; model.importSource(it) })
    if (removeId.isNotEmpty()) ConfirmDialog(stringResource(R.string.source_remove),
        stringResource(R.string.source_remove_body), onClose = { removeId = "" },
        confirm = { model.removeSource(removeId); removeId = "" })
}

@Composable
internal fun DownloadsScene(model: MainViewModel, bottom: Dp, onBack: () -> Unit) {
    val tasks by model.downloads.collectAsStateWithLifecycle()
    TopLine(stringResource(R.string.downloads), onBack)
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        if (tasks.isEmpty()) item {
            EmptyScene(Glyph.Download, stringResource(R.string.downloads_empty), stringResource(R.string.downloads_empty_detail))
        }
        items(tasks, key = { it.sourceId + ":" + it.trackId }) { task ->
            Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 6.dp)) {
                    Text(task.title, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(task.state.label), style = MaterialTheme.typography.body2, color = supportingColor())
                    if (task.state == DownloadStage.FAILED) Text(stringResource(task.errorLabel), style = MaterialTheme.typography.caption)
                    if (task.state == DownloadStage.DOWNLOADING || task.state == DownloadStage.FINISHING) {
                        Spacer(Modifier.height(8.dp))
                        val bar = Modifier.fillMaxWidth().padding(end = 12.dp)
                        if (task.total > 0 && task.state == DownloadStage.DOWNLOADING) {
                            LinearProgressIndicator((task.received.toFloat() / task.total).coerceIn(0f, 1f), bar)
                        } else LinearProgressIndicator(bar)
                    }
                }
                when (task.state) {
                    DownloadStage.QUEUED, DownloadStage.DOWNLOADING ->
                        GlyphButton(Glyph.Close, stringResource(R.string.download_cancel), { model.cancel(task) })
                    DownloadStage.CANCELLED, DownloadStage.FAILED ->
                        GlyphButton(Glyph.Reload, stringResource(R.string.retry), { model.retry(task) })
                    DownloadStage.COMPLETE ->
                        GlyphButton(Glyph.Play, stringResource(R.string.download_play), { model.playDownload(task) })
                    DownloadStage.FINISHING -> Unit
                }
            }
            Divider(Modifier.padding(horizontal = 20.dp))
        }
    }
}

private val DownloadStage.label: Int get() = when (this) {
    DownloadStage.QUEUED -> R.string.download_queued
    DownloadStage.DOWNLOADING -> R.string.download_running
    DownloadStage.FINISHING -> R.string.download_finishing
    DownloadStage.COMPLETE -> R.string.download_complete
    DownloadStage.FAILED -> R.string.download_failed
    DownloadStage.CANCELLED -> R.string.download_cancelled
}
private val DownloadTask.errorLabel: Int get() = when (error) {
    DownloadError.SERVER.name -> R.string.download_server_error
    DownloadError.RATE_LIMITED.name -> R.string.download_rate_limited
    DownloadError.INVALID_AUDIO.name -> R.string.download_invalid_audio
    DownloadError.FILE_LIMIT.name -> R.string.download_too_large
    DownloadError.STORAGE.name -> R.string.download_storage_error
    else -> R.string.download_transfer_error
}
