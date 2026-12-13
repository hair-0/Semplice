package app.semplice.player.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.plugins.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun YouTubeScene(model: MainViewModel, bottom: Dp, back: () -> Unit, manage: () -> Unit, downloads: () -> Unit) {
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val enabled = LocalStyleSettings.current.youtubeEnabled
    val browser = model.youtubeBrowser
    val view by browser.view.collectAsStateWithLifecycle()
    val remaining = remainingSearchCooldown(browser)
    var input by rememberSaveable { mutableStateOf(view.keyword) }
    var history by rememberSaveable { mutableStateOf(false) }
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    val scope = rememberCoroutineScope()
    fun submit(term: String) {
        if (term.isBlank()) return
        focus.clearFocus()
        input = term.trim()
        model.rememberYoutubeQuery(input)
        browser.search(input)
    }
    TopLine(stringResource(R.string.youtube_name), back) {
        GlyphButton(Glyph.DownloadManager, stringResource(R.string.download_manager), downloads)
        GlyphButton(Glyph.Clock, stringResource(R.string.search_history), { focus.clearFocus(); history = true })
    }
    if (history) SearchHistoryDialog(model, YOUTUBE_ID, { history = false }, enabled) { history = false; submit(it) }
    if (!enabled) {
        EmptyScene(Glyph.Play, stringResource(R.string.youtube_name), stringResource(R.string.enable_module)) {
            TextButton(manage) { Text(stringResource(R.string.plugin_management)) }
        }
        return
    }
    fun action(id: String, action: BiliAction) {
        scope.launch {
            try { model.biliAction(model.youtube.tracks(id).first(), action) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { model.showMessage((e as? PluginFailure)?.issue?.youtubeLabel ?: R.string.no_public_stream) }
        }
    }
    OutlinedTextField(input, { input = it.take(250) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        singleLine = true, label = { Text("YouTube") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit(input) }), trailingIcon = { Row {
            GlyphButton(Glyph.Close, stringResource(R.string.clear_search), { input = ""; browser.clear(); focus.clearFocus() })
            GlyphButton(Glyph.Search, stringResource(R.string.nav_search), { submit(input) })
        } })
    if (view.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    TrackedColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        if (view.stale) item { Text(stringResource(R.string.search_cached_offline), Modifier.padding(12.dp)) }
        if (remaining > 0) item { Text(stringResource(R.string.bili_cooldown, (remaining + 999L) / 1000L), Modifier.padding(12.dp)) }
        view.issue?.let { issue ->
            item {
                Text(stringResource(issue.youtubeLabel), Modifier.padding(12.dp))
                Row {
                    TextButton(browser::retry, enabled = remaining == 0L) { Text(stringResource(R.string.retry)) }
                    TextButton({
                        runCatching { links.openUri(youtubeSearchPage(view.keyword).toString()) }.onFailure { model.showMessage(R.string.action_failed) }
                    }) { Text(stringResource(R.string.open_on_youtube)) }
                }
            }
        }
        if (view.submitted && view.results.isEmpty() && !view.loading && view.issue == null) item {
            EmptyScene(Glyph.Search, stringResource(R.string.bili_no_results))
        }
        items(view.results, key = { it.sourceId }) { row ->
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { action(row.sourceId, BiliAction.PLAY) }
                .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                SearchArtwork(model, row.artwork?.toString())
                SearchTrackText(row.title, row.artist, row.durationMs, Modifier.weight(1f).padding(start = 12.dp))
                GlyphButton(Glyph.External, stringResource(R.string.open_on_youtube), {
                    runCatching { links.openUri(youtubePage(row.sourceId).toString()) }.onFailure { model.showMessage(R.string.action_failed) }
                })
                GlyphButton(Glyph.Download, stringResource(R.string.bili_track_download), { action(row.sourceId, BiliAction.DOWNLOAD) })
            }
        }
        if (view.nextPage != null && view.issue == null) item {
            TextButton(browser::more, enabled = !view.loading && remaining == 0L) { Text(stringResource(R.string.more)) }
        }
    }
}


private val PluginIssue.youtubeLabel get() = when (this) {
    PluginIssue.NETWORK -> R.string.youtube_search_network
    PluginIssue.LIMIT, PluginIssue.VERIFY -> R.string.youtube_search_limited
    PluginIssue.PROTOCOL -> R.string.youtube_search_protocol
    PluginIssue.INVALID -> R.string.youtube_invalid_link
    PluginIssue.RESTRICTED -> R.string.bili_restricted
    PluginIssue.UNAVAILABLE -> R.string.youtube_unavailable
    PluginIssue.DISABLED -> R.string.enable_module
}
