package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import app.semplice.player.plugins.PublishedTranslation
import app.semplice.player.plugins.PublishedResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import app.semplice.player.ai.translationDestination
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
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
    val request = if (id == null) null else translationAction(model, id, title, { busy = it }, close)
    val revision by languages.revision.collectAsStateWithLifecycle()
    val undo by produceState(false, id, title, revision) { value = id != null && languages.canUndo(id, title) }
    GlassAlert({ if (!busy) close() }, title = { ScriptText(stringResource(R.string.song_language)) }, text = {
        Column {
            Text(stringResource(R.string.linked_language_hint))
            Row(Modifier.horizontalScroll(rememberScrollState())) { TextLanguage.entries.forEach { mode ->
                ChoicePill(stringResource(when (mode) {
                    TextLanguage.ORIGINAL -> R.string.original_text
                    TextLanguage.CHINESE -> R.string.language_chinese_text
                    TextLanguage.JAPANESE -> R.string.language_japanese_text
                }), !selection.bilingual && selection.language == mode, { selection = selection.copy(language = mode, bilingual = false) })
            } }
            if (id != null) ChoicePill(stringResource(R.string.bilingual_lyrics), selection.bilingual, {
                selection = selection.copy(language = TextLanguage.ORIGINAL, bilingual = true)
            })
            Row(Modifier.horizontalScroll(rememberScrollState())) { ChineseForm.entries.forEach { form ->
                ChoicePill(stringResource(when (form) {
                    ChineseForm.ORIGINAL -> R.string.original_script
                    ChineseForm.SIMPLIFIED -> R.string.simplified_text
                    ChineseForm.TRADITIONAL -> R.string.traditional_text
                }), selection.form == form, { selection = selection.copy(form = form) })
            } }
            if (id != null) {
                PillAction({
                    request?.invoke(selection.copy(language = TextLanguage.ORIGINAL, bilingual = true), true)
                }, enabled = !busy) { ScriptText(stringResource(R.string.lookup_translation)) }
                if (undo) TextButton({
                    scope.launch {
                        try {
                            busy = true
                            val source = model.lyrics.load(id, model.library.grantedTreeDocument(id))
                            if (languages.undo(id, title, source.lines)) model.showMessage(R.string.translation_reverted)
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { error = R.string.lyric_changed }
                        finally { busy = false }
                    }
                }, enabled = !busy) { ScriptText(stringResource(R.string.undo_translation)) }
                TextButton({ scope.launch {
                    try {
                        if (model.exportSongLanguage(id, title, selection)) model.showMessage(R.string.lyric_exported)
                        else picker.launch(title.take(100).replace('/', '_') + ".display.lrc")
                    } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { error = R.string.player_lyrics_failed }
                } }, enabled = !busy) { Text(stringResource(R.string.export_visible_lyrics)) }
                TextButton({ languages.choose(id, null); close() }, enabled = !busy) { Text(stringResource(R.string.use_global)) }
                if (selection.language != TextLanguage.ORIGINAL && !selection.bilingual) TextButton({
                    request?.invoke(selection, false)
                }, enabled = !busy) { Text(stringResource(R.string.translate_song)) }
            }
            if (busy) LinearProgressIndicator()
            if (error != 0) Text(stringResource(error), color = MaterialTheme.colors.error)
        }
    }, confirmButton = { PillAction({
            if (selection.bilingual && request != null) request(selection, false)
            else { languages.choose(id, selection); close() }
        }, enabled = !busy) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun BilingualButton(model: MainViewModel, id: String, title: String, tint: Color) = key(id, title) {
    val scope = rememberCoroutineScope()
    val revision by model.languages.revision.collectAsStateWithLifecycle()
    val mode = remember(revision) { model.languages.mode(id) }
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val request = translationAction(model, id, title, { busy = it }, {})
    if (menu) SongLanguageDialog(model, id, title) { menu = false }
    Box(Modifier.size(48.dp).testTag("lyric-bilingual").combinedClickable(enabled = !busy, role = Role.Button,
        onLongClickLabel = stringResource(R.string.song_language), onLongClick = { menu = true }, onClick = {
            scope.launch {
                var shouldRequest = false
                try {
                    busy = true
                    val source = model.lyrics.load(id, model.library.grantedTreeDocument(id))
                    if (lyricLanguage(source.lines, title) == OriginalLanguage.CHINESE) {
                        val form = withContext(Dispatchers.Default) {
                            model.languages.nextChineseForm(mode.form, title + source.lines.take(48).joinToString("") { it.text })
                        }
                        model.languages.choose(id, SongTextMode(form = form))
                    } else if (mode.bilingual) {
                        model.languages.choose(id, mode.copy(language = TextLanguage.ORIGINAL, bilingual = false))
                    } else shouldRequest = true
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { model.showMessage(R.string.player_lyrics_failed) }
                finally { busy = false }
                if (shouldRequest) request(mode.copy(language = TextLanguage.ORIGINAL, bilingual = true), false)
            }
        }), contentAlignment = Alignment.Center) {
        GlyphIcon(Glyph.Translate, stringResource(R.string.lyric_quick_language),
            tint = if (mode.bilingual || mode.form != ChineseForm.ORIGINAL) LocalDecorativeAccent.current else tint)
        if (busy) CircularProgressIndicator(Modifier.size(30.dp), strokeWidth = 2.dp)
    }
}

private data class TranslationReview(
    val mode: SongTextMode, val lines: List<LyricLine>, val existing: List<String>, val result: PublishedResult,
    val manualSearch: Boolean,
)
private data class TranslationPrompt(
    val review: TranslationReview, val destination: String, val target: TextLanguage, val missing: Int,
)

@Composable
private fun translationAction(model: MainViewModel, id: String, title: String, busy: (Boolean) -> Unit,
    done: () -> Unit): (SongTextMode, Boolean) -> Unit = key(id, title) {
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
        val mode = review.mode
        val target = if (mode.bilingual) TextLanguage.CHINESE else mode.language
        val needsName = !mode.bilingual && !languages.available(id, title, target) && title.isNotBlank()
        val missing = review.lines.indices.count { review.lines[it].text.isNotBlank() && review.existing[it].isBlank() }
        if (review.existing.any(String::isNotBlank)) languages.choose(id, mode)
        if ((!needsName && missing == 0) || review.manualSearch) {
            done()
            return
        }
        if (!model.aiEnabled.value) {
            model.showMessage(when {
                review.result.disabled -> R.string.translation_disabled
                review.result.unavailable -> R.string.translation_unavailable
                else -> R.string.ai_disabled
            })
            return
        }
        val info = model.aiTools.profiles.activeInfo()
        if (!info.configured) { model.showMessage(R.string.ai_configure_first); return }
        // Endpoint consent from earlier releases never replaces this song-specific decision.
        consent = TranslationPrompt(review, info.translationDestination, target, missing)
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
        GlassAlert({ consent = null }, title = { ScriptText(stringResource(R.string.translate_one)) },
            text = { Column {
                ScriptText(title, style = MaterialTheme.typography.subtitle1)
                if (pending.missing > 0 && pending.target == TextLanguage.CHINESE) {
                    ScriptText(stringResource(when {
                        review.result.disabled -> R.string.translation_disabled
                        review.result.unavailable -> R.string.translation_unavailable
                        else -> R.string.translation_incomplete
                    }))
                }
                if (pending.missing == 0) {
                    ScriptText(stringResource(R.string.translation_title_only, pending.destination))
                } else {
                    ScriptText(pluralStringResource(R.plurals.translation_confirm, pending.missing, pending.missing, pending.destination))
                    if (!review.mode.bilingual && !languages.available(id, title, pending.target))
                        ScriptText(stringResource(R.string.translation_send_title))
                }
            } },
            confirmButton = { PillAction({
                consent = null
                launch {
                    model.translateSong(id, title, pending.target, pending.destination, !review.mode.bilingual,
                        review.lines, review.existing)
                    languages.choose(id, review.mode)
                    done()
                }
            }) { ScriptText(stringResource(R.string.translate_one)) } },
            dismissButton = { TextButton({ consent = null }) { ScriptText(stringResource(R.string.cancel)) } })
    }
    return@key { mode: SongTextMode, manual: Boolean ->
        launch {
            val target = if (mode.bilingual) TextLanguage.CHINESE else mode.language
            val lines = model.lyrics.load(id, model.library.grantedTreeDocument(id)).lines
            if (lines.isEmpty() && (mode.bilingual || manual)) { model.showMessage(R.string.player_no_lyrics); return@launch }
            val current = languages.equivalents(id, title, lines, target)
            val missing = lines.indices.any { lines[it].text.isNotBlank() && current[it].isBlank() }
            val result = if (target == TextLanguage.CHINESE && (missing || manual))
                model.publishedLyrics(id, title, lines) else PublishedResult()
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
    var selected by remember(candidate) { mutableStateOf(emptySet<Int>()) }
    var replaceAll by remember(candidate) { mutableStateOf(false) }
    val missing = changes.count { review.existing[it].isBlank() }
    GlassAlert(close, title = { ScriptText(stringResource(R.string.compare_translation)) }, text = {
        Column {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                review.result.candidates.forEachIndexed { i, item ->
                    ChoicePill(item.source.label + " · " + item.remoteId, i == index, { index = i })
                }
            }
            ScriptText(stringResource(if (candidate.verified) R.string.translation_preview else R.string.translation_uncertain),
                style = MaterialTheme.typography.body2)
            LazyColumn(Modifier.heightIn(max = 290.dp).fillMaxWidth().testTag("translation-comparison")) {
                items(review.lines.indices.toList()) { i ->
                    val checked = i in selected
                    Row(Modifier.fillMaxWidth().toggleable(checked, enabled = i in changes, role = Role.Checkbox) {
                        selected = if (it) selected + i else selected - i
                    }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked, onCheckedChange = null, enabled = i in changes)
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            ScriptText(review.lines[i].text, style = MaterialTheme.typography.subtitle2)
                            ScriptText(stringResource(R.string.translation_current, review.existing[i].ifBlank { "—" }),
                                color = supportingColor(), style = MaterialTheme.typography.body2)
                            ScriptText(stringResource(R.string.translation_candidate, candidate.lines[i].ifBlank { "—" }),
                                color = MaterialTheme.colors.primary, style = MaterialTheme.typography.body2)
                        }
                    }
                }
            }
            if (changes.isEmpty()) ScriptText(stringResource(R.string.translation_identical))
            PillAction({ apply(candidate, emptySet()) }, enabled = missing > 0) {
                ScriptText(stringResource(R.string.translation_fill, missing))
            }
            TextButton({ apply(candidate, selected) }, enabled = selected.isNotEmpty()) {
                ScriptText(stringResource(R.string.translation_selected, selected.size))
            }
            TextButton({ replaceAll = true }, enabled = changes.isNotEmpty()) {
                ScriptText(stringResource(R.string.translation_replace_all))
            }
        }
    }, confirmButton = { TextButton(close) { ScriptText(stringResource(R.string.cancel)) } },
        dismissButton = skip?.let { { TextButton(it) { ScriptText(stringResource(R.string.translation_skip)) } } })
    if (replaceAll) ConfirmDialog(stringResource(R.string.translation_replace_all),
        pluralStringResource(R.plurals.translation_replace_warning, changes.size, changes.size), { replaceAll = false },
        { replaceAll = false; apply(candidate, changes.toSet()) }, R.string.translation_replace_all)
}
