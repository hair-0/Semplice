package app.semplice.player.design

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import app.semplice.player.design.ScriptText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import app.semplice.player.MetadataResult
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

private data class WriteAttempt(val uri: Uri? = null, val mayAsk: Boolean = true, val restore: Boolean = false)

@Composable
private fun EditableTags(model: MainViewModel, track: Track) {
    val context = LocalContext.current
    val settings by model.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var title by rememberSaveable(track.id) { mutableStateOf(track.title) }
    var artist by rememberSaveable(track.id) { mutableStateOf(track.artist) }
    var album by rememberSaveable(track.id) { mutableStateOf(track.album) }
    var revision by remember { mutableIntStateOf(0) }
    var awaitingRestore by rememberSaveable { mutableStateOf(false) }
    var writing by remember { mutableStateOf<WriteAttempt?>(null) }
    var confirmOriginal by remember(track.id) { mutableStateOf(false) }
    var keepCurrent by remember(track.id) { mutableStateOf(false) }
    var localBusy by remember { mutableStateOf(false) }
    var problem by rememberSaveable(track.id) { mutableIntStateOf(0) }
    val info by produceState<FileTagInfo?>(null, track.uri, revision) {
        value = model.fileTags.info(track)
    }
    val details by remember(track.id) { model.recordingDetails(track.id) }.collectAsStateWithLifecycle(null)
    val busy = writing != null || localBusy
    var askParent by rememberSaveable { mutableStateOf(false) }
    val parent = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            val target = runCatching { model.library.grantWriteFolder(track.id, uri) }.getOrNull()
            if (target != null) writing = WriteAttempt(target, mayAsk = false, restore = awaitingRestore)
            else problem = R.string.metadata_wrong_folder
        }
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) writing = WriteAttempt(mayAsk = false, restore = awaitingRestore)
        else problem = R.string.metadata_write_denied
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val uri = it.data?.data
        if (it.resultCode == Activity.RESULT_OK && uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            writing = WriteAttempt(uri, mayAsk = false, restore = awaitingRestore)
        } else problem = R.string.metadata_write_denied
    }
    LaunchedEffect(writing) {
        val request = writing ?: return@LaunchedEffect
        problem = 0
        awaitingRestore = request.restore
        try {
            when (val result = model.writeMetadata(track.id, TrackTags(title, artist, album), request.uri,
                request.mayAsk, request.restore)) {
                MetadataResult.Saved -> {
                    revision++
                    model.showMessage(if (request.restore) R.string.metadata_recovered else R.string.metadata_saved)
                }
                is MetadataResult.Error -> { problem = result.message; revision++ }
                is MetadataResult.Consent -> consent.launch(IntentSenderRequest.Builder(result.sender).build())
                MetadataResult.ChooseDocument -> {
                    problem = R.string.metadata_choose_original
                    askParent = true
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            problem = R.string.metadata_write_denied
        } finally {
            writing = null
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
    if (confirmOriginal) GlassAlert({ confirmOriginal = false },
        title = { Text(stringResource(R.string.original_backup_confirm)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(listOf(title, artist, album).filter(String::isNotBlank).joinToString(" · "))
                OriginalBackupFolder()
            }
        },
        confirmButton = { PillAction({ confirmOriginal = false; writing = WriteAttempt() }) {
            Text(stringResource(R.string.original_backup_confirm))
        } },
        dismissButton = { SmallAction({ confirmOriginal = false }) { Text(stringResource(R.string.cancel)) } })
    if (askParent) GlassAlert({ askParent = false }, title = { Text(stringResource(R.string.metadata_grant_folder)) },
        text = { Text(stringResource(R.string.metadata_grant_hint)) },
        confirmButton = { SmallAction({ askParent = false; parent.launch(null) }) { Text(stringResource(R.string.metadata_grant_folder)) } },
        dismissButton = { SmallAction({ askParent = false
            picker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION))
        }) { Text(stringResource(R.string.metadata_single_file)) } })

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
                Text(stringResource(if (settings.writeFileTags) R.string.metadata_file_scope else R.string.metadata_local_only),
                    color = supportingColor(), style = MaterialTheme.typography.body2)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (problem != 0) Text(stringResource(problem), color = MaterialTheme.colors.error)
                if (info?.recovery == true) {
                    Text(stringResource(R.string.metadata_recovery_needed), style = MaterialTheme.typography.body2)
                    PillAction({ writing = WriteAttempt(restore = true) }, enabled = !busy) {
                        Text(stringResource(R.string.metadata_recover))
                    }
                    SmallAction({ keepCurrent = true }, enabled = !busy) {
                        Text(stringResource(R.string.metadata_keep_current))
                    }
                } else if (settings.writeFileTags) {
                    PillAction({ confirmOriginal = true },
                        enabled = !busy && title.isNotBlank() && info?.canWriteFormat == true) {
                        Text(stringResource(R.string.metadata_save_file))
                    }
                    if (info?.canWriteFormat == false) Text(stringResource(R.string.metadata_unwritable),
                        style = MaterialTheme.typography.body2)
                }
                OutlinedButton(onClick = {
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
                }, enabled = !busy && title.isNotBlank(), modifier = Modifier.testTag("metadata-save-local")) {
                    Text(stringResource(R.string.metadata_save_local))
                }
                SmallAction(onClick = {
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
                }, enabled = !busy) { Text(stringResource(R.string.metadata_restore)) }
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, text: String) {
    if (text.isNotBlank()) Text("$label · $text", style = MaterialTheme.typography.body2, color = supportingColor())
}
