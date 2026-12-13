package app.semplice.player.design

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.PromptKind
import app.semplice.player.playback.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal class StudyState(val id: String, context: Context) {
    private val prefs = context.getSharedPreferences("lyric-study",Context.MODE_PRIVATE)
    var display by mutableStateOf(StudyDisplay.load(prefs))
        private set
    var saved by mutableStateOf(storedStudy(prefs,id))
        private set
    var selected by mutableIntStateOf(-1)
    var loop by mutableIntStateOf(-1)
    fun edit(style: StudyDisplay) { display = style; style.save(prefs) }
    fun save(value: Map<Int,StudyLine>) : Boolean {
        if (!saveStudy(prefs,id,value)) return false
        saved = value
        return true
    }
}

@Composable
internal fun StudyDialog(model: MainViewModel, title: String, sheet: LyricSheet, state: StudyState, jump: (Long) -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val lines = remember(sheet, state.saved) { mergeStudy(sheet.lines, state.saved) }
    val initial = state.selected.coerceIn(lines.indices)
    val now by model.playback.now.collectAsStateWithLifecycle()
    val ai by model.aiEnabled.collectAsStateWithLifecycle()
    val display = state.display
    var index by remember { mutableIntStateOf(initial) }
    var tab by remember { mutableIntStateOf(0) }
    var onlySaved by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(setOf(index)) }
    var review by remember { mutableStateOf<Map<Int,StudyLine>>(emptyMap()) }
    var confirm by remember { mutableStateOf<PromptKind?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var share by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var term by remember { mutableStateOf("") }
    var gloss by remember { mutableStateOf("") }
    val line = lines[index]
    val selected = selection.sorted()
    fun close() { state.selected = -1 }
    fun runJob(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = resources.getString(R.string.eps_study_failed) }
            finally { busy = false }
        }
    }
    val dictionary = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runJob {
            status = try { resources.getString(R.string.eps_dict_ok,StudyDictionary.import(context,uri)) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { resources.getString(R.string.eps_dict_fail) }
        }
    }
    fun lookup(word: String) {
        term = word
        runJob {
            val match = StudyDictionary.lookup(context,word)
            gloss = match?.let { it.head + "  " + it.reading + "\n" + it.meaning } ?: resources.getString(R.string.eps_dict_empty)
        }
    }
    fun select(i: Int) {
        index = i
        review = emptyMap()
        status = ""
        term = ""
        gloss = ""
    }
    val candidates = selected.filter { lines[it].vocals?.roman == null || lines[it].vocals?.kana == null }
    val eligible = selected.filter { lines[it].words.isEmpty() && lineEnd(lines,it,now.durationMs) != null }
    val style = MaterialTheme.typography
    val indices = remember(lines,query,onlySaved,state.saved) { lines.indices.filter { i ->
        val l = lines[i]
        (!onlySaved || state.saved[i]?.let { it.starred && it.source == l.text } == true) &&
            (l.text.contains(query,true) || l.translation?.contains(query,true) == true ||
                l.vocals?.roman?.text?.contains(query,true) == true || l.vocals?.kana?.text?.contains(query,true) == true)
    } }
    val list = rememberLazyListState()
    LaunchedEffect(tab,query,onlySaved) {
        if (tab == 0 && indices.isNotEmpty()) list.scrollToItem(if (query.isEmpty()) indices.indexOf(index).coerceAtLeast(0) else 0)
    }
    if (share) {
        LyricCardDialog(state.id,title,now.song?.artist.orEmpty(),selected.map { lines[it] }) { share = false }
        return
    }
    val pending = confirm
    if (pending != null) {
        val batch = when(pending) {
            PromptKind.WORD_TIMING -> eligible
            PromptKind.GLOSS -> listOf(index)
            else -> candidates
        }
        GlassAlert({confirm=null},title={ScriptText(stringResource(pending.label))},text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ScriptText(stringResource(R.string.eps_reading_consent))
                if (pending == PromptKind.WORD_TIMING) ScriptText(stringResource(R.string.eps_timing_hint))
                if (pending == PromptKind.GLOSS) ScriptText(term,style=style.h6)
                batch.forEach { ScriptText(lines[it].text,Modifier.padding(vertical=6.dp)) }
            }
        },confirmButton={PillAction({
            confirm = null
            runJob {
                if (pending == PromptKind.GLOSS) {
                    gloss = model.aiTools.assist(pending.name,pending.render(null),buildJsonObject {
                        put("word",term); put("line",line.text)
                    }.toString()).take(2200)
                } else review = queryStudy(model.aiTools,pending,lines,batch,now.durationMs,state.saved)
            }
        }) { ScriptText(stringResource(R.string.eps_send)) } },
            dismissButton={TextButton({confirm=null}) { ScriptText(stringResource(R.string.cancel)) }})
        return
    }
    if (review.isNotEmpty()) {
        GlassAlert({review=emptyMap()},title={ScriptText(stringResource(R.string.eps_study_review))},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                for ((i,change) in review) {
                    ScriptText(change.source,style=style.subtitle1)
                    change.kana?.let { ScriptText(it) }
                    change.roman?.let { ScriptText(it) }
                    if (change.cues.isNotEmpty()) ScriptText(change.cues.joinToString("  ") {
                        lrcStamp(it.startMs) + " " + change.source.substring(it.start,it.end)
                    },style=style.caption)
                    Divider()
                }
            }
        },confirmButton={PillAction({
            if (model.playback.now.value.song?.id == state.id && review.all { (i,v) -> lines.getOrNull(i)?.text == v.source } &&
                state.save(state.saved + review)) {
                if (review.values.any { it.kana != null }) state.edit(display.copy(roman=true,kana=true))
                if (review.values.any { it.cues.isNotEmpty() }) model.editVisual { it.copy(lyricEffects=it.lyricEffects+"KARAOKE") }
                status=resources.getString(R.string.eps_study_saved)
            } else status=resources.getString(R.string.eps_study_error)
            review=emptyMap()
        }) { ScriptText(stringResource(R.string.eps_reading_save)) }},
            dismissButton={TextButton({review=emptyMap()}) { ScriptText(stringResource(R.string.cancel)) }})
        return
    }
    GlassAlert(::close, title={ScriptText(stringResource(R.string.eps_study))}, text={
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf(R.string.eps_study_lines,R.string.eps_study_word,R.string.eps_study_style).forEachIndexed { i, label ->
                    ChoicePill(stringResource(label),tab==i,{tab=i;status=""})
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (status.isNotEmpty()) ScriptText(status,color=MaterialTheme.colors.primary)
            when(tab) {
                0 -> {
                    OutlinedTextField(query,{query=it.take(90)},label={ScriptText(stringResource(R.string.eps_find))},
                        singleLine=true,modifier=Modifier.fillMaxWidth().testTag("study-search"))
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        TextButton({onlySaved=!onlySaved}) { ScriptText(stringResource(if (onlySaved) R.string.eps_study_all else R.string.eps_saved_lines)) }
                        ScriptText(stringResource(R.string.eps_select_lines),style=style.caption)
                    }
                    LazyColumn(Modifier.heightIn(max=182.dp).fillMaxWidth(),list) {
                        if (indices.isEmpty()) item { ScriptText(stringResource(R.string.eps_study_empty)) }
                        items(indices,key={it}) { i ->
                            val l = lines[i]
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                Checkbox(i in selection,{
                                    selection = if (it) selection + i else selection - i
                                    if (it) select(i)
                                },enabled=!busy && (i in selection || selection.size < 8))
                                TextButton({select(i); selection=setOf(i); l.timeMs?.let(jump)},Modifier.weight(1f), enabled=!busy) {
                                    ScriptText(l.text, color=if (i==index) MaterialTheme.colors.primary else MaterialTheme.colors.onSurface)
                                }
                                val item = state.saved[i]?.takeIf { it.source == l.text } ?: StudyLine(l.text)
                                GlyphButton(if (item.starred) Glyph.StarOn else Glyph.Star,stringResource(R.string.eps_save_line),{
                                    state.save(state.saved + (i to item.copy(starred=!item.starred)))
                                })
                            }
                        }
                    }
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        PillAction({
                            if (state.loop == index) state.loop = -1 else {
                                state.loop = index
                                now.song?.let { model.playback.audition(it.entryId,requireNotNull(line.timeMs)) }
                                close()
                            }
                        },enabled=lineEnd(lines,index,now.durationMs) != null) {
                            ScriptText(stringResource(if (state.loop==index) R.string.eps_unloop else R.string.eps_loop))
                        }
                        PillAction({share=true},enabled=selection.isNotEmpty()) { ScriptText(stringResource(R.string.eps_share_card)) }
                        TextButton({runJob {
                            val result = StudyDictionary.readings(context,candidates.associateWith { lines[it].text })
                            review = result.mapValues { (i,v) ->
                                (state.saved[i]?.takeIf { it.source == lines[i].text } ?: StudyLine(lines[i].text))
                                    .copy(kana=v.kana,roman=v.roman)
                            }
                            if (review.isEmpty()) status=resources.getString(R.string.eps_study_nochange)
                        }},enabled=!busy && candidates.isNotEmpty()) { ScriptText(stringResource(R.string.eps_reading_local)) }
                        if (ai) {
                            TextButton({confirm=PromptKind.READING},enabled=!busy && candidates.isNotEmpty()) {
                                ScriptText(stringResource(R.string.eps_readings))
                            }
                            TextButton({confirm=PromptKind.WORD_TIMING},enabled=!busy && eligible.isNotEmpty()) {
                                ScriptText(stringResource(R.string.eps_align_timing))
                            }
                        }
                    }
                }
                1 -> {
                    ScriptText(line.text,style=style.subtitle1)
                    val tokens = remember(line.text) { lyricTokens(line.text) }
                    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        tokens.forEach { word -> ChoicePill(word,word==term,{ if (!busy) lookup(word) }) }
                    }
                    OutlinedTextField(term,{ term=it.take(96);gloss="" },label={ScriptText(stringResource(R.string.eps_word))},
                        singleLine=true,modifier=Modifier.fillMaxWidth())
                    FlowRow {
                        PillAction({lookup(term)},enabled=term.isNotBlank() && !busy) { ScriptText(stringResource(R.string.eps_lookup)) }
                        if (ai) TextButton({confirm=PromptKind.GLOSS},enabled=term.isNotBlank() && !busy) { ScriptText(stringResource(R.string.eps_gloss)) }
                    }
                    if (gloss.isNotEmpty()) ScriptText(gloss)
                    TextButton({dictionary.launch(arrayOf("*/*"))},enabled=!busy) {ScriptText(stringResource(R.string.eps_dictionary))}
                    ScriptText(stringResource(R.string.eps_dictionary_hint),style=style.caption)
                    TextButton({runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://www.edrdg.org/wiki/Edict_Overview.html"))) }}) {
                        ScriptText(stringResource(R.string.eps_dict_source))
                    }
                    TextButton({runJob { StudyDictionary.remove(context); status=resources.getString(R.string.done) }},enabled=!busy) {
                        ScriptText(stringResource(R.string.eps_dict_clear))
                    }
                }
                else -> {
                    SwitchRow(stringResource(R.string.eps_lead),null,display.lead,true,"study-lead") {state.edit(display.copy(lead=it))}
                    SwitchRow(stringResource(R.string.eps_roman),null,display.roman,true,"study-roman") {state.edit(display.copy(roman=it))}
                    SwitchRow(stringResource(R.string.eps_kana),null,display.kana,true,"study-kana") {state.edit(display.copy(kana=it))}
                    SwitchRow(stringResource(R.string.eps_translation),null,display.translated,true,"study-translation") {state.edit(display.copy(translated=it))}
                    SwitchRow(stringResource(R.string.eps_backing),null,display.back,true,"study-back") {state.edit(display.copy(back=it))}
                    ValueSlider(stringResource(R.string.eps_reading_size),display.percent,50..110,"%",{ state.edit(display.copy(percent=it)) },"study-size")
                    if (state.saved.isNotEmpty()) TextButton({state.save(state.saved.filterValues { it.starred }.mapValues { StudyLine(it.value.source,starred=true) })}) {
                        ScriptText(stringResource(R.string.eps_clear_extras))
                    }
                }
            }
        }
    }, confirmButton={TextButton(::close) { ScriptText(stringResource(R.string.done)) }})
}

internal fun lyricTokens(text: String): List<String> {
    val split = java.text.BreakIterator.getWordInstance(java.util.Locale.JAPANESE)
    split.setText(text)
    val terms = linkedSetOf<String>()
    var start = split.first()
    var stop = split.next()
    while (stop != java.text.BreakIterator.DONE && terms.size < 64) {
        val part = text.substring(start,stop)
        if (part.any(Char::isLetterOrDigit)) terms.add(part)
        start = stop
        stop = split.next()
    }
    return terms.toList()
}
