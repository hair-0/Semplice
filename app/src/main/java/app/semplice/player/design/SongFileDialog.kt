package app.semplice.player.design

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.library.Track
import kotlinx.coroutines.launch

@Composable internal fun SongFileDialog(model: MainViewModel, track: Track, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var confirm by rememberSaveable(track.id) { mutableStateOf(false) }
    var retry by rememberSaveable(track.id) { mutableStateOf(false) }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) scope.launch {
            try { if (retry) check(model.songFiles.delete(track) == null) else model.library.deletedFile(track) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { model.showMessage(R.string.delete_denied) }
            dismiss()
        } else dismiss()
    }
    if (confirm) ConfirmDialog(stringResource(R.string.delete_audio), stringResource(R.string.delete_audio_body, track.title),
        dismiss, {
            scope.launch {
                try {
                    val grant = model.songFiles.delete(track)
                    if (grant == null) dismiss()
                    else { retry = grant.retry; consent.launch(IntentSenderRequest.Builder(grant.request.intentSender).build()) }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { model.showMessage(R.string.delete_denied); dismiss() }
            }
        }, R.string.delete_audio)
    else GlassAlert(dismiss, title = { ScriptText(track.title) }, text = { Column {
        PillAction({ scope.launch {
            try { context.startActivity(model.songFiles.folder(track)) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { model.showMessage(R.string.files_unavailable) }
            dismiss()
        } }) { ScriptText(stringResource(R.string.open_folder)) }
        PillAction({ model.hideTrack(track); dismiss() }) { ScriptText(stringResource(R.string.hide_track)) }
        PillAction({ confirm = true }) { ScriptText(stringResource(R.string.delete_audio)) }
    } }, confirmButton = { TextButton(dismiss) { ScriptText(stringResource(R.string.cancel)) } })
}
