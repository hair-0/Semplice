package app.semplice.player.design

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.*
import app.semplice.player.library.Track
import kotlinx.coroutines.*

@Composable internal fun AssistantScene(model: MainViewModel, bottom: Dp, back: () -> Unit) {
    var request by remember { mutableStateOf("") }
    var plan by remember { mutableStateOf<AssistantPlan?>(null) }
    var items by remember { mutableStateOf(emptyList<Track>()) }
    var busy by remember { mutableStateOf(false) }
    var showBatch by remember { mutableStateOf(false) }
    var showPortraits by remember { mutableStateOf(false) }
    val existing by model.workflow.batch.collectAsStateWithLifecycle(null)
    val scope = rememberCoroutineScope()
    val name = stringResource(R.string.epsilon_assist)
    if (showBatch) { WorkflowScene(model, bottom) { showBatch = false }; return }
    if (showPortraits) { PortraitPicker(model, bottom) { showPortraits = false }; return }
    BackHandler(onBack = back)
    TopLine(name, back)
    fun process(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try { operation() } catch (c: CancellationException) { throw c }
            catch (e: Exception) { model.showMessage(if (e is AiFailure) e.aiMessage else R.string.epsilon_assist_unsupported) }
            finally { busy = false }
        }
    }
    fun parse(local: Boolean) = process {
        plan = null
        items = emptyList()
        val kind = PromptKind.ASSIST
        val result = if (local) AssistantPlan("LOOKUP", query = request.take(200))
            else parseAssistant(model.aiTools.assist(kind.name, kind.render(null), request))
        items = model.lookupAssistant(result)
        plan = result
    }
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom + 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            TextButton({ showPortraits = true }) { ScriptText(stringResource(R.string.epsilon_artist_bulk)) }
            ScriptText(stringResource(R.string.epsilon_assist_help))
            OutlinedTextField(request, { request = it.take(1000); plan = null; items = emptyList() },
                Modifier.fillMaxWidth(), label = { ScriptText(stringResource(R.string.epsilon_assist_input)) }, maxLines = 5, enabled = !busy)
            ScriptText(stringResource(R.string.epsilon_assist_send), color = supportingColor(), style = MaterialTheme.typography.caption)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PillAction({ parse(true) }, Modifier.weight(1f), enabled = !busy && request.isNotBlank()) {
                    ScriptText(stringResource(R.string.epsilon_assist_local))
                }
                PillAction({ parse(false) }, Modifier.weight(1f), enabled = !busy && request.isNotBlank()) {
                    ScriptText(stringResource(R.string.epsilon_assist_generate))
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (existing != null) TextButton({ showBatch = true }) { ScriptText(stringResource(R.string.batch_desk)) }
        }
        plan?.let { task ->
            item {
                ScriptText(stringResource(R.string.epsilon_assist_count, items.size), style = MaterialTheme.typography.h6)
                if (items.isNotEmpty() && task.action == "PLAYLIST") {
                    PrimaryAction(stringResource(R.string.epsilon_assist_new, task.playlist.orEmpty()), !busy) {
                        process {
                            model.saveAssistantPlaylist(task, items)
                            plan = null
                            items = emptyList()
                            model.showMessage(R.string.ai_saved)
                        }
                    }
                } else if (items.isNotEmpty() && task.action == "WORKFLOW") {
                    val recipe = remember(task) { task.recipe(name) }
                    val ok = existing == null && recipe.available(true, LocalStyleSettings.current.lyricsEnabled)
                    ScriptText(task.steps.map { stringResource(it.label) }.joinToString("  →  "))
                    if (recipe.needsTranslation) ScriptText(stringResource(task.target.label))
                    ScriptText(stringResource(if (ok) R.string.epsilon_assist_review else R.string.epsilon_assist_unavailable))
                    PrimaryAction(stringResource(R.string.epsilon_assist_start), !busy && ok) {
                        model.workflow.start(recipe, items.map { it.id }, false)
                        showBatch = true
                    }
                }
            }
            items(items, key = { it.id }) { song ->
                Row {
                    Artwork(song, model.covers, 44.dp)
                    Column(Modifier.padding(start = 10.dp)) {
                        ScriptText(song.title)
                        ScriptText(song.artist, style = MaterialTheme.typography.caption, color = supportingColor())
                    }
                }
            }
        }
    }
}
