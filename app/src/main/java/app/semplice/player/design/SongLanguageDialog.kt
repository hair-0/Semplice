package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import app.semplice.player.plugins.PublishedTranslation
import app.semplice.player.plugins.PublishedResult
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.serialization.json.Json
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import app.semplice.player.ai.translationDestination
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.R
import app.semplice.player.data.DiscoverModule
import app.semplice.player.playback.*
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun songTitle(id: String, original: String): String {
    val languages = LocalContext.current.sempliceGraph.languages
    val revision by languages.revision.collectAsStateWithLifecycle()
    return remember(revision, id, original) { languages.title(id, original) }
}

@Composable
internal fun SongLanguageDialog(model: app.semplice.player.ExtensionHost, id: String?, title: String = "", close: () -> Unit) {
    key(id, title) {
        SongLanguagePanel(model, id, title, close)
    }
}

@Composable
private fun SongLanguagePanel(model: app.semplice.player.ExtensionHost, id: String?, title: String, close: () -> Unit) {
    val languages = model.languages
    var global by remember { mutableStateOf(id == null) }
    var globalState by remember { mutableStateOf((languages.own(null) ?: SongTextMode()).options) }
    var trackState by remember { mutableStateOf(id?.let { languages.mode(it).options } ?: globalState) }
    val display = if (global) globalState else trackState
    val selection = SongTextMode(display = display)
    val valid = display.title != display.extraTitle && display.main != display.sub
    var writing by remember { mutableStateOf(false) }
    var translating by remember { mutableStateOf(false) }
    val busy = writing || translating
    var error by remember { mutableIntStateOf(0) }
    var pendingExport by rememberSaveable(id, title) { mutableStateOf<String?>(null) }
    var exportMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun update(value: DisplayLanguages) {
        if (global) globalState = value else trackState = value
    }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val requested = pendingExport
        pendingExport = null
        if (id != null && uri != null && requested != null) scope.launch {
            writing = true
            try {
                if (model.exportSongLanguage(id, title, Json.decodeFromString<SongTextMode>(requested), uri)) {
                    model.showMessage(R.string.lyric_exported)
                } else error = R.string.sidecar_cannot_replace
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: app.semplice.player.data.ExportCheckException) { error = failure.messageId }
            catch (_: Exception) { error = R.string.player_lyrics_failed }
            finally { writing = false }
        }
    }
    val settings by model.settings.collectAsStateWithLifecycle()
    val aiEnabled by model.aiEnabled.collectAsStateWithLifecycle()
    val online = settings.supports(DiscoverModule.LYRICS, Capability.TRANSLATION)
    val ai = settings.supports(DiscoverModule.AI, Capability.MODEL, aiEnabled)
    val request = if (id == null) null else translationAction(model, id, title) { translating = it }
    val revision by languages.revision.collectAsStateWithLifecycle()
    val lyricRevision by model.lyrics.revision.collectAsStateWithLifecycle()
    val source by produceState<LyricSheet?>(null, id, lyricRevision) {
        if (id != null) value = model.lyrics.load(id, model.library.grantedTreeDocument(id))
    }
    val preview by produceState<LyricSheet?>(null, selection, revision, source) {
        value = null
        if (id != null) source?.let { value = languages.sheet(id, title, it, selection, rememberSource = false) }
    }
    val undoable by produceState<List<TextLanguage>>(emptyList(), id, selection, revision) {
        value = if (id == null) emptyList() else display.lyricTargets.filter { it != TextLanguage.ORIGINAL &&
            languages.canUndo(id, title, it) }
    }
    val cached by produceState<List<String>>(emptyList(), id, title, revision) {
        if (id != null) value = languages.savedVersions(id, title)
    }
    val primary = listOf("original")
    val extra = listOf("off", "original")
    // Closing disposes the request scope, including on a track switch. A local file write
    // still runs to completion so that a cancellation cannot interrupt its confirmation.
    val languageState = rememberLazyListState()
    if (id != null && request == null) return
    DetailPanel(stringResource(R.string.song_language), { if (!writing) close() }, footer = {
        PrimaryAction(stringResource(R.string.save), !busy && valid, Modifier.testTag("language-save")) {
            languages.choose(if (global) null else id, selection)
            close()
        }
    }) {
        TrackedColumn(modifier = Modifier.fillMaxWidth(), state = languageState,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (id != null) item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChoicePill(stringResource(R.string.language_default), global, { if (!busy) global = true }, Modifier.weight(1f))
                    ChoicePill(stringResource(R.string.language_one), !global, { if (!busy) global = false }, Modifier.weight(1f))
                }
            }
            item {
                LanguageField(R.string.metadata_track_title, listOf(display.title), primary, "title-primary", enabled = !busy) {
                    update(display.copy(title = it.single()))
                }
                LanguageField(R.string.language_title_2, listOf(display.extraTitle ?: "off"), extra, "title-secondary", enabled = !busy) {
                    update(display.copy(extraTitle = it.single().takeUnless { tag -> tag == "off" }))
                }
                Divider()
                SectionHeader(stringResource(R.string.workflow_lyrics))
                LanguageField(R.string.language_lyrics_1, listOf(display.main), primary, "lyrics-primary", enabled = !busy) {
                    update(display.copy(main = it.single()))
                }
                LanguageField(R.string.language_lyrics_2, listOf(display.sub ?: "off"), extra, "lyrics-secondary", enabled = !busy) {
                    update(display.copy(sub = it.single().takeUnless { tag -> tag == "off" }))
                }
                if (!valid) ScriptText(stringResource(R.string.language_same), color = MaterialTheme.colors.error)
                Divider()
            }
            if (id != null) {
                item {
                    SectionHeader(stringResource(R.string.language_local))
                    ScriptText(remember(revision, selection) { languages.title(id, title, selection) }, color = MaterialTheme.colors.primary)
                    preview?.lines?.firstOrNull { it.text.isNotBlank() }?.let { line ->
                        ScriptText(line.text, maxLines = 2)
                        line.translation?.let { ScriptText(it, style = MaterialTheme.typography.body2, color = supportingColor(), maxLines = 2) }
                    }
                    if (cached.isNotEmpty()) {
                        val names = cached.map { languageLabel(it) }.joinToString(" · ")
                        ScriptText(stringResource(R.string.language_confirm_named, stringResource(R.string.language_ready), names),
                            style = MaterialTheme.typography.caption, color = supportingColor())
                    }
                    if (display.targets.isNotEmpty()) ScriptText(stringResource(R.string.language_fallback),
                        style = MaterialTheme.typography.caption, color = supportingColor())
                }
                if (!global) {
                    val canLookUp = online && TextLanguage.CHINESE in display.lyricTargets
                    if (display.targets.isNotEmpty() && (ai || canLookUp)) item {
                        PillAction({ request?.invoke(selection, false) }, Modifier.fillMaxWidth(), enabled = valid && !busy) {
                            ScriptText(stringResource(R.string.language_fill))
                        }
                        if (canLookUp) SmallAction({
                            request?.invoke(selection, true)
                        }, enabled = !busy && valid) { ScriptText(stringResource(R.string.lookup_translation)) }
                    }
                    if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    items(undoable, key = { "undo-" + it.code }) { target ->
                        SmallAction({
                            scope.launch {
                                try {
                                    writing = true
                                    val original = model.lyrics.load(id, model.library.grantedTreeDocument(id))
                                    if (languages.undo(id, title, original.lines, target)) model.showMessage(R.string.translation_reverted)
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { error = R.string.lyric_changed }
                                finally { writing = false }
                            }
                        }, enabled = !busy) {
                            ScriptText(stringResource(R.string.language_confirm_named, stringResource(R.string.undo_translation), languageLabel(target.code)))
                        }
                    }
                    item {
                        fun saveVersion(value: DisplayLanguages) {
                            exportMenu = false
                            val requested = SongTextMode(display = value)
                            scope.launch {
                                writing = true
                                try {
                                    if (model.exportSongLanguage(id, title, requested)) model.showMessage(R.string.lyric_exported)
                                    else {
                                        pendingExport = Json.encodeToString(requested)
                                        val suffix = value.suffix(sourceLyricsTag(source?.lines.orEmpty()))
                                        picker.launch(title.take(100).replace('/', '_') + ".$suffix.lrc")
                                    }
                                } catch (cancel: CancellationException) { throw cancel }
                                catch (_: IllegalArgumentException) { error = R.string.language_export_missing }
                                catch (_: Exception) { error = R.string.player_lyrics_failed }
                                finally { writing = false }
                            }
                        }
                        Box {
                            SmallAction({ if (display.sub != null) exportMenu = true else saveVersion(display) },
                                enabled = valid && !busy && !source?.lines.isNullOrEmpty()) {
                                ScriptText(stringResource(R.string.export_visible_lyrics))
                            }
                            GlassMenu(exportMenu, { exportMenu = false }) {
                                DropdownMenuItem({ saveVersion(display) }) { ScriptText(stringResource(R.string.export_visible_lyrics)) }
                                DropdownMenuItem({ saveVersion(display.copy(sub = null)) }) { ScriptText(stringResource(R.string.language_export_main)) }
                                display.sub?.let { tag ->
                                    DropdownMenuItem({ saveVersion(display.copy(main = tag, sub = null)) }) {
                                        ScriptText(stringResource(R.string.language_export_sub))
                                    }
                                }
                            }
                        }
                        SmallAction({ languages.choose(id, null); close() }, enabled = !busy) { ScriptText(stringResource(R.string.use_global)) }
                    }
                }
            }
            if (error != 0) item { ScriptText(stringResource(error), color = MaterialTheme.colors.error) }
        }
    }
}

private data class TranslationReview(
    val mode: SongTextMode, val lines: List<LyricLine>, val existing: List<String>, val result: PublishedResult,
    val manualSearch: Boolean,
)
private data class TranslationPart(
    val target: TextLanguage, val title: Boolean, val missing: Int, val existing: List<String>,
)
private data class TranslationPrompt(
    val review: TranslationReview, val destination: String, val parts: List<TranslationPart>,
)

@Composable
private fun translationAction(model: app.semplice.player.ExtensionHost, id: String, title: String, busy: (Boolean) -> Unit): ((SongTextMode, Boolean) -> Unit)? {
    val scope = rememberCoroutineScope()
    val languages = model.languages
    var consent by remember { mutableStateOf<TranslationPrompt?>(null) }
    var compare by remember { mutableStateOf<TranslationReview?>(null) }
    fun launch(action: suspend () -> Unit) {
        busy(true)
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { model.showMessage(e.aiMessage) }
            finally { busy(false) }
        }
    }
    suspend fun finish(review: TranslationReview) {
        if (review.manualSearch) return
        val choice = review.mode.options
        val sourceLanguage = sourceLyricsTag(review.lines)
        val parts = choice.targets.mapNotNull { target ->
            val needsName = target in choice.titleTargets && !languages.available(id, title, target) && title.isNotBlank()
            val needsLines = target in choice.lyricTargets && !isSource(target, sourceLanguage)
            val existing = when {
                !needsLines -> emptyList()
                target == TextLanguage.CHINESE -> review.existing
                else -> languages.equivalents(id, title, review.lines, target)
            }
            val missing = existing.indices.count { review.lines[it].text.isNotBlank() && existing[it].isBlank() }
            if (!needsName && missing == 0) null else TranslationPart(target, needsName, missing, existing)
        }
        if (parts.isEmpty()) {
            model.showMessage(if (review.lines.isEmpty() && choice.titleTargets == listOf(TextLanguage.ORIGINAL))
                R.string.player_no_lyrics else R.string.language_ready)
            return
        }
        if (!model.settings.value.supports(DiscoverModule.AI, Capability.MODEL, model.aiEnabled.value)) {
            model.showMessage(when {
                review.result.disabled -> R.string.translation_disabled
                review.result.unavailable -> R.string.translation_unavailable
                else -> R.string.ai_disabled
            })
            return
        }
        val info = model.aiTools.profiles.activeInfo()
        if (!info.configured) { model.showMessage(R.string.ai_configure_first); return }
        consent = TranslationPrompt(review, info.translationDestination, parts)
    }
    fun apply(review: TranslationReview, choice: PublishedTranslation, indices: Set<Int>) = launch {
        compare = null
        val merged = model.applyPublishedTranslation(id, title, review.lines, review.existing, choice, indices)
        finish(review.copy(existing = merged))
    }
    compare?.let { review ->
        TranslationComparison(review, { compare = null }, { choice, indices -> apply(review, choice, indices) },
            skip = if (review.manualSearch) null else { { compare = null; launch { finish(review) } } })
    }
    consent?.let { pending ->
        val review = pending.review
        GlassAlert({ consent = null }, title = { ScriptText(stringResource(R.string.translate_one)) }, text = { Column {
            ScriptText(title, style = MaterialTheme.typography.subtitle1)
            if (pending.parts.any { it.missing > 0 && it.target == TextLanguage.CHINESE }) {
                ScriptText(stringResource(when {
                    review.result.disabled -> R.string.translation_disabled
                    review.result.unavailable -> R.string.translation_unavailable
                    else -> R.string.translation_incomplete
                }))
            }
            if (pending.parts.any { it.missing > 0 && it.target != TextLanguage.CHINESE })
                ScriptText(stringResource(R.string.language_no_online), style = MaterialTheme.typography.body2)
            pending.parts.forEach { part ->
                ScriptText(languageLabel(part.target.code), style = MaterialTheme.typography.subtitle2)
                if (part.missing == 0) ScriptText(stringResource(R.string.translation_title_only, pending.destination))
                else {
                    ScriptText(pluralStringResource(R.plurals.translation_confirm, part.missing, part.missing, pending.destination))
                    if (part.title) ScriptText(stringResource(R.string.translation_send_title))
                }
            }
        } }, confirmButton = { PillAction({
            consent = null
            launch {
                for (part in pending.parts) {
                    currentCoroutineContext().ensureActive()
                    if (!model.settings.value.supports(DiscoverModule.AI, Capability.MODEL, model.aiEnabled.value)) {
                        model.showMessage(R.string.ai_disabled)
                        return@launch
                    }
                    model.translateSong(id, title, part.target, pending.destination, part.title,
                        review.lines, part.existing, includeLyrics = part.missing > 0)
                }
                model.showMessage(R.string.language_ready)
            }
        }) { ScriptText(stringResource(R.string.translate_one)) } },
            dismissButton = { SmallAction({ consent = null }) { ScriptText(stringResource(R.string.cancel)) } })
    }
    if (compare != null || consent != null) return null
    return { mode: SongTextMode, manual: Boolean ->
        launch {
            val target = TextLanguage.CHINESE
            val lines = model.lyrics.load(id, model.library.grantedTreeDocument(id)).lines
            val needsChinese = target in mode.options.lyricTargets && !isSource(target, sourceLyricsTag(lines))
            val current = if (needsChinese) languages.equivalents(id, title, lines, target) else emptyList()
            val missing = current.indices.any { lines[it].text.isNotBlank() && current[it].isBlank() }
            val result = when {
                !needsChinese || (!missing && !manual) -> PublishedResult()
                !model.settings.value.supports(DiscoverModule.LYRICS, Capability.TRANSLATION) -> PublishedResult(disabled = true)
                else -> model.publishedLyrics(id, title, lines)
            }
            currentCoroutineContext().ensureActive()
            val review = TranslationReview(mode, lines, current, result, manual)
            val best = if (manual) result.candidates.firstOrNull() else result.verifiedFill(current)
            val uncertain = result.candidates.filter { item -> !item.verified && item.lines.indices.any { i ->
                current[i].isBlank() && item.lines[i].isNotBlank()
            } }
            when {
                manual && best == null -> model.showMessage(when {
                    result.disabled -> R.string.translation_disabled
                    result.unavailable -> R.string.translation_unavailable
                    else -> R.string.translation_missing
                })
                best == null && uncertain.isNotEmpty() -> compare = review.copy(result = result.copy(candidates = uncertain))
                best == null -> finish(review)
                manual -> compare = review
                else -> {
                    val merged = model.applyPublishedTranslation(id, title, lines, current, best, emptySet())
                    val alternatives = uncertain.filter { item -> item.lines.indices.any { i ->
                        merged[i].isBlank() && item.lines[i].isNotBlank()
                    } }
                    if (alternatives.isEmpty()) finish(review.copy(existing = merged))
                    else compare = review.copy(existing = merged, result = result.copy(candidates = alternatives))
                }
            }
        }
    }
}

@Composable
private fun TranslationComparison(review: TranslationReview, close: () -> Unit,
    apply: (PublishedTranslation, Set<Int>) -> Unit, skip: (() -> Unit)?) {
    var index by remember(review) { mutableIntStateOf(0) }
    val candidate = review.result.candidates[index]
    val changes = remember(candidate) { candidate.lines.indices.filter { i ->
        candidate.lines[i].isNotBlank() && review.existing[i] != candidate.lines[i]
    } }
    var selected by remember(candidate, changes) { mutableStateOf(changes.toSet()) }
    var replaceAll by remember(candidate) { mutableStateOf(false) }
    val missing = changes.count { review.existing[it].isBlank() }
    val list = rememberLazyListState()
    var choosing by remember(review) { mutableStateOf(false) }
    val options = review.result.candidates
    if (choosing) {
        DetailPanel(stringResource(R.string.candidate_sources), { choosing = false }) {
            CandidateList(options, { it.source.name + "/" + it.remoteId }) { i, option ->
                CandidateRow(i, options.size, option.source.label,
                    subtitle = option.lines.firstOrNull { it.isNotBlank() }.orEmpty(),
                    detail = stringResource(if (option.verified) R.string.translation_preview else R.string.translation_uncertain),
                    selected = index == i) {
                    index = i
                    choosing = false
                }
            }
        }
        return
    }
    if (!replaceAll) DetailPanel(stringResource(R.string.compare_translation), close, footer = {
        if (selected.isNotEmpty()) PrimaryAction(stringResource(R.string.translation_selected, selected.size), true) {
            if (selected.size == changes.size && missing < changes.size) replaceAll = true else apply(candidate, selected)
        } else PrimaryAction(stringResource(R.string.translation_fill, missing), missing > 0) {
            apply(candidate, emptySet())
        }
    }) {
        TrackedColumn(Modifier.fillMaxWidth().testTag("translation-comparison"), state = list) {
            item {
                if (options.size > 1) PanelRow(stringResource(R.string.candidate_sources),
                    detail = candidateOrdinal(index) + "  ·  " + candidate.source.label) { choosing = true }
                else SectionHeader(candidate.source.label)
                ScriptText(stringResource(if (candidate.verified) R.string.translation_preview else R.string.translation_uncertain),
                    style = MaterialTheme.typography.body2, color = supportingColor())
                if (changes.isEmpty()) ScriptText(stringResource(R.string.translation_identical))
                else SelectAll(selected.size, changes.size, Modifier.fillMaxWidth().testTag("translation-select-all")) {
                    selected = if (it) changes.toSet() else emptySet()
                }
                SmallAction({ replaceAll = true }, enabled = changes.isNotEmpty()) {
                    ScriptText(stringResource(R.string.translation_replace_all))
                }
                if (skip != null) SmallAction(skip) { ScriptText(stringResource(R.string.translation_skip)) }
                Divider()
            }
            items(review.lines.size) { i ->
                val checked = i in selected
                Row(Modifier.fillMaxWidth().toggleable(checked, enabled = i in changes, role = Role.Checkbox) {
                    selected = if (it) selected + i else selected - i
                }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CandidateNumber(i, review.lines.size)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        ScriptText(review.lines[i].text, style = MaterialTheme.typography.subtitle1)
                        ScriptText(stringResource(R.string.translation_current, review.existing[i].ifBlank { "—" }),
                            color = supportingColor(), style = MaterialTheme.typography.body2)
                        ScriptText(stringResource(R.string.translation_candidate, candidate.lines[i].ifBlank { "—" }),
                            color = if (i in changes) MaterialTheme.colors.primary else supportingColor(),
                            style = MaterialTheme.typography.body2)
                    }
                    Checkbox(checked, onCheckedChange = null, enabled = i in changes)
                }
                Divider()
            }
        }
    }
    if (replaceAll) ConfirmDialog(stringResource(R.string.translation_replace_all),
        pluralStringResource(R.plurals.translation_replace_warning, changes.size, changes.size), { replaceAll = false },
        { replaceAll = false; apply(candidate, changes.toSet()) }, R.string.translation_replace_all)
}
