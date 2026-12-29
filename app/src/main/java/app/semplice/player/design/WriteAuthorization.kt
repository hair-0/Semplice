package app.semplice.player.design

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import app.semplice.player.design.ScriptText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import app.semplice.player.ExtensionHost
import app.semplice.player.MetadataWriteFailure
import app.semplice.player.R
import app.semplice.player.WriteGrant
import app.semplice.player.WriteRequest
import app.semplice.player.ai.WorkflowAuthorization
import app.semplice.player.library.sameContentAs
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class PendingWrite(val request: WriteRequest) {
    val answer = CompletableDeferred<WriteGrant?>()

    fun launch(block: () -> Unit) {
        try {
            block()
        } catch (error: Exception) {
            answer.completeExceptionally(MetadataWriteFailure(R.string.metadata_picker_failed, error))
        }
    }
}

/** Each request owns its ActivityResult registration, so a late result cannot authorize another save. */
@Composable
internal fun rememberWriteAuthorization(model: ExtensionHost): WorkflowAuthorization {
    var current by remember(model) { mutableStateOf<PendingWrite?>(null) }
    val pending = current
    if (pending != null) key(pending) {
        DisposableEffect(pending) {
            onDispose { pending.answer.complete(null) }
        }
        when (val request = pending.request) {
            is WriteRequest.Consent -> {
                val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
                    pending.answer.complete(if (it.resultCode == Activity.RESULT_OK) WriteGrant(request.uri) else null)
                }
                LaunchedEffect(pending) {
                    pending.launch { consent.launch(IntentSenderRequest.Builder(request.sender).build()) }
                }
            }
            is WriteRequest.ChooseDocument -> DocumentAuthorization(model, pending, request)
        }
    }
    return remember(model) {
        { request ->
            withContext(Dispatchers.Main.immediate) {
                if (current != null) throw MetadataWriteFailure(R.string.metadata_write_pending)
                val ticket = PendingWrite(request)
                current = ticket
                try { ticket.answer.await() } finally {
                    ticket.answer.cancel()
                    current = null
                }
            }
        }
    }
}

@Composable
private fun DocumentAuthorization(model: ExtensionHost, pending: PendingWrite, request: WriteRequest.ChooseDocument) {
    val scope = rememberCoroutineScope()
    var choosing by remember { mutableStateOf(true) }
    val context = model.applicationContext
    val track = request.track
    fun receive(uri: Uri?, folder: Boolean, flags: Int = 0) {
        if (uri == null) {
            pending.answer.complete(null)
            return
        }
        scope.launch {
            try {
                val target = withContext(Dispatchers.IO) {
                    if (!track.sameContentAs(model.library.track(track.id)))
                        throw MetadataWriteFailure(R.string.metadata_file_changed)
                    val file = if (folder) model.library.grantWriteFolder(track.id, uri)
                        ?: throw MetadataWriteFailure(R.string.metadata_wrong_folder) else uri
                    if (!context.sempliceGraph.fileTags.sameFile(track, file))
                        throw MetadataWriteFailure(R.string.metadata_choose_original)
                    val access = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    if (!folder && flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0 &&
                        access and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0) {
                        // Providers may offer access for just this activity. That is sufficient for this save.
                        runCatching { context.contentResolver.takePersistableUriPermission(file, access) }
                    }
                    WriteGrant(file)
                }
                pending.answer.complete(target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                pending.answer.completeExceptionally(e as? MetadataWriteFailure
                    ?: MetadataWriteFailure(R.string.metadata_write_denied, e))
            }
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { receive(it, true) }
    val single = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val data = it.data?.takeIf { _ -> it.resultCode == Activity.RESULT_OK }
        receive(data?.data, false, data?.flags ?: 0)
    }
    val downloadRoot = track.folder.trim('/').equals("Download", ignoreCase = true) &&
        android.os.Build.VERSION.SDK_INT >= 30
    fun chooseFile() {
        choosing = false
        pending.launch {
            single.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
                .putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(track.documentUri ?: track.uri))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION))
        }
    }
    val initial by androidx.compose.runtime.produceState<Uri?>(null, track.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { app.semplice.player.library.SongFiles(context, model.library).folder(track.id).directory }.getOrNull()
        }
    }
    if (downloadRoot && !request.directoryOnly) {
        LaunchedEffect(pending) { chooseFile() }
        return
    }
    if (choosing) GlassAlert({ pending.answer.complete(null) },
        title = { Text(stringResource(R.string.metadata_grant_folder)) },
        text = { Text(stringResource(R.string.metadata_grant_hint) + "\n" + track.title) },
        confirmButton = { PillAction({
            choosing = false
            pending.launch { folder.launch(initial) }
        }) { Text(stringResource(R.string.metadata_grant_folder)) } },
        dismissButton = {
            if (request.directoryOnly) SmallAction({ pending.answer.complete(null) }) { Text(stringResource(R.string.cancel)) }
            else SmallAction(::chooseFile) { Text(stringResource(R.string.metadata_single_file)) }
        })
}
