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
import app.semplice.player.library.FileTagInfo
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
    var confirmOriginal by remember(track.id) { mutableStateOf<Track?>(null) }
    var keepCurrent by remember(track.id) { mutableStateOf(false) }
    var localBusy by remember { mutableStateOf(false) }
    var problem by rememberSaveable(track.id) { mutableIntStateOf(0) }
    val info by produceState<FileTagInfo?>(null, track.uri, revision) {
        value = model.fileTags.info(track)
    }
    val details by remember(track.id) { model.recordingDetails(track.id) }.collectAsStateWithLifecycle(null)
    val busy = localBusy
    fun write(original: Track, restore: Boolean = false) {
        if (busy) return
        localBusy = true
        problem = 0
        val draft = TrackTags(title, artist, album)
        scope.launch {
            try {
                model.writeMetadata(original, draft, authorize, restoring = restore)
                model.showMessage(if (restore) R.string.metadata_recovered else R.string.metadata_saved)
            } catch (e: CancellationException) {
                throw e
            } catch (e: MetadataWriteFailure) {
                problem = e.reason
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
    confirmOriginal?.let { original ->
        GlassAlert({ confirmOriginal = null },
            title = { Text(stringResource(R.string.metadata_save_file)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(listOf(title, artist, album).filter(String::isNotBlank).joinToString(" · "))
                Text(stringResource(R.string.metadata_file_scope))
            } },
            confirmButton = { PillAction({ confirmOriginal = null; write(original) }) {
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
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(if (settings.writeFileTags) R.string.metadata_default_file else R.string.metadata_default_local),
                    color = supportingColor(), style = MaterialTheme.typography.body2)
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
                    PillAction({ confirmOriginal = track }, Modifier.fillMaxWidth().testTag("metadata-save-file"),
                        enabled = !busy && title.isNotBlank() && info?.canWriteFormat == true) {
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
                            model.editMetadata(track.id, TrackTags(title, artist, album))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            problem = R.string.action_failed
                        } finally {
                            localBusy = false
                        }
                    }
                }, enabled = !busy && title.isNotBlank(), modifier = Modifier.fillMaxWidth().testTag("metadata-save-local")) {
                    Text(stringResource(R.string.metadata_save_local))
                }
                if (!settings.writeFileTags && info?.recovery != true) fileAction()
                PillAction(onClick = {
                    scope.launch {
                        localBusy = true
                        try {
                            val original = model.library.originalTags(track.id) ?: return@launch
                            model.editMetadata(track.id, null)
                            title = original.title
                            artist = original.artist
                            album = original.album
                            problem = 0
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            problem = R.string.action_failed
                        } finally {
                            localBusy = false
                        }
                    }
                }, Modifier.fillMaxWidth(), enabled = !busy) { Text(stringResource(R.string.metadata_restore)) }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, text: String) {
    if (text.isNotBlank()) Text("$label · $text", style = MaterialTheme.typography.body2, color = supportingColor())
}
