package app.semplice.player.design

import android.content.Intent
import android.net.Uri
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Divider
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.plugins.NETEASE_PACKAGE
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.PluginSearchResult
import app.semplice.player.plugins.neteasePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun NeteaseSearchContent(model: MainViewModel, bottom: Dp) {
    val browser = model.neteaseBrowser
    val state by browser.view.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf(state.query) }
    var fallback by rememberSaveable { mutableStateOf<String?>(null) }
    var playingRequest by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.query) { if (state.submitted) input = state.query }
    fun submit() { focus.clearFocus(); model.searchNetease(input) }
    fun openOfficial(id: String) {
        val url = neteasePage(id).toString()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(NETEASE_PACKAGE)
        if (intent.resolveActivity(context.packageManager) == null || runCatching { context.startActivity(intent) }.isFailure) {
            fallback = url
        }
    }
    fun play(result: PluginSearchResult) {
        if (playingRequest != null) return
        val id = result.sourceId
        playingRequest = id
        scope.launch {
            try { model.playNetease(id, result) }
            catch (e: CancellationException) { throw e }
            catch (e: PluginFailure) {
                when (e.issue) {
                    PluginIssue.RESTRICTED, PluginIssue.UNAVAILABLE -> openOfficial(id)
                    PluginIssue.LIMIT -> model.showMessage(R.string.netease_limited)
                    else -> model.showMessage(R.string.netease_error)
                }
            } catch (_: Exception) { model.showMessage(R.string.netease_error) }
            finally { playingRequest = null }
        }
    }
    OutlinedTextField(input, { input = it.take(200) },
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("netease-search-input"),
        label = { Text(stringResource(R.string.netease_search_hint)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
        trailingIcon = {
            Row {
                GlyphButton(Glyph.Close, stringResource(R.string.clear_search), {
                    input = ""; browser.clear(); focus.clearFocus()
                }, Modifier.testTag("netease-search-clear"), enabled = input.isNotEmpty() || state.submitted)
                GlyphButton(Glyph.Search, stringResource(R.string.nav_search), ::submit,
                    Modifier.testTag("netease-search-submit"), enabled = input.isNotBlank())
            }
        })
    LazyColumn(Modifier.fillMaxWidth().testTag("netease-search-results"),
        contentPadding = PaddingValues(top = 4.dp, bottom = bottom + 12.dp)) {
        items(state.results, key = { it.sourceId }) { result ->
            Row(Modifier.fillMaxWidth().heightIn(min = 65.dp).clickable { play(result) }
                .padding(start = 16.dp, end = 4.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                SearchArtwork(model, result.artwork?.toString())
                SearchTrackText(result.title, listOf(result.artist, result.album).filter(String::isNotBlank).joinToString(" · "),
                    result.durationMs, Modifier.weight(1f).padding(start = 10.dp))
                GlyphButton(Glyph.Play, stringResource(R.string.play), { play(result) },
                    Modifier.testTag("netease-play:" + result.sourceId), enabled = playingRequest == null)
                GlyphButton(Glyph.Forward, stringResource(R.string.netease_open_original), { openOfficial(result.sourceId) })
            }
            Divider(color = MaterialTheme.colors.onSurface.copy(alpha = .08f))
        }
        if (state.loading || playingRequest != null) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        state.issue?.let { issue ->
            item {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                    val message = when (issue) {
                        PluginIssue.LIMIT -> R.string.netease_limited
                        PluginIssue.RESTRICTED, PluginIssue.VERIFY -> R.string.netease_unavailable
                        else -> R.string.netease_error
                    }
                    Text(stringResource(message), color = MaterialTheme.colors.error)
                    TextButton(browser::retry) { Text(stringResource(R.string.retry)) }
                }
            }
        }
        if (!state.loading && state.next != null && state.issue == null) item {
            TextButton(browser::more, Modifier.padding(start = 12.dp).testTag("netease-more")) {
                Text(stringResource(R.string.bili_more))
            }
        }
        if (!state.loading && state.issue == null && state.results.isEmpty()) item {
            EmptyScene(Glyph.Search, stringResource(if (state.submitted) R.string.netease_empty else R.string.netease_search_hint))
        }
    }
    fallback?.let { url ->
        GlassAlert(onDismissRequest = { fallback = null },
            title = { Text(stringResource(R.string.netease_open_original)) },
            text = { Text(stringResource(R.string.netease_unavailable)) },
            confirmButton = { TextButton({
                fallback = null
                runCatching {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(url)), null))
                }.onFailure { model.showMessage(R.string.action_failed) }
            }) { Text(stringResource(R.string.choose_open_app)) } },
            dismissButton = { TextButton({
                fallback = null
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("NetEase Cloud Music", url))
                model.showMessage(R.string.link_copied)
            }) { Text(stringResource(R.string.copy_link)) } })
    }
}
