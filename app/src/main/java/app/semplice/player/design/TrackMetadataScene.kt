package app.semplice.player.design

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import app.semplice.player.design.ScriptText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.MetadataWriteFailure
import app.semplice.player.writeMetadata
import app.semplice.player.R
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import app.semplice.player.library.AudioInspection
import app.semplice.player.library.AudioRename
import app.semplice.player.library.EmbeddedMetadata
import app.semplice.player.library.IndexStatus
import app.semplice.player.library.NamePattern
import app.semplice.player.library.RenameStatus
import app.semplice.player.library.audioName
import app.semplice.player.library.fields
import app.semplice.player.library.inspectAudio
import app.semplice.player.library.lrcName
import app.semplice.player.library.pendingFields
import app.semplice.player.library.renameAudio
import app.semplice.player.library.sameContentAs
import app.semplice.player.library.tags
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.playback.QueueSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun TrackMetadataScene(model: MainViewModel, id: String, song: QueueSong?, onBack: () -> Unit) {
    val track by remember(model, id) { model.library.observeTrack(id) }.collectAsStateWithLifecycle(null)
    val aiEnabled by model.aiEnabled.collectAsStateWithLifecycle()
    var findTags by rememberSaveable(id) { mutableStateOf(false) }
    TopLine(stringResource(R.string.metadata_title), onBack) {
        if (aiEnabled && track != null) GlyphButton(Glyph.AudioAI, stringResource(R.string.ai_fix_metadata),
            { findTags = true }, Modifier.testTag("metadata-ai"))
    }
    if (aiEnabled && findTags && track != null) extensionPanels.AiBatchDialog(model, setOf(id)) { findTags = false }
    val current = track
    if (current != null) EditableTags(model, current)
    else TrackedColumn(contentPadding = PaddingValues(20.dp), modifier = Modifier.navigationBarsPadding()) {
        item {
            if (song != null && song.id.startsWith("plugin:")) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("metadata-read-only")) {
                    Text(song.title, style = MaterialTheme.typography.h6)
                    Text(song.artist)
                    Text(song.album, color = supportingColor())
                    Text(stringResource(R.string.metadata_online), color = supportingColor())
                }
            } else Text(stringResource(R.string.metadata_no_track))
        }
    }
}

private data class ReviewedEdit(
    val track: Track, val file: EmbeddedMetadata, val tags: TrackTags,
    val selected: Set<String>, val name: AudioRename?,
) {
    val changed = file.differs(tags, selected)
}

@Composable
private fun EditableTags(model: MainViewModel, track: Track) {
    val context = LocalContext.current
    val settings by model.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var title by rememberSaveable(track.id) { mutableStateOf(track.title) }
    var artist by rememberSaveable(track.id) { mutableStateOf(track.artist) }
    var album by rememberSaveable(track.id) { mutableStateOf(track.album) }
    var revision by remember { mutableIntStateOf(0) }
    val authorize = rememberWriteAuthorization(model)
    var confirmOriginal by remember(track.id) { mutableStateOf<ReviewedEdit?>(null) }
    val baselineSaver = remember(track.id) {
        androidx.compose.runtime.saveable.listSaver<Track, String>(
            save = { listOf(it.uri, it.documentUri.orEmpty(), it.title, it.artist, it.album,
                it.dateModified.toString(), it.size.toString(), it.available.toString()) },
            restore = { track.copy(uri = it[0], documentUri = it[1].ifEmpty { null },
                title = it[2], artist = it[3], album = it[4], dateModified = it[5].toLong(),
                size = it[6].toLong(), available = it[7].toBoolean()) },
        )
    }
    var baseline by rememberSaveable(track.id, stateSaver = baselineSaver) { mutableStateOf(track) }
    var rename by rememberSaveable(track.id) { mutableStateOf(false) }
    var pattern by rememberSaveable(track.id) { mutableStateOf(NamePattern.TITLE) }
    var custom by rememberSaveable(track.id) { mutableStateOf("") }
    var sidecar by rememberSaveable(track.id) { mutableStateOf(false) }
    var outcome by rememberSaveable(track.id) { mutableStateOf(intArrayOf()) }
    var keepCurrent by remember(track.id) { mutableStateOf(false) }
    var localBusy by remember { mutableStateOf(false) }
    var problem by rememberSaveable(track.id) { mutableIntStateOf(0) }
    val snapshot by produceState<AudioInspection?>(null, track, revision) {
        value = null
        try { value = context.inspectAudio(track) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { problem = R.string.metadata_file_changed }
    }
    val current = snapshot
    val info = current?.file
    val embedded = current?.embedded
    val details by remember(track.id) { model.recordingDetails(track.id) }.collectAsStateWithLifecycle(null)
    val busy = localBusy
    val draft = TrackTags(title, artist, album)
    val proposed = draft.normalized()
    val nextName = info?.let { audioName(it.name, proposed, pattern, custom) }
    val change = if (rename && info != null && nextName != null && nextName != info.name)
        AudioRename(info.name, nextName, sidecar) else null
    val selected = pendingFields(draft, baseline.tags(), current?.local)
    fun useTags(tags: TrackTags) {
        title = tags.title
        artist = tags.artist
        album = tags.album
    }
    LaunchedEffect(track, localBusy) {
        if (!localBusy && (draft == baseline.tags() || proposed == track.tags())) {
            baseline = track
            useTags(track.tags())
        }
    }
    fun write(original: Track, restore: Boolean = false, review: ReviewedEdit? = null) {
        if (busy) return
        localBusy = true
        problem = 0
        outcome = intArrayOf()
        scope.launch {
            try {
                val receipt = model.writeMetadata(original, review?.tags ?: draft, authorize, restoring = restore,
                    textFields = review?.selected, expectedFile = review?.file)
                val status = review?.name?.let { model.renameAudio(original, it, receipt, authorize) }
                val message = when {
                    restore -> R.string.metadata_recovered
                    review?.changed?.isEmpty() == true -> R.string.metadata_unchanged
                    else -> R.string.metadata_saved
                }
                val renamed = when (status) {
                    RenameStatus.COLLISION -> R.string.metadata_collision
                    RenameStatus.DENIED -> R.string.metadata_rename_denied
                    RenameStatus.FAILED -> R.string.metadata_rename_failed
                    RenameStatus.CHECK_NAME -> R.string.metadata_check_name
                    RenameStatus.LYRICS_FAILED -> R.string.metadata_lrc_failed
                    RenameStatus.RENAMED -> R.string.metadata_renamed
                    null -> if (restore) null else R.string.metadata_name_unchanged
                }
                outcome = listOfNotNull(message, renamed,
                    R.string.metadata_pending.takeIf { receipt.index == IndexStatus.PENDING })
                    .toIntArray()
                model.showMessage(if (status == null) message else renamed ?: message)
                if (status == RenameStatus.RENAMED || status == RenameStatus.LYRICS_FAILED) rename = false
                model.library.track(original.id)?.let { baseline = it; useTags(it.tags()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: MetadataWriteFailure) {
                problem = e.reason
            } catch (_: Exception) {
                problem = R.string.metadata_write_failed
            } finally {
                revision++
                localBusy = false
            }
        }
    }

    if (keepCurrent) GlassAlert({ keepCurrent = false },
        title = { Text(stringResource(R.string.metadata_keep_current)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.metadata_keep_current_hint))
                OriginalBackupFolder()
            }
        },
        confirmButton = { PillAction({
            keepCurrent = false
            scope.launch {
                localBusy = true
                problem = 0
                try {
                    model.fileTags.archiveRecovery(track)
                    model.showMessage(R.string.metadata_archived)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    problem = R.string.metadata_archive_failed
                } finally {
                    revision++
                    localBusy = false
                }
            }
        }, enabled = !busy) { Text(stringResource(R.string.metadata_archive_original)) } },
        dismissButton = { SmallAction({ keepCurrent = false }) { Text(stringResource(R.string.cancel)) } })
    confirmOriginal?.let { review ->
        GlassAlert({ confirmOriginal = null },
            title = { Text(stringResource(R.string.metadata_save_file)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val labels = mapOf("TITLE" to R.string.metadata_track_title, "ARTIST" to R.string.metadata_artist,
                    "ALBUM" to R.string.metadata_album)
                if (review.changed.isEmpty()) Text(stringResource(R.string.metadata_no_edit))
                else {
                    Text(stringResource(R.string.metadata_file_scope))
                    review.tags.fields().filterKeys { it in review.changed }.forEach { (field, value) ->
                        DetailLine(stringResource(labels.getValue(field)),
                            review.file.values[field]?.joinToString("; ").orEmpty().ifBlank { "—" } + " → " + value.ifBlank { "—" })
                    }
                }
                if (review.name == null) Text(stringResource(R.string.metadata_name_unchanged))
                else {
                    Text(review.name.before + " → " + review.name.after)
                    if (review.name.lyrics) Text(review.name.before.lrcName() + " → " + review.name.after.lrcName())
                    Text(stringResource(R.string.metadata_name_warning))
                }
            } },
            confirmButton = { PillAction({ confirmOriginal = null; write(review.track, review = review) },
                Modifier.testTag("metadata-confirm")) {
                Text(stringResource(R.string.metadata_save_file))
            } },
            dismissButton = { SmallAction({ confirmOriginal = null }) { Text(stringResource(R.string.cancel)) } })
    }

    TrackedColumn(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().testTag("metadata-details"),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            OutlinedTextField(title, { title = it.take(250) }, Modifier.fillMaxWidth().testTag("metadata-track-title"),
                label = { Text(stringResource(R.string.metadata_track_title)) }, singleLine = true, enabled = !busy, visualTransformation = scriptInput())
        }
        item {
            OutlinedTextField(artist, { artist = it.take(250) }, Modifier.fillMaxWidth().testTag("metadata-artist"),
                label = { Text(stringResource(R.string.metadata_artist)) }, singleLine = true, enabled = !busy, visualTransformation = scriptInput())
        }
        item {
            OutlinedTextField(album, { album = it.take(250) }, Modifier.fillMaxWidth().testTag("metadata-album"),
                label = { Text(stringResource(R.string.metadata_album)) }, singleLine = true, enabled = !busy, visualTransformation = scriptInput())
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DetailLine(stringResource(R.string.metadata_duration), formatTime(track.durationMs))
                details?.releaseYear?.let { Text(stringResource(R.string.ai_release_year, it), color = supportingColor()) }
                details?.trackNumber?.let { Text(stringResource(R.string.ai_track_number, it), color = supportingColor()) }
                val file = info
                if (file != null) {
                    DetailLine(stringResource(R.string.metadata_format), file.format)
                    DetailLine(stringResource(R.string.metadata_size), Formatter.formatFileSize(context, file.size))
                    DetailLine(stringResource(R.string.metadata_source), listOf(track.folder, file.name)
                        .filter(String::isNotBlank).joinToString(" / "))
                    DetailLine(stringResource(R.string.metadata_embedded), embedded?.let { data ->
                        listOf("TITLE", "ARTIST", "ALBUM").joinToString(" / ") {
                            data.values[it]?.joinToString("; ").orEmpty().ifBlank { "—" }
                        }
                    } ?: stringResource(R.string.metadata_no_read))
                    current.indexed?.let { DetailLine(stringResource(R.string.metadata_index),
                        it.fields().values.joinToString(" / ") { name -> name.ifBlank { "—" } }) }
                    SmallAction({ revision++; outcome = intArrayOf(); problem = 0 },
                        enabled = !busy) { Text(stringResource(R.string.metadata_refresh)) }
                    if (!baseline.sameContentAs(track) && !busy) {
                        Text(stringResource(R.string.metadata_file_changed), color = MaterialTheme.colors.error)
                        SmallAction({ baseline = track; useTags(track.tags()); revision++ }) {
                            Text(stringResource(R.string.metadata_reload))
                        }
                    }
                }
            }
        }
        if (info?.canWriteFormat == true && !info.recovery) item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SwitchRow(stringResource(R.string.metadata_rename), null, rename, !busy, "metadata-rename") { rename = it }
                if (rename) {
                    val options = listOf(R.string.metadata_track_title, R.string.metadata_title_artist,
                        R.string.metadata_artist_title, R.string.metadata_custom)
                    NamePattern.entries.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            pair.forEach { option ->
                                ChoicePill(stringResource(options[option.ordinal]), pattern == option,
                                    { if (!busy) pattern = option }, Modifier.weight(1f))
                            }
                        }
                    }
                    if (pattern == NamePattern.CUSTOM) OutlinedTextField(custom, { custom = it.take(250) },
                        Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                        label = { Text(stringResource(R.string.metadata_custom)) })
                    Text(info.name + " → " + (nextName ?: "—"), Modifier.testTag("metadata-name-preview"))
                    SwitchRow(stringResource(R.string.metadata_rename_lrc), stringResource(R.string.metadata_lrc_folder),
                        sidecar, !busy && change != null, "metadata-rename-lrc") { sidecar = it }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(if (settings.writeFileTags) R.string.metadata_default_file else R.string.metadata_default_local),
                    color = supportingColor(), style = MaterialTheme.typography.body2)
                if (outcome.isNotEmpty()) Text(outcome.map { stringResource(it) }.joinToString(" "),
                    Modifier.testTag("metadata-result"))
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (problem != 0) Text(stringResource(problem), color = MaterialTheme.colors.error)
                if (info?.recovery == true) {
                    Text(stringResource(R.string.metadata_recovery_needed), style = MaterialTheme.typography.body2)
                    PillAction({ write(track, restore = true) }, enabled = !busy) {
                        Text(stringResource(R.string.metadata_recover))
                    }
                    SmallAction({ keepCurrent = true }, enabled = !busy) {
                        Text(stringResource(R.string.metadata_keep_current))
                    }
                }
                val fileAction: @Composable () -> Unit = {
                    PillAction({
                        if (embedded != null) confirmOriginal = ReviewedEdit(track, embedded, proposed, selected, change)
                    }, Modifier.fillMaxWidth().testTag("metadata-save-file"),
                        enabled = !busy && title.isNotBlank() && info?.canWriteFormat == true &&
                            embedded != null && baseline.sameContentAs(track) && (!rename || nextName != null)) {
                        Text(stringResource(R.string.metadata_save_file))
                    }
                    if (info?.canWriteFormat == false) Text(stringResource(R.string.metadata_unwritable),
                        style = MaterialTheme.typography.body2)
                }
                if (settings.writeFileTags && info?.recovery != true) fileAction()
                PillAction(onClick = {
                    scope.launch {
                        localBusy = true
                        problem = 0
                        try {
                            outcome = intArrayOf()
                            model.editMetadata(track.id, draft)
                            model.library.track(track.id)?.let { baseline = it; useTags(it.tags()) }
                            revision++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            problem = R.string.action_failed
                        } finally {
                            localBusy = false
                        }
                    }
                }, enabled = !busy && info?.recovery != true && title.isNotBlank() && baseline.sameContentAs(track), modifier = Modifier.fillMaxWidth().testTag("metadata-save-local")) {
                    Text(stringResource(R.string.metadata_save_local))
                }
                if (!settings.writeFileTags && info?.recovery != true) fileAction()
                PillAction(onClick = {
                    scope.launch {
                        localBusy = true
                        try {
                            val original = model.library.originalTags(track.id) ?: return@launch
                            model.editMetadata(track.id, null)
                            outcome = intArrayOf()
                            useTags(original)
                            revision++
                            problem = 0
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            problem = R.string.action_failed
                        } finally {
                            localBusy = false
                        }
                    }
                }, Modifier.fillMaxWidth(), enabled = !busy && info?.recovery != true) { Text(stringResource(R.string.metadata_restore)) }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, text: String) {
    if (text.isNotBlank()) Text("$label · $text", style = MaterialTheme.typography.body2, color = supportingColor())
}
