package app.semplice.player.design

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.material.Checkbox
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Divider
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.downloads.DownloadStage
import app.semplice.player.plugins.BiliAction
import app.semplice.player.plugins.BILI_ID
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.BiliQuery
import app.semplice.player.plugins.biliSharedLink
import kotlinx.coroutines.delay
import app.semplice.player.plugins.bilibiliPage
import app.semplice.player.plugins.bilibiliSearchPage
import app.semplice.player.plugins.downloadKey

@Composable
internal fun SearchScene(model: MainViewModel, bottom: Dp, onDownloads: () -> Unit, onBack: () -> Unit, onManagePlugins: () -> Unit) {
    val preferences by model.settings.collectAsStateWithLifecycle()
    val browser = model.biliBrowser
    val view by browser.view.collectAsStateWithLifecycle()
    val remaining = remainingSearchCooldown(browser)
    val downloads by model.pluginDownloads.collectAsStateWithLifecycle()
    val completed = downloads.filter { it.state == DownloadStage.COMPLETE }.mapTo(hashSetOf()) { it.trackId }
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    var history by rememberSaveable { mutableStateOf(false) }
    var fallback by rememberSaveable { mutableStateOf<String?>(null) }
    var input by rememberSaveable { mutableStateOf(view.keyword) }
    var officialPage by rememberSaveable { mutableStateOf<String?>(null) }
    fun openOfficial(url: String) {
        if (!openOfficialBilibili(context, Uri.parse(url))) fallback = url
    }
    fun openInside(url: String) {
        if (android.webkit.WebView.getCurrentWebViewPackage() == null) openOfficial(url) else officialPage = url
    }
    fun submit(text: String) {
        focus.clearFocus()
        val shared = biliSharedLink(text)
        when {
            shared?.host == "b23.tv" -> openInside(shared.toString())
            shared != null -> { officialPage = null; input = shared.toString(); model.searchBilibili(input) }
            else -> model.searchBilibili(text)
        }
    }
    val pendingShare by model.pendingBiliInput.collectAsStateWithLifecycle()
    LaunchedEffect(pendingShare, preferences.bilibiliEnabled) {
        val link = pendingShare ?: return@LaunchedEffect
        input = link
        if (preferences.bilibiliEnabled) {
            model.pendingBiliInput.value = null
            submit(link)
        }
    }
    val search = { submit(input) }
    fallback?.let { BilibiliFallback(model, it) { fallback = null } }
    officialPage?.takeIf { preferences.bilibiliEnabled }?.let { url ->
        BiliOfficialSearch(url, { officialPage = null }, {
            officialPage = null
            submit(it)
        }, { openOfficial(url) })
        return
    }
    TopLine(stringResource(R.string.bili_name), onBack) {
        GlyphButton(Glyph.Clock, stringResource(R.string.search_history), { focus.clearFocus(); history = true },
            Modifier.testTag("search-history"))
        GlyphButton(Glyph.DownloadManager, stringResource(R.string.download_manager), onDownloads, Modifier.testTag("search-downloads"))
        GlyphButton(Glyph.Puzzle, stringResource(R.string.plugin_management), onManagePlugins, Modifier.testTag("search-plugins"))
    }
    if (history) SearchHistoryDialog(model, BILI_ID, { history = false }, preferences.bilibiliEnabled) {
        input = it
        submit(it)
        history = false
    }
    if (!preferences.bilibiliEnabled) {
        TrackedColumn(contentPadding = PaddingValues(top = 16.dp, bottom = bottom + 8.dp),
            modifier = Modifier.fillMaxWidth().testTag("search-placeholder")) {
            item {
                EmptyScene(Glyph.Search, stringResource(R.string.bili_name), stringResource(R.string.bili_disabled)) {
                    TextButton(onClick = onManagePlugins, modifier = Modifier.testTag("search-manage-plugins")) {
                        Text(stringResource(R.string.plugin_management))
                    }
                }
            }
        }
        return
    }
    OutlinedTextField(input, { input = it.take(2_048) },
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("bili-search-input"),
        label = { Text(stringResource(R.string.bili_search_hint)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { search() }),
        trailingIcon = {
            Row {
                GlyphButton(Glyph.Close, stringResource(R.string.clear_search), {
                    input = ""; browser.clear(); focus.clearFocus()
                }, Modifier.testTag("bili-search-clear"), enabled = input.isNotEmpty() || view.submitted)
                GlyphButton(Glyph.Search, stringResource(R.string.nav_search), search,
                    modifier = Modifier.testTag("bili-search-submit"), enabled = input.isNotBlank())
            }
        }, visualTransformation = scriptInput()
    )
    TrackedColumn(contentPadding = PaddingValues(top = 5.dp, bottom = bottom + 12.dp),
        modifier = Modifier.fillMaxWidth().testTag("bili-search-results")) {
        view.videoId?.let { id ->
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { browser.back() }) { Text(stringResource(R.string.bili_new_search)) }
                    TextButton(onClick = {
                        openOfficial(bilibiliPage(id, view.focusedPart).toString())
                    }) { Text(stringResource(R.string.bili_open_original)) }
                }
            }
        }
        if (remaining > 0 && view.videoId == null && (view.submitted || input.isNotBlank())) item {
            Text(stringResource(R.string.bili_cooldown, (remaining + 999L) / 1000L),
                Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("bili-search-cooldown"), color = supportingColor())
        }
        if (view.stale) item {
            Text(stringResource(R.string.search_cached_offline), Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
        view.issue?.let { issue ->
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(stringResource(issue.label), color = MaterialTheme.colors.error)
                    if (issue in setOf(PluginIssue.NETWORK, PluginIssue.LIMIT, PluginIssue.VERIFY, PluginIssue.PROTOCOL)) {
                        TextButton(onClick = browser::retry, enabled = remaining == 0L || view.videoId != null) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                    if (view.keyword.isNotBlank() && issue != PluginIssue.DISABLED) {
                        TextButton(onClick = { openInside(bilibiliSearchPage(view.keyword).toString()) },
                            modifier = Modifier.testTag("bili-in-app-search")) {
                            Text(stringResource(R.string.bili_official_search))
                        }
                        TextButton(onClick = { openOfficial(bilibiliSearchPage(view.keyword).toString()) },
                            modifier = Modifier.testTag("bili-official-search")) {
                            Text(stringResource(R.string.bili_open_search))
                        }
                    }
                }
            }
        }
        if (view.videoId == null) {
            items(view.results, key = { it.sourceId }) { hit ->
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { browser.open(hit.sourceId, BiliAction.PLAY) }
                    .padding(start = 20.dp, end = 8.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    SearchArtwork(model, hit.artwork?.toString())
                    SearchTrackText(hit.title, hit.artist, hit.durationMs, Modifier.weight(1f).padding(start = 12.dp))
                    GlyphButton(Glyph.Download, stringResource(R.string.bili_track_download),
                        { browser.open(hit.sourceId, BiliAction.DOWNLOAD) })
                }
                Divider()
            }
        } else {
            val parts = if (view.focusedPart == null) view.parts else view.parts.sortedBy { it.part != view.focusedPart }
            items(parts, key = { it.id.downloadKey() }) { track ->
                val downloaded = track.id.downloadKey() in completed
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .background(if (track.part == view.focusedPart) LocalDecorativeAccent.current.copy(alpha = .12f)
                            else Color.Transparent)
                        .padding(start = 20.dp, end = 8.dp, top = 5.dp, bottom = 5.dp)
                        .testTag("bili-part-${track.part}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val label = if (view.parts.size > 1) stringResource(R.string.bili_part, track.part) else track.artist
                    SearchTrackText(track.title, label, track.durationMs, Modifier.weight(1f))
                    GlyphButton(Glyph.Play, stringResource(R.string.play), { model.biliAction(track, BiliAction.PLAY) })
                    GlyphButton(if (downloaded) Glyph.Check else Glyph.Download,
                        stringResource(if (downloaded) R.string.bili_downloaded else R.string.bili_track_download),
                        { model.biliAction(track, BiliAction.DOWNLOAD) })
                }
                Divider()
            }
        }
        if (view.loading) item {
            Column(Modifier.padding(16.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.bili_loading), Modifier.padding(top = 8.dp), color = supportingColor())
            }
        }
        if (view.nextPage != null && !view.loading && view.issue == null && remaining == 0L) item {
            TextButton(onClick = browser::more, modifier = Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.bili_more))
            }
        }
        if (view.results.isEmpty() && view.parts.isEmpty() && !view.loading && view.issue == null) item {
            EmptyScene(Glyph.Search, stringResource(if (view.submitted) R.string.bili_no_results else R.string.bili_search_prompt))
        }
    }
}

@Composable
internal fun remainingSearchCooldown(browser: app.semplice.player.plugins.SourceBrowser): Long {
    val cooldown by browser.cooldown.collectAsStateWithLifecycle()
    var remaining by remember(browser) { mutableLongStateOf(0L) }
    LaunchedEffect(cooldown) {
        do {
            remaining = browser.cooldownRemaining()
            if (remaining <= 0) break
            delay(minOf(remaining, 1000L))
        } while (true)
    }
    return remaining
}

@Composable
internal fun SearchHistoryDialog(model: MainViewModel, provider: String, close: () -> Unit, canSearch: Boolean, run: (String) -> Unit) {
    val rows by remember(provider) { model.searchHistory(provider) }.collectAsStateWithLifecycle(emptyList())
    val total by model.searchHistoryCount.collectAsStateWithLifecycle(0)
    val scope = rememberCoroutineScope()
    var clear by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(emptyList<String>()) }
    GlassAlert(onDismissRequest = close, title = { Text(stringResource(R.string.search_history)) },
        text = {
            TrackedColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).testTag("search-history-list")) {
                item {
                    TextButton(onClick = { clear = true }, enabled = total > 0,
                        modifier = Modifier.testTag("search-history-clear-all")) { Text(stringResource(R.string.clear_history)) }
                }
                if (rows.isEmpty()) item { Text(stringResource(R.string.search_history_empty)) }
                items(rows, key = { it.key }) { row ->
                    val checked = row.key in selected
                    val toggle = { selected = if (checked) selected - row.key else selected + row.key }
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(enabled = editing || canSearch) { if (editing) toggle() else run(row.text) },
                        verticalAlignment = Alignment.CenterVertically) {
                        if (editing) Checkbox(checked, { toggle() }, Modifier.testTag("search-history-select:" + row.key))
                        Text(row.text, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {
            if (editing) {
                PillAction({
                    model.deleteSearchHistory(provider, selected.toSet())
                    selected = emptyList()
                    editing = false
                }, Modifier.testTag("search-history-delete"), enabled = selected.isNotEmpty()) {
                    Text(stringResource(R.string.delete_records))
                }
            } else {
                PillAction({ editing = true }, Modifier.testTag("search-history-edit"), enabled = rows.isNotEmpty()) {
                    Text(stringResource(R.string.select_records))
                }
            }
        },
        dismissButton = { PillAction(close) { Text(stringResource(R.string.done)) } })
    if (clear) ConfirmDialog(stringResource(R.string.clear_history), stringResource(R.string.search_clear_all_hint),
        onClose = { clear = false }, confirm = {
            clear = false
            scope.launch {
                try {
                    model.clearSearchHistory()
                    selected = emptyList()
                    editing = false
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    model.showMessage(R.string.action_failed)
                }
            }
        })
}

@Composable
internal fun SearchArtwork(model: MainViewModel, url: String?, modifier: Modifier = Modifier.size(88.dp, 50.dp)) {
    key(url) {
        val bitmap by produceState<Bitmap?>(null) { value = url?.let { model.biliArtwork.load(it) } }
        CoverImage(bitmap, modifier.clip(RoundedCornerShape(6.dp)))
    }
}

@Composable
internal fun SearchTrackText(title: String, artist: String, time: Long, modifier: Modifier) {
    Column(modifier.padding(end = 8.dp)) {
        Text(title, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val secondary = listOf(artist, formatTime(time).takeIf { time > 0 }.orEmpty())
            .filter(String::isNotBlank).joinToString(" · ")
        if (secondary.isNotBlank()) Text(secondary, style = MaterialTheme.typography.caption, color = supportingColor())
    }
}

internal val PluginIssue.label get() = when (this) {
    PluginIssue.INVALID -> R.string.bili_invalid
    PluginIssue.RESTRICTED -> R.string.bili_restricted
    PluginIssue.VERIFY -> R.string.bili_verification
    PluginIssue.LIMIT -> R.string.bili_limited
    PluginIssue.UNAVAILABLE -> R.string.bili_unavailable
    PluginIssue.NETWORK -> R.string.bili_network
    PluginIssue.PROTOCOL -> R.string.bili_protocol
    PluginIssue.DISABLED -> R.string.bili_disabled
}
