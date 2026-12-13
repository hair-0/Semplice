package app.semplice.player.design

import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.library.Track
import app.semplice.player.library.TrackSelection
import app.semplice.player.playback.*
import app.semplice.player.plugins.onlineMediaId
import app.semplice.player.plugins.youtubePage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable internal fun PlayerErrorMessage(song: QueueSong) {
    val video = onlineMediaId(song.id)?.takeIf { it.providerId == "youtube" }
    val context = LocalContext.current
    val links = LocalUriHandler.current
    if (video != null) {
        TextButton(onClick = {
            runCatching { links.openUri(youtubePage(video.sourceId).toString()) }.onFailure {
                android.widget.Toast.makeText(context, R.string.action_failed, android.widget.Toast.LENGTH_SHORT).show()
            }
        }, modifier = Modifier.testTag("youtube-open-on-error")) {
            ScriptText(stringResource(R.string.media_eps_open_original))
        }
    } else Text(stringResource(R.string.failed_playback), color = MaterialTheme.colors.error,
        style = MaterialTheme.typography.caption)
}

/** A drag owns the thumb. Coalesce previews to one per frame and commit the exact final value. */
@Stable
internal class PlaybackControl(scope: kotlinx.coroutines.CoroutineScope, initial: Float, send: (Float) -> Unit) {
    private val scope = scope
    private val send = send
    var visible by mutableFloatStateOf(initial)
        private set
    private var moving = false
    private var frame: Job? = null
    private var release: Job? = null
    private var confirmed = initial
    fun move(value: Float) {
        release?.cancel()
        moving = true
        visible = value
        if (frame?.isActive != true) frame = scope.launch {
            withFrameNanos { if (moving) send(visible) }
        }
    }
    fun finish(value: Float = visible) {
        frame?.cancel()
        release?.cancel()
        visible = value
        moving = false
        release = scope.launch {
            delay(350)
            visible = confirmed
        }
        send(value)
    }
    fun update(value: Float) {
        confirmed = value
        if (moving) return
        if (release?.isActive == true && abs(value - visible) > .0001f) return
        release?.cancel()
        visible = value
    }
    fun dispose() {
        if (moving) finish()
        frame?.cancel()
        release?.cancel()
    }
}

@Composable internal fun rememberPlaybackControl(actual: Float, send: (Float) -> Unit): PlaybackControl {
    val scope = rememberCoroutineScope()
    val latest by rememberUpdatedState(send)
    val slider = remember { PlaybackControl(scope, actual) { latest(it) } }
    SideEffect { slider.update(actual) }
    DisposableEffect(slider) { onDispose(slider::dispose) }
    return slider
}

@Composable private fun ToggleOption(label: Int, checked: Boolean, onValueChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onValueChange(!checked) },
        verticalAlignment = Alignment.CenterVertically) {
        ScriptText(stringResource(label), Modifier.weight(1f))
        Switch(checked, onCheckedChange = onValueChange)
    }
}

@Composable private fun AudioDetails(status: OutputStatus) {
    val unknown = stringResource(R.string.media_eps_no_info)
    val source = mutableListOf<String>()
    status.source?.substringAfter('/')?.uppercase()?.let(source::add)
    if (status.inputRate > 0) source.add(stringResource(R.string.media_eps_sample_rate, status.inputRate))
    if (status.bitrate > 0) source.add(stringResource(R.string.media_eps_bitrate, status.bitrate / 1000))
    if (status.inputBits > 0) source.add(stringResource(R.string.media_eps_pcm_bits, status.inputBits))
    val rendered = mutableListOf<String>()
    if (status.sampleRate > 0) rendered.add(stringResource(R.string.media_eps_sample_rate, status.sampleRate))
    if (status.bits > 0) rendered.add(stringResource(R.string.media_eps_pcm_bits, status.bits))
    if (status.channels > 0) rendered.add(stringResource(R.string.media_eps_channels, status.channels))
    ToolGroupHeading(stringResource(R.string.media_eps_quality))
    ScriptText(stringResource(R.string.media_eps_source) + "  " + source.joinToString(" · ").ifBlank { unknown })
    ScriptText(stringResource(R.string.media_eps_pcm) + "  " + rendered.joinToString(" · ").ifBlank { unknown })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun PlaybackTools(model: MainViewModel, song: QueueSong?) {
    val context = LocalContext.current
    val info by PlaybackStatus.output.collectAsStateWithLifecycle()
    val route = info.route
    var options by remember(route) { mutableStateOf(context.listeningOptions(route)) }
    fun save(value: ListeningOptions) {
        options = value
        context.updateListening(route, value)
    }
    AudioDetails(info)
    val output = stringResource(when (route) {
        OutputRoute.SPEAKER -> R.string.media_eps_speaker
        OutputRoute.WIRED -> R.string.media_eps_wired
        OutputRoute.BLUETOOTH -> R.string.media_eps_bluetooth
    })
    ToolGroupHeading(stringResource(R.string.media_eps_route) + " · " + output)
    var pan by remember(route) { mutableIntStateOf(options.balance) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ScriptText(stringResource(R.string.media_eps_balance), Modifier.weight(1f))
        TextButton({ pan = 0; save(options.copy(balance = 0)) }) {
            ScriptText(when {
                pan < 0 -> stringResource(R.string.media_eps_balance_left, -pan)
                pan > 0 -> stringResource(R.string.media_eps_balance_right, pan)
                else -> stringResource(R.string.media_eps_center)
            })
        }
    }
    Slider(pan.toFloat(), { pan = it.roundToInt() }, Modifier.testTag("media-balance"),
        valueRange = -100f..100f, onValueChangeFinished = { save(options.copy(balance = pan)) })
    ScriptText("ReplayGain")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (gain in GainMode.entries) {
            val label = when (gain) {
                GainMode.OFF -> R.string.media_eps_off
                GainMode.TRACK -> R.string.media_eps_track_mode
                GainMode.ALBUM -> R.string.media_eps_album_mode
            }
            ChoicePill(stringResource(label), options.gain == gain, { save(options.copy(gain = gain)) })
        }
    }
    if (!info.dsp || options.gain != GainMode.OFF && !info.hasGain)
        ScriptText(stringResource(if (!info.dsp) R.string.media_eps_dsp_hint else R.string.media_eps_gain_hint),
            style = MaterialTheme.typography.caption)
    ToolGroupHeading(stringResource(R.string.media_eps_transitions))
    var seconds by remember { mutableIntStateOf(options.transition) }
    ScriptText(stringResource(R.string.media_eps_crossfade, seconds))
    Slider(seconds.toFloat(), { seconds = it.roundToInt() }, Modifier.testTag("media-transition"),
        valueRange = 0f..12f, steps = 11, onValueChangeFinished = { save(options.copy(transition = seconds)) })
    ScriptText(stringResource(R.string.media_eps_crossfade_hint), style = MaterialTheme.typography.caption, color = supportingColor())
    ToggleOption(R.string.media_eps_gentle, options.ramp) { save(options.copy(ramp = it)) }
    ToggleOption(R.string.media_eps_shuffle, options.smartShuffle) { save(options.copy(smartShuffle = it)) }
    var headset by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { headset = !headset }) {
        ScriptText(stringResource(R.string.media_eps_headset) + if (headset) "  ▴" else "  ▾")
    }
    if (headset) {
        ToggleOption(R.string.media_eps_resume, options.autoResume) { save(options.copy(autoResume = it)) }
        HeadsetChooser(R.string.media_eps_tap, options.tap) { save(options.copy(tap = it)) }
        HeadsetChooser(R.string.previous, options.previous) { save(options.copy(previous = it)) }
        HeadsetChooser(R.string.next, options.next) { save(options.copy(next = it)) }
    }
    PlaybackSchedule(model, song)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun HeadsetChooser(key: Int, current: HeadsetAction, change: (HeadsetAction) -> Unit) {
    ScriptText(stringResource(key), Modifier.padding(vertical = 8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HeadsetAction.entries.forEach { action ->
            val label = when (action) {
                HeadsetAction.STANDARD -> R.string.media_eps_default_key
                HeadsetAction.PLAY_PAUSE -> R.string.media_eps_play_pause
                HeadsetAction.BACK -> R.string.media_eps_rewind
                HeadsetAction.FORWARD -> R.string.media_eps_skip
                HeadsetAction.NEXT -> R.string.next
                HeadsetAction.PREVIOUS -> R.string.previous
            }
            ChoicePill(stringResource(label), current == action, { change(action) })
        }
    }
}

private fun alarmText(hour: Int, minute: Int) = String.format(Locale.ROOT, "%02d:%02d", hour, minute)

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun PlaybackSchedule(model: MainViewModel, song: QueueSong?) {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(AlarmPlan.current(context)) }
    var edit by rememberSaveable { mutableStateOf(false) }
    val scheduled = selected
    PillAction({ edit = !edit }, Modifier.fillMaxWidth().padding(vertical = 10.dp).testTag("playback-schedule")) {
        ScriptText(if (scheduled == null) stringResource(R.string.media_eps_alarm)
            else stringResource(R.string.media_eps_scheduled_play, alarmText(scheduled.hour, scheduled.minute)))
    }
    if (!edit) return
    val localSong = song?.takeUnless { it.id.startsWith("plugin:") }
    val original = remember { LocalTime.now().plusMinutes(5) }
    var hour by rememberSaveable { mutableIntStateOf(scheduled?.hour ?: original.hour) }
    var minute by rememberSaveable { mutableIntStateOf(scheduled?.minute ?: original.minute) }
    var days by rememberSaveable { mutableIntStateOf(scheduled?.weekdays ?: 0) }
    var targetSong by rememberSaveable { mutableStateOf(if (scheduled == null) localSong?.id else scheduled.trackId) }
    var targetList by rememberSaveable { mutableStateOf(scheduled?.playlistId) }
    var targetTitle by rememberSaveable { mutableStateOf(scheduled?.label ?: localSong?.title.orEmpty()) }
    var message by remember { mutableIntStateOf(0) }
    ScriptText(stringResource(R.string.media_eps_alarm_hint), style = MaterialTheme.typography.caption)
    TextButton(onClick = { TimePickerDialog(context, { _, h, m -> hour = h; minute = m }, hour, minute, true).show() }) {
        ScriptText(alarmText(hour, minute), style = MaterialTheme.typography.h5)
    }
    ScriptText(stringResource(R.string.media_eps_alarm_days))
    val locale = LocalConfiguration.current.locales[0]
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DayOfWeek.values().forEach { day ->
            val mask = 1 shl (day.value - 1)
            ChoicePill(day.getDisplayName(TextStyle.SHORT, locale), days and mask != 0, { days = days xor mask })
        }
    }
    if (targetTitle.isNotBlank()) ToolGroupHeading(targetTitle)
    localSong?.let {
        ChoicePill(it.title, targetSong == it.id, { targetSong = it.id; targetList = null; targetTitle = it.title })
    }
    val playlists by model.playlists.collectAsStateWithLifecycle()
    var choose by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    FlowRow {
        TextButton(onClick = { search = !search; choose = false }) { ScriptText(stringResource(R.string.media_eps_find_song)) }
        TextButton(onClick = { choose = !choose; search = false }) { ScriptText(stringResource(R.string.media_eps_choose_playlist)) }
    }
    if (search) {
        var query by rememberSaveable { mutableStateOf("") }
        OutlinedTextField(query, { query = it.take(200) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { ScriptText(stringResource(R.string.media_eps_find_song)) })
        val results by produceState<List<Track>>(emptyList(), query) {
            value = emptyList()
            delay(250)
            val ids = model.library.selectionIds(TrackSelection(query = query.trim())).take(30)
            val map = model.library.availableByIds(ids)
            value = ids.mapNotNull { map[it]?.takeIf { song -> song.uri.startsWith("content://") } }
        }
        androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 190.dp)) {
            items(results.size) { index ->
                val item = results[index]
                TextButton(onClick = {
                    targetList = null
                    targetSong = item.id
                    targetTitle = item.title
                    search = false
                }) { ScriptText(listOf(item.title, item.artist).filter { it.isNotBlank() }.joinToString(" · ")) }
            }
        }
    }
    if (choose) androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 190.dp)) {
        items(playlists.size) { index ->
            val list = playlists[index]
            TextButton(onClick = {
                targetList = list.id
                targetTitle = list.name
                targetSong = null
                choose = false
            }, enabled = list.count > 0) { ScriptText(list.name) }
        }
    }
    if (message != 0) ScriptText(stringResource(message))
    if (message == R.string.media_eps_alarm_access) TextButton({
        runCatching { AlarmPlan.requestAccess(context) }.onFailure { message = R.string.media_eps_alarm_failed }
    }) { ScriptText(stringResource(R.string.media_eps_alarm_grant)) }
    Row {
        PillAction({
            if (!AlarmPlan.canSchedule(context)) message = R.string.media_eps_alarm_access
            else {
                val value = PlaybackAlarm(hour, minute, days, targetSong, targetList, targetTitle)
                runCatching { AlarmPlan.update(context, value) }.onSuccess { selected = value; edit = false }
                    .onFailure { message = R.string.media_eps_alarm_failed }
            }
        }, enabled = targetSong != null || targetList != null) { ScriptText(stringResource(R.string.save)) }
        if (scheduled != null) TextButton({ AlarmPlan.update(context, null); selected = null; edit = false }) {
            ScriptText(stringResource(R.string.media_eps_alarm_cancel))
        }
    }
}
