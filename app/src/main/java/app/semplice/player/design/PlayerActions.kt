package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.AiTask
import app.semplice.player.playback.NowPlaying
import app.semplice.player.playback.QueueSong
import kotlin.math.roundToInt

@Composable internal fun PlaybackAdjustments(model: MainViewModel, now: NowPlaying, ink: Color) {
    var open by rememberSaveable { mutableStateOf(false) }
    var unmuted by rememberSaveable { mutableFloatStateOf(1f) }
    val client = model.playback
    PlayerToolButton(Glyph.Volume, stringResource(R.string.player_tool_volume), stringResource(R.string.player_tool_volume),
        ink, ink.copy(alpha = .74f), { open = true }, Modifier.testTag("volume-speed"))
    if (!open) return
    val level = rememberPlaybackControl(now.volume, client::volume)
    val rateControl = rememberPlaybackControl(now.speed, client::speed)
    val volume = level.visible
    val speed = rateControl.visible
    fun speedText(value: Float) = value.toString().removeSuffix(".0") + "×"
    GlassAlert({ open = false }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScriptText(stringResource(R.string.app_volume) + "  " + (volume * 100).roundToInt() + "%", Modifier.weight(1f))
                TextButton({
                    if (volume == 0f) level.finish(unmuted)
                    else { unmuted = volume; level.finish(0f) }
                }) { ScriptText(stringResource(if (volume == 0f) R.string.unmute_app else R.string.mute_app)) }
            }
            Slider(volume, { if (it > 0f) unmuted = it; level.move(it) }, Modifier.testTag("player-volume"),
                onValueChangeFinished = { level.finish() })
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.Speed)
                ScriptText(stringResource(R.string.speed_setting) + "  " + speedText(speed), Modifier.padding(10.dp))
            }
            Slider(speed, { rateControl.move((it * 20).roundToInt() / 20f) },
                Modifier.testTag("player-speed"), valueRange = .5f..2f, steps = 29,
                onValueChangeFinished = { rateControl.finish() })
            LazyRow { items(listOf(.5f,.75f,1f,1.25f,1.5f,1.75f,2f)) { rate ->
                ChoicePill(speedText(rate), rate == speed, { rateControl.finish(rate) })
            } }
            PlaybackTools(model, now.song)
        }
    }, confirmButton = { PillAction({ open = false }) { ScriptText(stringResource(R.string.done)) } })
}

@Composable internal fun SongAI(model: MainViewModel, song: QueueSong, ink: Color, enabled: Boolean,
    local: Boolean, ready: Boolean, hasLyrics: Boolean, language: () -> Unit, editor: (LyricAction) -> Unit) {
    var open by rememberSaveable(song.entryId) { mutableStateOf(false) }
    var task by remember(song.entryId) { mutableStateOf<AiTask?>(null) }
    PlayerToolButton(Glyph.AudioAI, stringResource(R.string.player_tool_ai), stringResource(R.string.ai_tools),
        ink, ink.copy(alpha = .74f), { open = true }, Modifier.testTag("player-ai"))
    task?.takeIf { enabled && local }?.let { AiBatchDialog(model, setOf(song.id), it, true) { task = null } }
    if (!open) return
    GlassAlert({ open = false }, title = { ScriptText(stringResource(R.string.ai_tools), fontSize = 20.sp, fontWeight = FontWeight.Bold) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (!enabled) ScriptText(stringResource(R.string.ai_enable_hint))
            else if (!local) ScriptText(stringResource(R.string.ai_local_hint))
            ToolGroupHeading(stringResource(R.string.player_lyrics))
            if (enabled && local) {
                TextButton({ open = false; editor(LyricAction.FIND) }, enabled = ready) { ScriptText(stringResource(R.string.ai_find_lyrics), fontSize = 15.sp) }
                TextButton({ open = false; editor(LyricAction.TRANSCRIBE) }, enabled = ready,
                    modifier = Modifier.testTag("player-ai-transcribe")) { ScriptText(stringResource(R.string.lyric_ai_transcribe), fontSize = 15.sp) }
            }
            if (enabled) TextButton({ open = false; editor(LyricAction.FORMAT) }, enabled = ready && hasLyrics) {
                ScriptText(stringResource(R.string.lyric_ai_format), fontSize = 15.sp)
            }
            TextButton({ open = false; language() }) { ScriptText(stringResource(R.string.song_language), fontSize = 15.sp) }
            if (enabled && local) {
                ToolGroupHeading(stringResource(R.string.metadata_title))
                TextButton({ open = false; task = AiTask.METADATA }) { ScriptText(stringResource(R.string.ai_fix_metadata), fontSize = 15.sp) }
                TextButton({ open = false; task = AiTask.COVER }) { ScriptText(stringResource(R.string.ai_find_covers), fontSize = 15.sp) }
            }
        }
    }, confirmButton = { PillAction({ open = false }) { ScriptText(stringResource(R.string.done)) } })
}

internal fun seekBubbleLeft(width: Int, bubble: Int, position: Long, duration: Long): Int {
    val center = ((position.coerceAtLeast(0).toDouble() / duration.coerceAtLeast(1)).coerceAtMost(1.0) * width).roundToInt()
    return (center - bubble / 2).coerceIn(0, (width - bubble).coerceAtLeast(0))
}

@Composable internal fun ToolGroupHeading(label: String) {
    ScriptText(label, Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp),
        fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colors.onSurface)
}

@Composable internal fun DesktopLyricButton(model: MainViewModel, ink: Color) {
    var open by rememberSaveable { mutableStateOf(false) }
    PlayerToolButton(Glyph.Overlay, stringResource(R.string.player_tool_desktop), stringResource(R.string.desktop_lyrics),
        ink, ink.copy(alpha = .74f), { open = true }, Modifier.testTag("player-desktop-lyrics"))
    if (open) GlassAlert({ open = false }, title = { ScriptText(stringResource(R.string.desktop_lyrics)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) { DesktopLyricsOptions(model) }
    }, confirmButton = { PillAction({ open = false }) { ScriptText(stringResource(R.string.done)) } })
}

@Composable internal fun SleepTool(model: MainViewModel, ink: Color, accent: Color, onClick: () -> Unit) {
    val deadline by model.sleep.deadline.collectAsStateWithLifecycle()
    val minutes by produceState(0L, deadline) {
        if (deadline > 0L) {
            while (true) {
                val remaining = deadline - android.os.SystemClock.elapsedRealtime()
                value = (remaining.coerceAtLeast(0L) + 59999) / 60000
                if (remaining <= 0L) break
                delay(1L + (remaining - 1L) % 60000)
            }
        } else value = 0L
    }
    val label = when {
        deadline < 0L -> stringResource(R.string.player_timer_end)
        deadline > 0L -> stringResource(R.string.player_timer_minutes, minutes)
        else -> stringResource(R.string.player_tool_timer)
    }
    val description = when {
        deadline < 0L -> stringResource(R.string.sleep_end)
        deadline > 0L -> stringResource(R.string.sleep_minutes, minutes)
        else -> stringResource(R.string.sleep_timer)
    }
    val active = deadline != 0L
    PlayerToolButton(Glyph.Timer, label, description, if (active) accent else ink,
        if (active) accent else ink.copy(alpha = .74f), onClick, Modifier.testTag("player-timer"))
}
