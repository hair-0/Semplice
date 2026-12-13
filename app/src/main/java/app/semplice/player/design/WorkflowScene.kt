package app.semplice.player.design

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.*
import app.semplice.player.data.WorkflowBatch
import app.semplice.player.data.WorkflowItem
import app.semplice.player.library.TrackSelection
import app.semplice.player.playback.LyricLine
import java.util.UUID
import kotlinx.serialization.json.Json

internal val WorkflowStep.label get() = when (this) {
    WorkflowStep.METADATA -> R.string.ai_fix_metadata
    WorkflowStep.ONLINE_LYRICS -> R.string.online_lyrics
    WorkflowStep.SEARCH -> R.string.ai_find_lyrics
    WorkflowStep.TRANSCRIBE -> R.string.lyric_ai_transcribe
    WorkflowStep.FORMAT -> R.string.lyric_ai_format
    WorkflowStep.ALIGN -> R.string.align_recording
    WorkflowStep.LANGUAGE -> R.string.workflow_language
    WorkflowStep.COVER -> R.string.ai_find_covers
}
internal val WorkflowLanguage.label get() = when (this) {
    WorkflowLanguage.SIMPLIFIED -> R.string.simplified_text
    WorkflowLanguage.TRADITIONAL -> R.string.traditional_text
    WorkflowLanguage.BILINGUAL -> R.string.bilingual_lyrics
    WorkflowLanguage.CHINESE -> R.string.language_chinese_text
    WorkflowLanguage.JAPANESE -> R.string.language_japanese_text
    WorkflowLanguage.ENGLISH -> R.string.language_english_text
    WorkflowLanguage.KOREAN -> R.string.language_korean_text
}
private val DraftField.label get() = when (this) {
    DraftField.TITLE -> R.string.metadata_track_title
    DraftField.ARTIST -> R.string.metadata_artist
    DraftField.ALBUM -> R.string.metadata_album
    DraftField.YEAR -> R.string.workflow_year
    DraftField.NUMBER -> R.string.workflow_number
    DraftField.LYRICS -> R.string.workflow_lyrics
    DraftField.COVER -> R.string.workflow_art
    DraftField.LANGUAGE -> R.string.workflow_language
}

@Composable
internal fun WorkflowScene(model: MainViewModel, bottom: Dp, back: () -> Unit) {
    val runner = model.workflow
    BackHandler(onBack = back)
    val batch by runner.batch.collectAsStateWithLifecycle(null)
    val rows by runner.items.collectAsStateWithLifecycle(emptyList())
    val active by runner.running.collectAsStateWithLifecycle()
    TopLine(stringResource(R.string.batch_desk), back)
    batch?.let { WorkflowProgress(model, it, rows, active, bottom); return }
    val preferences by runner.preferences.collectAsStateWithLifecycle(WorkflowPreferences())
    val defaultName = stringResource(R.string.workflow_default)
    val ai by model.aiEnabled.collectAsStateWithLifecycle()
    val direct = LocalStyleSettings.current.lyricsEnabled
    val fallback = remember(defaultName, ai) { if (ai) WorkflowRecipe("default", defaultName)
        else WorkflowRecipe("direct", defaultName, listOf(WorkflowStep.ONLINE_LYRICS)) }
    val recipes = preferences.recipes.ifEmpty { listOf(fallback) }
    val recipe = recipes.find { it.id == preferences.lastRecipe } ?: recipes.first()
    var manual by rememberSaveable(recipe.id, recipe.manual) { mutableStateOf(recipe.manual) }
    val runRecipe = recipe.copy(manual = manual, speechDestination = null, translationDestination = null)
    val available = runRecipe.available(ai, direct)
    var modeMenu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<WorkflowRecipe?>(null) }
    var choose by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    val tracks = remember(model) { model.library.tracks(TrackSelection()) }.collectAsLazyPagingItems()
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            TextButton({ choose = true }) {
                ScriptText(recipe.name, Modifier.weight(1f, fill = false), maxLines = 1); GlyphIcon(Glyph.Down)
            }
            GlassMenu(choose, { choose = false }) {
                recipes.forEach { row -> DropdownMenuItem({
                    choose = false; runner.preferences { it.copy(lastRecipe = row.id) }
                }) { ScriptText(row.name) } }
                DropdownMenuItem({ choose = false; editing = fallback.copy(id = UUID.randomUUID().toString(), name = "") }) {
                    ScriptText(stringResource(R.string.workflow_recipe_new))
                }
                if (recipe in preferences.recipes) DropdownMenuItem({ choose = false; remove = true }) {
                    ScriptText(stringResource(R.string.workflow_recipe_remove))
                }
            }
        }
        GlyphButton(Glyph.Edit, stringResource(R.string.workflow_recipe_edit), { editing = recipe })
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            TextButton({ modeMenu = true }) {
                ScriptText(stringResource(if (manual) R.string.workflow_manual else R.string.workflow_auto))
                GlyphIcon(Glyph.Down, size = 16.dp)
            }
            GlassMenu(modeMenu, { modeMenu = false }) {
                for (confirmSong in listOf(true, false)) DropdownMenuItem({ manual = confirmSong; modeMenu = false }) {
                    ScriptText(stringResource(if (confirmSong) R.string.workflow_manual else R.string.workflow_auto))
                    if (manual == confirmSong) GlyphIcon(Glyph.Check, size = 16.dp)
                }
            }
        }
        TextButton({ if (runRecipe.needsAudio) consent = true else runner.start(runRecipe, selected.toList(), false) },
            enabled = selected.isNotEmpty() && !active && available, modifier = Modifier.testTag("workflow-start")) {
            ScriptText(stringResource(R.string.workflow_start, selected.size))
        }
    }
    if (!available) ScriptText(stringResource(R.string.batch_needs_plugin), Modifier.padding(horizontal = 16.dp))
    TrackedColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        items(tracks.itemCount, key = tracks.itemKey { it.id }) { index -> tracks[index]?.let { track ->
            val checked = track.id in selected
            Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                if (it) selected.add(track.id) else selected.remove(track.id)
            }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RankLabel(index + 1, rankWidth(tracks.itemCount), "batch-rank:" + track.id)
                Artwork(track, model.covers, 42.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    ScriptText(songTitle(track.id, track.title), maxLines = 1)
                    ScriptText(track.artist, style = MaterialTheme.typography.caption, maxLines = 1)
                }
                Checkbox(checked, null)
            }
        } }
        pageLoadState(tracks.loadState.refresh, tracks::retry)
    }
    editing?.let { current -> RecipeEditor(current, { editing = null }) { saved ->
        runner.preferences { old ->
            val list = old.recipes.toMutableList()
            val index = list.indexOfFirst { it.id == saved.id }
            if (index < 0) list.add(saved) else list[index] = saved
            old.copy(recipes = list, lastRecipe = saved.id)
        }
        editing = null
    } }
    if (remove) ConfirmDialog(stringResource(R.string.workflow_recipe_remove), recipe.name, { remove = false }, {
        runner.preferences { old -> old.copy(recipes = old.recipes.filterNot { it.id == recipe.id }, lastRecipe = null) }
        remove = false
    }, R.string.workflow_recipe_remove)
    if (consent) WorkflowConsent(model, selected.toList(),
        close = { consent = false }) { speech ->
        consent = false
        val confirmed = runRecipe.copy(speechDestination = speech)
        runner.start(confirmed, selected.toList(), confirmed.needsAudio)
    }
}

@Composable
private fun WorkflowConsent(
    model: MainViewModel, ids: List<String>, close: () -> Unit, start: (speech: String?) -> Unit,
) {
    val speech = currentSpeech(model)
    val names by produceState(emptyList<String>(), ids) {
        value = ids.chunked(500).flatMap { group ->
            val found = model.library.availableByIds(group)
            group.mapNotNull { found[it]?.title }
        }
    }
    GlassAlert(close, title = { ScriptText(stringResource(R.string.workflow_audio)) }, text = {
        TrackedColumn(Modifier.heightIn(max = 340.dp)) {
            item {
                ScriptText(if (speech?.saved == true) stringResource(R.string.workflow_audio_hint, ids.size, speech.destination)
                    else stringResource(R.string.ai_audio_configure))
            }
            items(names) { ScriptText(it, style = MaterialTheme.typography.body2) }
        }
    }, confirmButton = {
        TextButton({
            start(speech?.identity)
        }, enabled = speech?.saved == true) {
            ScriptText(stringResource(R.string.workflow_start, ids.size))
        }
    }, dismissButton = { TextButton(close) { ScriptText(stringResource(R.string.cancel)) } })
}

@Composable
private fun RecipeEditor(original: WorkflowRecipe, close: () -> Unit, save: (WorkflowRecipe) -> Unit) {
    var name by remember { mutableStateOf(original.name) }
    var manual by remember { mutableStateOf(original.manual) }
    var lang by remember { mutableStateOf(original.language) }
    var enabled by remember { mutableStateOf(original.steps.toSet()) }
    var order by remember { mutableStateOf((original.steps + WorkflowStep.entries).distinct()) }
    var languageMenu by remember { mutableStateOf(false) }
    GlassAlert(close, title = { ScriptText(stringResource(R.string.workflow_recipe_edit)) }, text = {
        Column {
            OutlinedTextField(name, { name = it.take(70) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { ScriptText(stringResource(R.string.workflow_recipe_name)) })
            Row {
                ChoicePill(stringResource(R.string.workflow_manual), manual, { manual = true })
                ChoicePill(stringResource(R.string.workflow_auto), !manual, { manual = false })
            }
            if (WorkflowStep.LANGUAGE in enabled) Box {
                TextButton({ languageMenu = true }) { ScriptText(stringResource(lang.label)); GlyphIcon(Glyph.Down) }
                GlassMenu(languageMenu, { languageMenu = false }) {
                    WorkflowLanguage.entries.forEach { language -> DropdownMenuItem({ lang = language; languageMenu = false }) {
                        ScriptText(stringResource(language.label))
                    } }
                }
            }
            ReorderRows(order, { order = it }, Modifier.weight(1f, fill = false).heightIn(max = 340.dp),
                label = { stringResource(it.label) }) { step ->
                Row(Modifier.weight(1f).toggleable(step in enabled, role = Role.Checkbox) {
                    enabled = if (it) enabled + step else enabled - step
                }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(step in enabled, null)
                    ScriptText(stringResource(step.label), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.body2)
                }
            }
        }
    }, confirmButton = { TextButton({ save(original.copy(name = name.trim(), manual = manual, language = lang, steps = order.filter { it in enabled })) },
        enabled = name.isNotBlank() && enabled.isNotEmpty()) { ScriptText(stringResource(R.string.save)) } },
        dismissButton = { TextButton(close) { ScriptText(stringResource(R.string.cancel)) } })
}

@Composable
private fun WorkflowProgress(model: MainViewModel, batch: WorkflowBatch, rows: List<WorkflowItem>, active: Boolean, bottom: Dp) {
    val runner = model.workflow
    val recipe = remember(batch.recipe) { Json.decodeFromString<WorkflowRecipe>(batch.recipe) }
    val completed = rows.count { it.stage == "DONE" || it.stage == "SKIPPED" }
    var discard by remember { mutableStateOf(false) }
    var review by rememberSaveable { mutableStateOf<String?>(null) }
    var retry by remember { mutableStateOf<WorkflowItem?>(null) }
    var reconfirm by remember { mutableStateOf<WorkflowItem?>(null) }
    val translationDecision = rows.firstOrNull { it.stage == "PROBLEM" && it.message == "CONFIGURATION" &&
        recipe.steps.getOrNull(it.step) == WorkflowStep.LANGUAGE && recipe.needsTranslation }
    LaunchedEffect(translationDecision, active) {
        if (!active && translationDecision != null) reconfirm = translationDecision
    }
    val firstReview = rows.firstOrNull { it.stage == "REVIEW" }?.trackId
    val waitingForDecision = recipe.manual && rows.firstOrNull { it.stage !in setOf("DONE", "SKIPPED") }?.stage in setOf("REVIEW", "PROBLEM")
    LaunchedEffect(firstReview, active) { if (recipe.manual && !active && firstReview != null) review = firstReview }
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom + 8.dp)) {
        item {
            ScriptText(recipe.name, style = MaterialTheme.typography.h6)
            ScriptText(stringResource(R.string.workflow_progress, completed, rows.size))
            ScriptText(stringResource(R.string.batch_counts, rows.count { it.stage == "DONE" }, rows.count { it.stage == "SKIPPED" },
                rows.count { it.stage == "REVIEW" }, rows.count { it.stage == "PROBLEM" }), style = MaterialTheme.typography.caption)
            rows.firstOrNull { active && it.inFlight != null && it.stage != "PROBLEM" }?.let {
                ScriptText(stringResource(R.string.batch_active, it.title, (it.step + 1).coerceAtMost(recipe.steps.size), recipe.steps.size))
            }
            if (rows.isNotEmpty()) LinearProgressIndicator(completed.toFloat() / rows.size, Modifier.fillMaxWidth())
            Row {
                if (active) TextButton(runner::pause) { ScriptText(stringResource(R.string.pause)) }
                else if (rows.any { it.stage in setOf("PENDING", "COMMITTING") } && !waitingForDecision) TextButton(runner::resume) { ScriptText(stringResource(R.string.workflow_resume)) }
                TextButton({ if (completed == rows.size) runner.discard() else discard = true }, enabled = !active) {
                    ScriptText(stringResource(if (completed == rows.size) R.string.workflow_finish else R.string.workflow_cancel))
                }
            }
        }
        items(rows, key = { it.trackId }) { row ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                ScriptText(row.title, style = MaterialTheme.typography.subtitle2)
                val detail = when (row.stage) {
                    "DONE" -> when (row.message) {
                        "NO_MATCH" -> R.string.ai_no_match
                        "LOCAL_ONLY" -> R.string.workflow_local
                        "UNCHANGED" -> R.string.workflow_unchanged
                        else -> R.string.workflow_done
                    }
                    "SKIPPED" -> R.string.workflow_skipped
                    "REVIEW" -> R.string.workflow_review_changes
                    "PROBLEM" -> if (row.message == "INTERRUPTED") R.string.workflow_interrupted else
                        when (row.message) {
                            "CONFIGURATION" -> if (recipe.steps.getOrNull(row.step) == WorkflowStep.LANGUAGE)
                                R.string.workflow_confirm_translation else R.string.ai_configure_first
                            "PERMISSION" -> R.string.delete_denied
                            "STORAGE" -> R.string.download_storage
                            "FILE_MISSING" -> R.string.history_unavailable
                            else -> AiIssue.entries.find { it.name == row.message }?.let { AiFailure(it).aiMessage } ?: R.string.workflow_problem
                        }
                    else -> R.string.workflow_queued
                }
                val step = recipe.steps.getOrNull(row.step)
                val status = if (row.message.startsWith("MISSING/")) {
                    val labels = row.message.substringAfter('/').split(',').mapNotNull { name -> WorkflowStep.entries.find { it.name == name } }
                        .map { stringResource(it.label) }
                    stringResource(R.string.workflow_notes, labels.joinToString())
                } else if (row.stage == "PENDING" && row.inFlight != null && step != null && active)
                    stringResource(R.string.workflow_step, row.step + 1, recipe.steps.size, stringResource(step.label))
                    else stringResource(detail)
                ScriptText(status, color = supportingColor(), style = MaterialTheme.typography.body2)
                if (row.stage in setOf("REVIEW", "PROBLEM")) Row {
                    if (row.stage == "REVIEW") TextButton({ review = row.trackId }, enabled = !active) { ScriptText(stringResource(R.string.workflow_review)) }
                    else TextButton({
                        if (step == WorkflowStep.LANGUAGE && recipe.needsTranslation && row.message == "CONFIGURATION")
                            reconfirm = row
                        else if (row.message == "INTERRUPTED" || row.inFlight?.startsWith("SAVE/") == true) retry = row
                        else runner.retry(row.trackId)
                    }, enabled = !active) { ScriptText(stringResource(R.string.retry)) }
                    TextButton({ runner.skip(row.trackId) }, enabled = !active) { ScriptText(stringResource(R.string.workflow_skip)) }
                }
            }
        }
    }
    if (discard) ConfirmDialog(stringResource(R.string.workflow_cancel), stringResource(R.string.workflow_cancel_hint),
        { discard = false }, { discard = false; runner.discard() }, R.string.workflow_cancel)
    reconfirm?.let { item ->
        val ai by model.aiEnabled.collectAsStateWithLifecycle()
        val info by produceState<AiProfileInfo?>(null, item.trackId, ai) {
            if (ai) value = model.aiTools.profiles.activeInfo()
        }
        val destination = info?.takeIf { ai && it.configured }?.translationDestination
        val pending by produceState<SongDraft?>(null, item.trackId) { value = runner.draft(item.trackId) }
        GlassAlert({ reconfirm = null }, title = { ScriptText(stringResource(R.string.workflow_single_title)) }, text = {
            Column {
                ScriptText(pending?.tags?.title ?: item.title, style = MaterialTheme.typography.subtitle1)
                ScriptText(if (destination == null) stringResource(R.string.workflow_translation_offline)
                    else stringResource(R.string.workflow_translation_prompt, destination))
                TextButton({ reconfirm = null; runner.retry(item.trackId, useExistingOnly = true) }) {
                    ScriptText(stringResource(R.string.translation_existing_only))
                }
            }
        }, confirmButton = {
            PillAction({ reconfirm = null; runner.retry(item.trackId, destination) }, enabled = destination != null) {
                ScriptText(stringResource(R.string.translate_one))
            }
        }, dismissButton = { TextButton({ reconfirm = null }) { ScriptText(stringResource(R.string.cancel)) } })
    }
    retry?.let { item -> ConfirmDialog(stringResource(R.string.retry),
        if (item.inFlight != null) stringResource(R.string.workflow_interrupted) else item.title, { retry = null },
        { retry = null; runner.retry(item.trackId) }, R.string.retry) }
    review?.let { id ->
        val row = rows.find { it.trackId == id && it.stage == "REVIEW" }
        if (row != null) {
            val draft by produceState<SongDraft?>(null, id, row.step) { value = runner.draft(id) }
            draft?.let { ReviewSong(model, row, it, { review = null }, { fields ->
                review = null; runner.approve(id, fields)
            }) }
        }
    }
}

@Composable
private fun ReviewSong(model: MainViewModel, row: WorkflowItem, draft: SongDraft, close: () -> Unit, apply: (Set<DraftField>) -> Unit) {
    val fields = remember(draft) { draft.fields() }
    var selected by remember(row.trackId, draft) { mutableStateOf(fields) }
    val allowed = draft.compatible(selected)
    val before = draft.before
    val liveTrack by remember(row.trackId) { model.library.observeTrack(row.trackId) }.collectAsStateWithLifecycle(null)
    var details by remember { mutableStateOf<DraftField?>(null) }
    GlassAlert(close, title = { ScriptText(row.title) }, text = {
        TrackedColumn(Modifier.heightIn(max = 400.dp)) {
            item {
                ScriptText(stringResource(if (draft.needsReview) R.string.workflow_matched else R.string.workflow_fields))
                if (selected != allowed) ScriptText(stringResource(R.string.workflow_dependency), color = MaterialTheme.colors.error)
                if (draft.notes.isNotEmpty()) {
                    val labels = draft.notes.map { stringResource(it.label) }
                    ScriptText(stringResource(R.string.workflow_notes, labels.joinToString()))
                }
            }
            items(fields.toList()) { field ->
                val pair = when (field) {
                    DraftField.TITLE -> before.tags.title to draft.tags.title
                    DraftField.ARTIST -> before.tags.artist to draft.tags.artist
                    DraftField.ALBUM -> before.tags.album to draft.tags.album
                    DraftField.YEAR -> before.year?.toString().orEmpty() to draft.year?.toString().orEmpty()
                    DraftField.NUMBER -> before.number?.toString().orEmpty() to draft.number?.toString().orEmpty()
                    DraftField.LYRICS -> before.lines.firstOrNull()?.text.orEmpty() to draft.lines.firstOrNull()?.text.orEmpty()
                    DraftField.LANGUAGE -> before.tags.title to (draft.translated?.firstOrNull() ?: stringResource(requireNotNull(draft.language).label))
                    DraftField.COVER -> "" to draft.tags.album
                }
                Row(Modifier.fillMaxWidth().toggleable(field in selected, role = Role.Checkbox) {
                    selected = if (it) selected + field else selected - field
                }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(field in allowed, null)
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        ScriptText(stringResource(field.label), style = MaterialTheme.typography.subtitle2)
                        ScriptText(stringResource(R.string.ai_old_value, pair.first.ifBlank { "—" }), maxLines = 2)
                        ScriptText(stringResource(R.string.ai_new_value, pair.second.ifBlank { "—" }), maxLines = 2)
                    }
                }
                if (field == DraftField.COVER && draft.cover != null) liveTrack?.let { track ->
                    AiPreview(model, track, MusicCandidate(draft.tags, track.durationMs, draft.coverSource, AiChange.Cover(draft.cover)))
                }
                if (field == DraftField.LYRICS || field == DraftField.LANGUAGE) TextButton({ details = field }) {
                    ScriptText(stringResource(R.string.workflow_preview))
                }
            }
        }
    }, confirmButton = { TextButton({ apply(allowed) }, enabled = allowed.isNotEmpty()) { ScriptText(stringResource(R.string.ai_apply_selected)) } },
        dismissButton = { TextButton(close) { ScriptText(stringResource(R.string.back)) } })
    details?.let { field ->
        val mode = draft.language?.mode
        val old = if (field == DraftField.LYRICS) before.lines else listOf(LyricLine(null, draft.tags.title)) + draft.lines
        val new = if (field == DraftField.LYRICS) draft.lines else old.mapIndexed { index, line ->
            val value = draft.translated?.getOrNull(index) ?: model.languages.title(row.trackId, line.text, requireNotNull(mode))
            line.copy(text = value)
        }
        GlassAlert({ details = null }, title = { ScriptText(stringResource(field.label)) }, text = {
            TrackedColumn(Modifier.heightIn(max = 400.dp)) {
                items(maxOf(old.size, new.size)) { i ->
                    fun line(value: LyricLine?) = value?.let { listOfNotNull(it.timeMs?.let(::formatTime), it.text).joinToString("  ") } ?: "—"
                    ScriptText(stringResource(R.string.ai_old_value, line(old.getOrNull(i))), color = supportingColor())
                    ScriptText(stringResource(R.string.ai_new_value, line(new.getOrNull(i))))
                }
            }
        }, confirmButton = { PillAction({ details = null }) { ScriptText(stringResource(R.string.done)) } })
    }
}
