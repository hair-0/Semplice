package app.semplice.player.design

import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.playback.PlaybackMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

internal val PlaybackMode.label: Int get() = when (this) {
    PlaybackMode.SHUFFLE -> R.string.player_shuffle_mode
    PlaybackMode.ONE -> R.string.repeat_one
    PlaybackMode.ALL -> R.string.repeat_all
    PlaybackMode.ORDERED -> R.string.player_queue_mode
}

/** Keep one timer while moving between the activity and the queue dialog. */
@Composable
internal fun rememberModeNotice(changes: Flow<PlaybackMode>): State<PlaybackMode?> =
    produceState<PlaybackMode?>(null, changes) { displayModeChanges(changes) { value = it } }

internal suspend fun displayModeChanges(changes: Flow<PlaybackMode>, show: (PlaybackMode?) -> Unit) {
    changes.collectLatest { mode ->
        show(mode)
        delay(3_000L)
        show(null)
    }
}

@Composable
internal fun ModeNotice(mode: PlaybackMode, modifier: Modifier) {
    Surface(modifier.navigationBarsPadding().padding(bottom = 24.dp).testTag("playback-mode-notice")
        .semantics { liveRegion = LiveRegionMode.Polite }.liquidRim(CircleShape),
        color = MaterialTheme.colors.onSurface, contentColor = MaterialTheme.colors.surface,
        elevation = 3.dp, shape = CircleShape) {
        ScriptText(stringResource(mode.label), Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            style = MaterialTheme.typography.subtitle2)
    }
}
