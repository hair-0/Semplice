package app.semplice.player.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Slider
import androidx.compose.material.Switch
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.R
import app.semplice.player.playback.SessionAudioEffects
import kotlin.math.roundToInt

@Composable
internal fun AudioEffectsDialog(effects: SessionAudioEffects, onClose: () -> Unit) {
    val state by effects.state.collectAsStateWithLifecycle()
    var presets by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.player_audio_effects)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                if (state.bands.isEmpty()) Text(stringResource(R.string.effects_not_supported))
                else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.effects_equalizer), Modifier.weight(1f))
                        Switch(state.enabled, effects::toggle)
                    }
                    if (state.presets.isNotEmpty()) {
                        TextButton({ presets = true }) { Text(stringResource(R.string.effects_presets)) }
                        DropdownMenu(presets, { presets = false }) {
                            state.presets.forEachIndexed { index, name ->
                                DropdownMenuItem({ effects.preset(index); presets = false }) { Text(name) }
                            }
                        }
                    }
                    state.bands.forEachIndexed { index, band ->
                        Text(stringResource(R.string.effects_band, band.frequency, band.level / 100f))
                        Slider(band.level.toFloat(), { effects.band(index, it.roundToInt()) },
                            valueRange = state.minimum.toFloat()..state.maximum.coerceAtLeast(state.minimum + 1).toFloat(),
                            enabled = state.enabled)
                    }
                }
                state.bass?.let { strength ->
                    Text(stringResource(R.string.effects_bass), Modifier.padding(top = 8.dp))
                    Slider(strength.toFloat(), { effects.bass(it.roundToInt()) }, valueRange = 0f..1000f)
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.done)) } },
        dismissButton = { TextButton(effects::reset, enabled = state.bands.isNotEmpty() || state.bass != null) {
            Text(stringResource(R.string.effects_reset))
        } })
}
