package app.semplice.player.design

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.estimateLineTimings
import app.semplice.player.playback.*
import kotlinx.coroutines.CancellationException

// The lyrics page and settings panel may both be visible (e.g. landscape split view).
@Composable
internal fun rememberLyricLayers(prefs: SharedPreferences): LyricLayers {
    var layers by remember(prefs) { mutableStateOf(LyricLayers.load(prefs)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { source, key ->
            if (key == null || key in lyricLayerKeys) layers = LyricLayers.load(source)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return layers
}

@Composable
internal fun LyricLayerOptions() {
    val prefs = LocalContext.current.lyricLayerPreferences()
    val display = rememberLyricLayers(prefs)
    SwitchRow(stringResource(R.string.eps_lead), null, display.lead, true, "lyrics-lead") { display.copy(lead = it).save(prefs) }
    SwitchRow(stringResource(R.string.eps_translation), null, display.translated, true, "lyrics-translation") {
        display.copy(translated = it).save(prefs)
    }
    SwitchRow(stringResource(R.string.eps_backing), null, display.back, true, "lyrics-back") { display.copy(back = it).save(prefs) }
    SwitchRow(stringResource(R.string.eps_kana), null, display.kana, true, "lyrics-kana") { display.copy(kana = it).save(prefs) }
    SwitchRow(stringResource(R.string.eps_roman), null, display.roman, true, "lyrics-roman") { display.copy(roman = it).save(prefs) }
    if (display.kana || display.roman) ValueSlider(stringResource(R.string.eps_reading_size), display.percent,
        50..110, "%", { display.copy(percent = it).save(prefs) }, "lyrics-reading-size")
}

internal class LyricLineState(val id: String, private val prefs: SharedPreferences) {
    var saved by mutableStateOf(storedLyricExtras(prefs, id))
        private set
    var selected by mutableIntStateOf(-1)
    var loop by mutableIntStateOf(-1)

    fun save(value: Map<Int, LyricExtra>): Boolean {
        if (storedLyricExtras(prefs, id) != saved || !saveLyricExtras(prefs, id, value)) return false
        saved = value.retainedLyricExtras()
        return true
    }
}

private enum class LineStage { ACTIONS, SHARE, ALIGN, CARD, CONSENT, WORKING, REVIEW }

internal fun lyricSelectionWindow(indices: List<Int>, anchor: Int): Set<Int> {
    val start = indices.indexOf(anchor).coerceIn(0, (indices.size - 8).coerceAtLeast(0))
    return indices.drop(start).take(8).toSet()
}

@Composable
internal fun LyricLineActions(model: MainViewModel, title: String, lines: List<LyricLine>, state: LyricLineState) {
    val index = state.selected
    val current = lines.getOrNull(index) ?: return
    val now by model.playback.now.collectAsStateWithLifecycle()
    val song = now.song?.takeIf { it.id == state.id } ?: return
    val ai by model.aiEnabled.collectAsStateWithLifecycle()
    var stage by remember { mutableStateOf(LineStage.ACTIONS) }
    var selection by remember { mutableStateOf(setOf(index)) }
    var query by remember { mutableStateOf("") }
    var review by remember { mutableStateOf<Map<Int, LyricExtra>>(emptyMap()) }
    var error by remember { mutableIntStateOf(0) }
    val selected = selection.sorted()
    val list = rememberLazyListState(index)
    fun close() { state.selected = -1 }
    fun back() {
        error = 0
        when (stage) {
            LineStage.ACTIONS -> close()
            LineStage.SHARE, LineStage.ALIGN -> stage = LineStage.ACTIONS
            LineStage.CARD -> stage = LineStage.SHARE
            else -> stage = LineStage.ALIGN
        }
    }
    fun start(next: LineStage) {
        query = ""
        selection = setOf(index)
        stage = next
    }
    val canLoop = lineEnd(lines, index, now.durationMs) != null
    if (stage == LineStage.ACTIONS) {
        DetailPanel(stringResource(R.string.lyric_line_actions), ::close, Modifier.testTag("lyric-line-actions")) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                SectionHeader(current.text)
                current.translation?.let { ScriptText(it, color = supportingColor(), style = MaterialTheme.typography.body2) }
                if (canLoop) PanelRow(stringResource(if (state.loop == index) R.string.eps_unloop else R.string.eps_loop),
                    Modifier.testTag("lyric-line-loop"), detail = current.timeMs?.let(::formatTime), glyph = Glyph.RepeatOne) {
                    if (state.loop == index) state.loop = -1 else {
                        state.loop = index
                        model.playback.audition(song.entryId, requireNotNull(current.timeMs))
                    }
                    close()
                }
                PanelRow(stringResource(R.string.eps_share_card), modifier = Modifier.testTag("lyric-line-card"),
                    glyph = Glyph.Share) { start(LineStage.SHARE) }
                if (ai && current.words.isEmpty() && canLoop) PanelRow(stringResource(R.string.eps_align_timing),
                    modifier = Modifier.testTag("lyric-line-cues"), glyph = Glyph.AudioAI) { start(LineStage.ALIGN) }
                val extra = state.saved[index]?.takeIf { it.source == current.text && it.cues.isNotEmpty() }
                if (extra != null) PanelRow(stringResource(R.string.lyric_discard_cues), glyph = Glyph.Restore) {
                    if (state.save(state.saved + (index to extra.copy(at = null, end = null, cues = emptyList())))) close()
                    else error = R.string.lyric_cue_changed
                }
                if (error != 0) ScriptText(stringResource(error), color = MaterialTheme.colors.error)
            }
        }
        return
    }
    if (stage == LineStage.CARD) {
        LyricCardDialog(state.id, title, song.artist, selected.map { lines[it] }, ::back)
        return
    }
    if (stage == LineStage.SHARE || stage == LineStage.ALIGN) {
        val align = stage == LineStage.ALIGN
        val indices = remember(lines, query, align, now.durationMs) {
            lines.indices.filter { i ->
                val line = lines[i]
                (!align || (line.words.isEmpty() && lineEnd(lines, i, now.durationMs) != null)) &&
                    (line.text.contains(query, true) || line.translation?.contains(query, true) == true ||
                        line.vocals?.roman?.text?.contains(query, true) == true || line.vocals?.kana?.text?.contains(query, true) == true)
            }
        }
        val group = remember(indices, index) { lyricSelectionWindow(indices, index) }
        LaunchedEffect(stage, query) {
            selection = group
            list.scrollToItem(if (query.isEmpty()) indices.indexOf(index).coerceAtLeast(0) else 0)
        }
        DetailPanel(stringResource(if (align) R.string.eps_align_timing else R.string.eps_share_card), ::back, footer = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScriptText(stringResource(R.string.lyric_lines_selected, selection.size), Modifier.weight(1f),
                    style = MaterialTheme.typography.body2, color = supportingColor())
                PillAction({ stage = if (align) LineStage.CONSENT else LineStage.CARD }, Modifier.testTag("lyric-line-next"),
                    enabled = selection.isNotEmpty() && (!align || ai)) { ScriptText(stringResource(R.string.lyric_line_continue)) }
            }
        }) {
            OutlinedTextField(query, { query = it.take(90) }, Modifier.fillMaxWidth().testTag("lyric-line-search"),
                label = { ScriptText(stringResource(R.string.eps_find)) }, singleLine = true)
            if (group.isNotEmpty()) SelectAll(selection.size, minOf(8, indices.size),
                Modifier.fillMaxWidth().testTag("lyric-lines-select-all"),
                label = if (indices.size > 8) labels()("全选（最多 8 行）", "Select up to 8 lines") else null) {
                selection = if (it) group else emptySet()
            }
            TrackedColumn(Modifier.fillMaxWidth().weight(1f), list) {
                if (indices.isEmpty()) item { ScriptText(stringResource(R.string.lyric_no_lines), Modifier.padding(vertical = 12.dp)) }
                items(indices, key = { it }) { i ->
                    val checked = i in selection
                    val enabled = checked || selection.size < 8
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .toggleable(checked, enabled = enabled, role = Role.Checkbox) {
                            selection = if (it) selection + i else selection - i
                        }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CandidateNumber(i, lines.size)
                        Column(Modifier.weight(1f)) {
                            ScriptText(lines[i].text, color = if (checked) MaterialTheme.colors.primary else supportingColor())
                            lines[i].translation?.let { ScriptText(it, style = MaterialTheme.typography.body2, color = supportingColor()) }
                        }
                        Checkbox(checked, null, enabled = enabled)
                    }
                }
            }
        }
        return
    }

    if (!ai) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val working = stage == LineStage.WORKING
    val preview = stage == LineStage.REVIEW
    if (working) LaunchedEffect(song.entryId) {
        try {
            review = estimateLineTimings(model.aiTools, lines, selected, now.durationMs, state.saved)
            stage = LineStage.REVIEW
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = R.string.lyric_cue_failed
            stage = LineStage.CONSENT
        }
    }
    DetailPanel(stringResource(R.string.eps_align_timing), ::back, footer = {
        PillAction({
            if (!preview) {
                error = 0
                stage = LineStage.WORKING
            } else if (model.playback.now.value.song?.entryId == song.entryId &&
                state.save(state.saved + review)) {
                model.editVisual { it.copy(lyricEffects = it.lyricEffects + "KARAOKE") }
                close()
            } else error = R.string.lyric_cue_changed
        }, enabled = !working) { ScriptText(stringResource(if (preview) R.string.eps_reading_save else R.string.eps_send)) }
    }) {
        TrackedColumn {
            item {
                if (!preview) ScriptText(stringResource(R.string.lyric_cue_consent), Modifier.padding(vertical = 8.dp))
                ScriptText(stringResource(R.string.eps_timing_hint), style = MaterialTheme.typography.body2, color = supportingColor())
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                if (error != 0) ScriptText(stringResource(error), color = MaterialTheme.colors.error)
            }
            items(selected, key = { it }) { i ->
                val line = lines[i]
                SectionHeader(line.text)
                review[i]?.takeIf { preview }?.let { item ->
                    ScriptText(item.cues.joinToString("   ") {
                        lrcStamp(it.startMs) + " " + item.source.substring(it.start, it.end)
                    }, style = MaterialTheme.typography.body2, color = supportingColor())
                }
            }
        }
    }
}
