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
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.plugins.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun YouTubeScene(model: MainViewModel, bottom: Dp, back: () -> Unit, manage: () -> Unit) {
    val enabled = LocalStyleSettings.current.youtubeEnabled
    var input by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var history by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var request by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var next by remember { mutableStateOf<Int?>(null) }
    var rows by remember { mutableStateOf(emptyList<PluginSearchResult>()) }
    var issue by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    fun submit(term: String) {
        if (term.isBlank()) return
        input = term.trim(); query = input; rows = emptyList(); page = 1; next = null; request++
        model.rememberYoutubeQuery(input)
    }
    TopLine(stringResource(R.string.youtube_name), back) {
        GlyphButton(Glyph.Clock, stringResource(R.string.search_history), { history = true })
    }
    if (history) SearchHistoryDialog(model, YOUTUBE_ID, { history = false }, enabled) { history = false; submit(it) }
    if (!enabled) {
        EmptyScene(Glyph.Play, stringResource(R.string.youtube_name), stringResource(R.string.enable_module)) {
            TextButton(manage) { Text(stringResource(R.string.plugin_management)) }
        }
        return
    }
    LaunchedEffect(query, page, request) {
        if (query.isBlank()) { busy = false; return@LaunchedEffect }
        busy = true; issue = 0
        try {
            val data = model.youtube.search(query, page)
            rows = ((if (page == 1) emptyList() else rows) + data.results).distinctBy { it.sourceId }
            next = data.nextPage
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { issue = (e as? PluginFailure)?.issue?.label ?: R.string.failed_playback }
        finally { busy = false }
    }
    fun action(id: String, action: BiliAction) {
        scope.launch {
            try { model.biliAction(model.youtube.tracks(id).first(), action) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { issue = (e as? PluginFailure)?.issue?.label ?: R.string.no_public_stream }
        }
    }
    OutlinedTextField(input, { input = it.take(250) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        singleLine = true, label = { Text("YouTube") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit(input) }), trailingIcon = { Row {
            GlyphButton(Glyph.Close, stringResource(R.string.clear_search), { input = ""; query = ""; rows = emptyList(); issue = 0; next = null })
            GlyphButton(Glyph.Search, stringResource(R.string.nav_search), { submit(input) })
        } })
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (issue != 0) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(issue), Modifier.weight(1f).padding(12.dp))
        TextButton({ request++ }) { Text(stringResource(R.string.retry)) }
    }
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    TrackedColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        items(rows, key = { it.sourceId }) { row ->
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { action(row.sourceId, BiliAction.PLAY) }
                .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                SearchArtwork(model, row.artwork?.toString())
                SearchTrackText(row.title, row.artist, row.durationMs, Modifier.weight(1f).padding(start = 12.dp))
                GlyphButton(Glyph.Forward, stringResource(R.string.open_on_youtube), {
                    runCatching { links.openUri(youtubePage(row.sourceId).toString()) }.onFailure { model.showMessage(R.string.action_failed) }
                })
                GlyphButton(Glyph.Download, stringResource(R.string.download_manager), { action(row.sourceId, BiliAction.DOWNLOAD) })
            }
        }
        next?.let { n -> item { TextButton({ page = n }, enabled = !busy) { Text(stringResource(R.string.more)) } } }
    }
}
