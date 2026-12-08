package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.playback.*
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun songTitle(id: String, original: String): String {
    val languages = LocalContext.current.sempliceGraph.languages
    val revision by languages.revision.collectAsStateWithLifecycle()
    return remember(revision, id, original) { languages.title(id, original) }
}

@Composable
internal fun SongLanguageDialog(model: MainViewModel, id: String?, title: String = "", close: () -> Unit) {
    val languages = LocalContext.current.sempliceGraph.languages
    var selection by remember(id) { mutableStateOf(languages.own(id) ?: languages.own(null) ?: SongTextMode()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (id != null && uri != null) scope.launch {
            try { model.exportSongLanguage(id, title, selection, uri); model.showMessage(R.string.lyric_exported) }
            catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { error = R.string.player_lyrics_failed }
        }
    }
    val ai by model.aiEnabled.collectAsStateWithLifecycle()
    GlassAlert({ if (!busy) close() }, title = { ScriptText(stringResource(R.string.song_language)) }, text = {
        Column {
            Text(stringResource(R.string.linked_language_hint))
            Row { TextLanguage.entries.forEach { mode ->
                ChoicePill(stringResource(when (mode) {
                    TextLanguage.ORIGINAL -> R.string.original_text
                    TextLanguage.CHINESE -> R.string.language_chinese_text
                    TextLanguage.JAPANESE -> R.string.language_japanese_text
                }), selection.language == mode, { selection = selection.copy(language = mode) })
            } }
            Row { ChineseForm.entries.forEach { form ->
                ChoicePill(stringResource(when (form) {
                    ChineseForm.ORIGINAL -> R.string.original_script
                    ChineseForm.SIMPLIFIED -> R.string.simplified_text
                    ChineseForm.TRADITIONAL -> R.string.traditional_text
                }), selection.form == form, { selection = selection.copy(form = form) })
            } }
            if (id != null) {
                TextButton({ scope.launch {
                    try {
                        if (model.exportSongLanguage(id, title, selection)) model.showMessage(R.string.lyric_exported)
                        else picker.launch(title.take(100).replace('/', '_') + ".display.lrc")
                    } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { error = R.string.player_lyrics_failed }
                } }, enabled = !busy) { Text(stringResource(R.string.export_visible_lyrics)) }
                TextButton({ languages.choose(id, null); close() }, enabled = !busy) { Text(stringResource(R.string.use_global)) }
                if (selection.language != TextLanguage.ORIGINAL) TextButton({
                    val target = selection
                    busy = true
                    scope.launch {
                        try {
                            model.translateSong(id, title, target.language)
                            languages.choose(id, target)
                            close()
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (e: Exception) { error = e.aiMessage }
                        finally { busy = false }
                    }
                }, enabled = ai && !busy) { Text(stringResource(R.string.translate_song)) }
            }
            if (busy) LinearProgressIndicator()
            if (error != 0) Text(stringResource(error), color = MaterialTheme.colors.error)
        }
    }, confirmButton = { TextButton({ languages.choose(id, selection); close() }, enabled = !busy) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
}
