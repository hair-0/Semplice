package app.semplice.player.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.R
import app.semplice.player.design.ScriptText as Text
import app.semplice.player.playback.EffectState
import app.semplice.player.playback.SessionAudioEffects
import kotlin.math.ln
import kotlin.math.roundToInt

@Composable
internal fun AudioEffectsDialog(effects: SessionAudioEffects, onClose: () -> Unit) {
    val state by effects.state.collectAsStateWithLifecycle()
    var presetsOpen by remember(state.session) { mutableStateOf(false) }
    var selection by rememberSaveable { mutableIntStateOf(0) }
    val selected = selection.coerceIn(0, state.bands.lastIndex.coerceAtLeast(0))
    DisposableEffect(effects) { onDispose { effects.saveChanges() } }
    GlassAlert(onDismissRequest = onClose, title = { Text(stringResource(R.string.player_audio_effects)) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.bands.isEmpty()) {
                    Text(stringResource(if (state.session <= 0) R.string.effects_play_first else R.string.effects_not_supported))
                    if (state.session > 0) PillAction(effects::reconnect) { Text(stringResource(R.string.retry)) }
                } else {
                    val title = stringResource(R.string.effects_equalizer)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlyphIcon(Glyph.Equalizer, tint = MaterialTheme.colors.primary, size = 20.dp)
                        Text(title, Modifier.weight(1f).padding(horizontal = 8.dp),
                            style = MaterialTheme.typography.subtitle1)
                        Switch(state.enabled, effects::toggle, enabled = state.canEdit,
                            modifier = Modifier.semantics { contentDescription = title })
                    }
                    if (!state.canEdit) Text(stringResource(R.string.effects_control_unavailable))
                    GainCurve(state, selected)
                    if (state.presets.isNotEmpty()) {
                        val name = state.presetName ?: stringResource(
                            if (state.bands.all { it.level == 0 }) R.string.effects_flat else R.string.ai_custom)
                        val label = stringResource(R.string.effects_current_preset, name)
                        Box {
                            PillAction({ presetsOpen = true }, enabled = state.canEdit && state.enabled) {
                                Text(label, Modifier.weight(1f, fill = false))
                                Spacer(Modifier.width(8.dp))
                                GlyphIcon(Glyph.Down, size = 16.dp)
                            }
                            GlassMenu(presetsOpen, { presetsOpen = false }) {
                                for (preset in state.presets) {
                                    DropdownMenuItem({
                                        effects.preset(preset)
                                        presetsOpen = false
                                    }) {
                                        Text(preset.name, Modifier.weight(1f))
                                        if (state.presetName == preset.name) GlyphIcon(Glyph.Check, size = 18.dp)
                                    }
                                }
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        state.bands.forEachIndexed { index, band ->
                            val active = index == selected
                            val shape = CircleShape
                            val color = if (active) MaterialTheme.colors.primary else MaterialTheme.colors.onSurface
                            Box(Modifier.heightIn(min = 48.dp).testTag("eq-band-$index").selectable(selected = active, role = Role.Tab,
                                onClick = { selection = index }).padding(vertical = 6.dp)
                                .background(color.copy(alpha = if (active) .17f else .055f), shape)
                                .padding(horizontal = 10.dp, vertical = 5.dp), contentAlignment = Alignment.Center) {
                                Text(formatBand(band.frequency), color = color, style = MaterialTheme.typography.caption)
                            }
                        }
                    }
                    val band = state.bands[selected]
                    var level by remember(state.session, selected, state.enabled) { mutableStateOf<Float?>(null) }
                    val actual = level ?: band.level.toFloat()
                    val bandLabel = stringResource(R.string.effects_band, band.frequency, actual / 100f)
                    Text(bandLabel, style = MaterialTheme.typography.subtitle2)
                    Slider(actual, { level = it; effects.band(selected, it.roundToInt()) },
                        modifier = Modifier.fillMaxWidth().testTag("eq-band-gain").semantics { contentDescription = bandLabel },
                        valueRange = state.minimum.toFloat()..state.maximum.toFloat(),
                        onValueChangeFinished = { effects.saveChanges(); level = null }, enabled = state.enabled && state.canEdit)
                }
                state.bass?.let { strength ->
                    Divider()
                    var boost by remember(state.session, state.canBoost) { mutableStateOf<Float?>(null) }
                    val effective = boost ?: strength.toFloat()
                    val bass = stringResource(R.string.effects_bass)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(bass, Modifier.weight(1f), style = MaterialTheme.typography.subtitle2)
                        Text(stringResource(R.string.effects_percent, effective.roundToInt() / 10), style = MaterialTheme.typography.caption)
                    }
                    Slider(effective, { boost = it; effects.bass(it.roundToInt()) },
                        modifier = Modifier.semantics { contentDescription = bass }, enabled = state.canBoost,
                        onValueChangeFinished = { effects.saveChanges(); boost = null }, valueRange = 0f..1000f)
                }
            }
        },
        confirmButton = { PillAction(onClose) { Text(stringResource(R.string.done)) } },
        dismissButton = { SmallAction(effects::reset, enabled = state.canEdit || state.canBoost) {
            Text(stringResource(R.string.effects_reset))
        } })
}

@Composable
private fun formatBand(hz: Int): String = when {
    hz < 1000 -> stringResource(R.string.effects_hz, hz)
    hz % 1000 == 0 -> stringResource(R.string.effects_khz_whole, hz / 1000)
    else -> stringResource(R.string.effects_khz, hz / 1000f)
}

@Composable
private fun GainCurve(state: EffectState, selected: Int) {
    val color = if (state.enabled) MaterialTheme.colors.primary else MaterialTheme.colors.onSurface.copy(alpha = .55f)
    val rule = MaterialTheme.colors.onSurface.copy(alpha = .17f)
    val chart = MaterialTheme.colors.onSurface.copy(alpha = .045f)
    Column(Modifier.fillMaxWidth().background(chart, RoundedCornerShape(16.dp)).padding(12.dp)) {
        Canvas(Modifier.fillMaxWidth().height(67.dp).padding(horizontal = 4.dp, vertical = 5.dp)) {
            val logLow = ln(state.bands.minOf { it.frequency }.toFloat())
            val logHigh = ln(state.bands.maxOf { it.frequency }.toFloat())
            val span = (state.maximum - state.minimum).toFloat()
            fun y(level: Int) = size.height * (state.maximum - level) / span
            val points = state.bands.map { band ->
                val fraction = if (logHigh > logLow) (ln(band.frequency.toFloat()) - logLow) / (logHigh - logLow) else .5f
                Offset(size.width * fraction, y(band.level))
            }
            for (level in listOf(state.maximum, 0.coerceIn(state.minimum, state.maximum), state.minimum)) {
                drawLine(rule, Offset(0f, y(level)), Offset(size.width, y(level)), 1.dp.toPx())
            }
            val curve = Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            val shade = Path().apply {
                addPath(curve)
                lineTo(points.last().x, size.height)
                lineTo(points.first().x, size.height)
                close()
            }
            drawPath(shade, Brush.verticalGradient(listOf(color.copy(alpha = .2f), Color.Transparent)))
            drawPath(curve, color, style = Stroke(2.dp.toPx()))
            points.forEachIndexed { i, point -> drawCircle(color, if (i == selected) 4.dp.toPx() else 2.dp.toPx(), point) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatBand(state.bands.minOf { it.frequency }), style = MaterialTheme.typography.caption)
            Text(formatBand(state.bands.maxOf { it.frequency }), style = MaterialTheme.typography.caption)
        }
    }
}
