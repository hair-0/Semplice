package app.semplice.player.design

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import app.semplice.player.MainViewModel
import app.semplice.player.MetadataResult
import kotlinx.coroutines.CompletableDeferred

private class PendingWrite { var awaiting: CompletableDeferred<app.semplice.player.WriteGrant?>? = null }

@Composable
internal fun rememberAiWriteAuthorization(): suspend (MetadataResult) -> app.semplice.player.WriteGrant? {
    val pending = remember { PendingWrite() }
    androidx.compose.runtime.DisposableEffect(pending) {
        onDispose { pending.awaiting?.complete(null) }
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        pending.awaiting?.complete(if (it.resultCode == Activity.RESULT_OK) app.semplice.player.WriteGrant() else null)
    }
    val document = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        pending.awaiting?.complete(it.data?.data?.takeIf { _ -> it.resultCode == Activity.RESULT_OK }
            ?.let { uri -> app.semplice.player.WriteGrant(uri) })
    }
    return { request ->
        check(pending.awaiting == null)
        val answer = CompletableDeferred<app.semplice.player.WriteGrant?>()
        pending.awaiting = answer
        try {
            when (request) {
                is MetadataResult.Consent -> consent.launch(IntentSenderRequest.Builder(request.sender).build())
                MetadataResult.ChooseDocument -> document.launch(Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                else -> answer.complete(null)
            }
            answer.await()
        } finally {
            pending.awaiting = null
        }
    }
}
