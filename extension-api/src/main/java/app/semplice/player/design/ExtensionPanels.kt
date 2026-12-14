package app.semplice.player.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import app.semplice.player.ExtensionHost
import app.semplice.player.ai.AiTask
import app.semplice.player.library.LibraryGroup
import app.semplice.player.library.Track

/** A saved dialog may outlive its extension when switching editions. */
internal interface ExtensionPanels {
    @Composable fun PortraitDialog(model: ExtensionHost, group: LibraryGroup, close: () -> Unit) =
        androidx.compose.runtime.LaunchedEffect(Unit) { close() }
    @Composable fun AiBatchDialog(model: ExtensionHost, ids: Set<String>, initialTask: AiTask = AiTask.METADATA, fixedTask: Boolean = false, onClose: () -> Unit) =
        androidx.compose.runtime.LaunchedEffect(Unit) { onClose() }
    @Composable fun DirectLyricsDialog(model: ExtensionHost, id: String, title: String, artist: String, duration: Long, dismiss: () -> Unit) =
        androidx.compose.runtime.LaunchedEffect(Unit) { dismiss() }
    @Composable fun ExploreLyricTool(model: ExtensionHost, track: Track, initial: LibraryTask, formatOnly: Boolean = false, dismiss: () -> Unit) =
        androidx.compose.runtime.LaunchedEffect(Unit) { dismiss() }
    @Composable fun InfoDetailScene(model: ExtensionHost, route: InfoRoute) =
        Unit
    @Composable fun AiSettingsScene(model: ExtensionHost, bottom: Dp) =
        Unit
    @Composable fun InfoPluginSettings(model: ExtensionHost) =
        Unit
}
