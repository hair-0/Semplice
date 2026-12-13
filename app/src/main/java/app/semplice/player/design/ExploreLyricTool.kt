package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.*
import app.semplice.player.library.Track
import app.semplice.player.playback.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class LibraryTask(val label: Int) {
    METADATA(R.string.ai_fix_metadata), TRANSCRIBE(R.string.lyric_ai_transcribe), SEARCH(R.string.ai_find_lyrics),
    LANGUAGE(R.string.song_language), COVER(R.string.ai_find_covers)
}

@Composable
internal fun ExploreLyricTool(model: MainViewModel, track: Track, initial: LibraryTask, formatOnly: Boolean = false, dismiss: () -> Unit) {
    var lines by remember(track.id) { mutableStateOf(emptyList<LyricLine>()) }
    var original by remember(track.id) { mutableStateOf<List<LyricLine>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableIntStateOf(0) }
    var consent by remember { mutableStateOf(initial == LibraryTask.TRANSCRIBE) }
    var align by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(track.id) {
        original = model.lyrics.load(track.id, model.library.grantedTreeDocument(track.id)).lines
        lines = original.orEmpty()
    }
    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        err = 0
        scope.launch {
            try { block() } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) { err = e.aiMessage } finally { busy = false }
        }
    }
    val close = { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); dismiss() }
    GlassAlert(close, title = { ScriptText(stringResource(if (formatOnly) R.string.lyric_ai_format else initial.label)) }, text = {
        TrackedColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                ScriptText(track.title, style = MaterialTheme.typography.subtitle1)
                if (!formatOnly && initial == LibraryTask.SEARCH) TextButton({
                    run { lines = model.findTrackLyrics(track) ?: throw AiFailure(AiIssue.SOURCE) }
                }, enabled = !busy && original != null) { ScriptText(stringResource(R.string.ai_find_lyrics)) }
                else if (initial == LibraryTask.TRANSCRIBE) TextButton({ align = false; consent = true }, enabled = !busy && original != null) {
                    ScriptText(stringResource(R.string.lyric_ai_transcribe))
                }
                if (lines.isNotEmpty() && initial == LibraryTask.SEARCH) {
                    TextButton({ run { lines = model.aiTools.format(lines) } }, enabled = !busy) { ScriptText(stringResource(R.string.lyric_ai_format)) }
                    if (lines.any { it.timeMs == null }) TextButton({ align = true; consent = true }, enabled = !busy) {
                        ScriptText(stringResource(R.string.align_recording))
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (err != 0) ScriptText(stringResource(err), color = MaterialTheme.colors.error)
            }
            items(lines.size) { i -> val line = lines[i]
                Row {
                    line.timeMs?.let { ScriptText(formatTime(it), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.caption) }
                    ScriptText(line.text)
                }
            }
        }
    }, confirmButton = { TextButton({ run {
        if (model.lyrics.load(track.id, model.library.grantedTreeDocument(track.id)).lines != original) throw AiFailure(AiIssue.CHANGED)
        model.saveTrackDraft(track.id, lines)
        dismiss()
    } }, enabled = !busy && lines.isNotEmpty() && original != null && lines != original) { ScriptText(stringResource(R.string.save)) } },
        dismissButton = { TextButton(close) { ScriptText(stringResource(R.string.cancel)) } })
    val speech = currentSpeech(model)
    if (consent && speech != null && !speech.saved) {
        LaunchedEffect(consent) { consent = false; err = R.string.ai_audio_configure }
    } else if (consent && speech != null && original != null) ConfirmDialog(stringResource(R.string.lyric_ai_transcribe),
        stringResource(R.string.lyric_transcribe_consent, track.title, speech.destination),
        { consent = false }, { consent = false; run {
            val heard = model.transcribeTrack(track, speech.identity)
            val result = if (align) alignToRecording(lines, heard) else heard
            if (align && result == lines) throw AiFailure(AiIssue.SOURCE)
            lines = result
        } }, R.string.lyric_upload)
}
