@file:Suppress("UNUSED_PARAMETER")

package app.semplice.player.downloads

import android.content.Context
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import java.io.File

/** The source of a saved download stays identifiable, even if the extension is absent. */
internal class CommonsAudio {
    suspend fun find(video: String, selected: Long? = null): List<CommonsRecording> = throw PluginFailure(PluginIssue.DISABLED)
    suspend fun <T> withAudio(context: Context, recording: CommonsRecording, progress: suspend (Long, Long) -> Unit,
        use: suspend (File) -> T): T = throw PluginFailure(PluginIssue.DISABLED)

    companion object {
        fun selectedPage(raw: String) = CommonsRecording.selectedPage(raw)
    }
}
