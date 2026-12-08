package app.semplice.player.design

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Slider
import androidx.compose.material.Surface
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.AiChange
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.ai.AiTask
import app.semplice.player.library.Track
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricSheet
import app.semplice.player.playback.NowPlaying
import app.semplice.player.playback.QueueSong
import app.semplice.player.playback.parseLyrics
import app.semplice.player.playback.validLyricDraft
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class LyricAction(@StringRes val label: Int) {
    EDIT(R.string.lyric_edit),
    FIND(R.string.ai_find_lyrics),
    FORMAT(R.string.lyric_ai_format),
    TRANSCRIBE(R.string.lyric_ai_transcribe),
}

private data class LyricEditRow(val key: Long, val line: LyricLine)
private data class LyricAudition(val through: Long, val token: Long)

@Composable
internal fun LyricsEditor(model: MainViewModel, now: NowPlaying, song: QueueSong, track: Track?,
    sheet: LyricSheet, position: State<Long>, duration: Long, action: LyricAction, close: () -> Unit) {
    val rows = remember(song.entryId) { mutableStateListOf<LyricEditRow>().apply {
        addAll(sheet.lines.ifEmpty { listOf(LyricLine(null, "")) }.mapIndexed { index, line ->
            LyricEditRow(index.toLong(), line)
        })
    } }
    var sequence by remember(song.entryId) { mutableLongStateOf(rows.size.toLong()) }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf(action == LyricAction.TRANSCRIBE) }
    var audition by remember { mutableStateOf<LyricAudition?>(null) }
    val lastAudition by rememberUpdatedState(audition)
    val enabled by model.aiEnabled.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val blur = isGlassBlurAvailable()
    val list = rememberLazyListState()
    val playback = model.playback
    val locked = busy || saving
    val rowSnapshot = rows.toList()
    val activeKey = remember(rowSnapshot, position.value) {
        rowSnapshot.asSequence().filter { it.line.timeMs != null && it.line.timeMs <= position.value }
            .maxByOrNull { it.line.timeMs ?: 0L }?.key
    }
    val replace: (List<LyricLine>) -> Unit = { lines ->
        rows.clear()
        rows.addAll(lines.map { LyricEditRow(sequence++, it) })
    }
    val run: (LyricAction) -> Unit = request@{ task ->
        if (locked || !enabled || task == LyricAction.EDIT) return@request
        val snapshot = rowSnapshot.map(LyricEditRow::line)
        busy = true
        error = null
        scope.launch {
            try {
                val result = when (task) {
                    LyricAction.FIND -> {
                        val local = track ?: throw AiFailure(AiIssue.SOURCE)
                        val tools = model.aiTools
                        val profile = tools.profiles.active() ?: throw AiFailure(AiIssue.CONFIGURATION)
                        (tools.suggest(local, AiTask.LYRICS, profile)?.change as? AiChange.Lyrics)?.let { parseLyrics(it.text) }
                    }
                    LyricAction.FORMAT -> model.aiTools.format(snapshot)
                    LyricAction.TRANSCRIBE -> model.transcribePlaying(song)
                    LyricAction.EDIT -> null
                }
                if (result.isNullOrEmpty()) error = R.string.ai_no_match else replace(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.aiMessage
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(song.entryId) {
        if (action == LyricAction.FIND || action == LyricAction.FORMAT) run(action)
    }
    LaunchedEffect(audition) {
        val playing = audition ?: return@LaunchedEffect
        do {
            delay(90)
            if (playback.now.value.song?.entryId != song.entryId || !playback.now.value.showPause) break
        } while (playback.positionMs() < playing.through)
        playback.pauseAudition(song.entryId)
        audition = null
    }
    DisposableEffect(song.entryId) {
        onDispose { if (lastAudition != null) playback.pauseAudition(song.entryId) }
    }
    val preview: (Long) -> Unit = { cue ->
        val later = rowSnapshot.mapNotNull { it.line.timeMs?.takeIf { at -> at > cue } }.minOrNull()
        val end = (later ?: (cue + 4_000)).let { if (duration > 0) it.coerceAtMost(duration) else it }
        val start = (cue - 140).coerceAtLeast(0)
        if (end > start) {
            playback.audition(song.entryId, start)
            audition = LyricAudition(end, sequence++)
        }
    }
    val update: (Int, LyricLine) -> Unit = { at, line ->
        error = null
        rows[at] = rows[at].copy(line = line)
    }
    Dialog(onDismissRequest = { if (!saving) close() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ApplyWindowFrost(blur)
        Surface(Modifier.imePadding().widthIn(max = 650.dp).fillMaxWidth(.95f)
            .fillMaxHeight(.90f).testTag("lyrics-editor"), color = frostedSurface(blur),
            contentColor = MaterialTheme.colors.onSurface, shape = RoundedCornerShape(LocalCornerRadius.current)) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.lyric_edit), style = MaterialTheme.typography.h6)
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.caption)
                    }
                    if (enabled) androidx.compose.foundation.layout.Box {
                        GlyphButton(Glyph.Lightbulb, stringResource(R.string.ai_tools), { menu = true },
                            Modifier.testTag("lyric-ai-menu"), enabled = !locked)
                        GlassMenu(menu, { menu = false }) {
                            listOf(LyricAction.FIND, LyricAction.FORMAT, LyricAction.TRANSCRIBE).forEach { task ->
                                DropdownMenuItem({ menu = false; if (task == LyricAction.TRANSCRIBE) consent = true else run(task) },
                                    enabled = (task == LyricAction.FORMAT && rowSnapshot.any { it.line.text.isNotBlank() }) ||
                                        (task != LyricAction.FORMAT && track != null)) {
                                    Text(stringResource(task.label))
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(if (now.showPause) Glyph.Pause else Glyph.Play,
                        stringResource(if (now.showPause) R.string.pause else R.string.play),
                        { audition = null; playback.toggle() }, Modifier.testTag("lyric-playback"))
                    if (duration > 0) Slider((position.value.toFloat() / duration).coerceIn(0f, 1f),
                        onValueChange = { audition = null; playback.seekTo((it * duration).toLong()) },
                        modifier = Modifier.weight(1f).testTag("lyric-seek"))
                    Text(lyricTimestamp(position.value), Modifier.padding(start = 6.dp),
                        style = MaterialTheme.typography.caption)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().testTag("lyric-ai-progress"))
                Text(stringResource(R.string.lyric_help), Modifier.padding(bottom = 4.dp),
                    style = MaterialTheme.typography.caption)
                error?.let { Text(stringResource(it), Modifier.padding(bottom = 4.dp).testTag("lyric-error"),
                    color = MaterialTheme.colors.error, style = MaterialTheme.typography.caption) }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                    contentPadding = PaddingValues(top = 3.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                        val cue = row.line.timeMs
                        val number = index + 1
                        val shape = RoundedCornerShape(LocalCornerRadius.current)
                        Column(Modifier.fillMaxWidth().background(MaterialTheme.colors.onSurface.copy(
                            alpha = if (activeKey == row.key) .085f else .042f), shape).padding(8.dp)) {
                            OutlinedTextField(row.line.text, { if (it.length <= 4_000) update(index, row.line.copy(text = it)) },
                                modifier = Modifier.fillMaxWidth().testTag("lyric-text-$index"), enabled = !locked,
                                label = { Text(stringResource(R.string.lyric_line, number)) }, maxLines = 5, shape = shape, visualTransformation = scriptInput())
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(cue?.let(::lyricTimestamp) ?: stringResource(R.string.lyric_untimed),
                                    Modifier.weight(1f).padding(start = 5.dp), style = MaterialTheme.typography.caption,
                                    color = if (activeKey == row.key) MaterialTheme.colors.primary else MaterialTheme.colors.onSurface)
                                GlyphButton(Glyph.Clock, stringResource(R.string.lyric_stamp),
                                    { update(index, row.line.copy(timeMs = playback.positionMs().let {
                                        if (duration > 0) it.coerceAtMost(duration) else it
                                    })) }, Modifier.testTag("lyric-stamp-$index"), enabled = !locked)
                                GlyphButton(Glyph.Play, stringResource(R.string.lyric_audition),
                                    { cue?.let(preview) }, enabled = cue != null)
                                GlyphButton(Glyph.Trash, stringResource(R.string.lyric_remove_line), {
                                    rows.removeAt(index)
                                    error = null
                                }, enabled = !locked)
                            }
                            if (cue != null) Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton({ update(index, row.line.copy(timeMs = (cue - 100).coerceAtLeast(0))) },
                                    enabled = !locked) { Text("−0.1 s") }
                                TextButton({ update(index, row.line.copy(timeMs = (cue + 100).let {
                                    if (duration > 0) it.coerceAtMost(duration) else it
                                })) }, enabled = !locked) { Text("+0.1 s") }
                                TextButton({ update(index, row.line.copy(timeMs = null)) }, enabled = !locked) {
                                    Text(stringResource(R.string.lyric_remove_time))
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(Glyph.Plus, stringResource(R.string.lyric_add_line), {
                        rows.add(LyricEditRow(sequence++, LyricLine(null, "")))
                        scope.launch { list.animateScrollToItem(rows.lastIndex) }
                    }, Modifier.testTag("lyric-add"), enabled = !locked && rows.size < 5_000)
                    Row {
                        TextButton(close, enabled = !saving) { Text(stringResource(R.string.cancel)) }
                        TextButton({
                            val draft = rows.map(LyricEditRow::line)
                            if (!validLyricDraft(draft)) {
                                error = R.string.lyric_invalid_draft
                            } else {
                                saving = true
                                scope.launch {
                                    try {
                                        model.saveLyricDraft(song, draft)
                                        close()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        error = R.string.player_lyrics_failed
                                    } finally {
                                        saving = false
                                    }
                                }
                            }
                        }, enabled = !locked, modifier = Modifier.testTag("lyric-save")) { Text(stringResource(R.string.save)) }
                    }
                }
            }
        }
    }
    if (consent && enabled) GlassAlert({ consent = false },
        title = { Text(stringResource(R.string.lyric_ai_transcribe)) },
        text = { Text(stringResource(R.string.lyric_transcribe_consent, song.title)) },
        dismissButton = { TextButton({ consent = false }) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { TextButton({ consent = false; run(LyricAction.TRANSCRIBE) },
            Modifier.testTag("lyric-upload-consent")) { Text(stringResource(R.string.lyric_upload)) } })
}

private fun lyricTimestamp(ms: Long): String {
    val at = ms.coerceAtLeast(0)
    return String.format(Locale.ROOT, "%d:%02d.%03d", at / 60_000, (at / 1_000) % 60, at % 1_000)
}
