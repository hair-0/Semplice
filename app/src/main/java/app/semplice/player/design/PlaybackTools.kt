package app.semplice.player.design

import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.library.TrackSelection
import app.semplice.player.playback.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import app.semplice.player.playback.PlaybackProblem
import androidx.compose.foundation.horizontalScroll
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable internal fun PlayerErrorMessage(media: PlayerSource?, problem: PlaybackProblem?, retry: () -> Unit) {
    val t = labels()
    val message = when (problem) {
        PlaybackProblem.ACCESS -> t("无法读取文件，请重新授权音乐或所在目录。", "Restore access to music or its folder.")
        PlaybackProblem.MISSING -> t("找不到文件，请检查存储设备并重新扫描。", "File missing. Check storage and rescan.")
        PlaybackProblem.OFFLINE -> t("网络连接失败，请检查网络后重试。", "Connection failed. Check your network and retry.")
        PlaybackProblem.FORMAT -> t("文件损坏或格式不受支持。", "File damaged or format unsupported.")
        PlaybackProblem.SOURCE -> t("来源暂不可用，请检查插件权限或登录状态。", "Check source availability and plugin access.")
        PlaybackProblem.OUTPUT -> t("音频输出失败，请重新连接设备。", "Audio output failed. Reconnect your device.")
        PlaybackProblem.CONNECTION -> stringResource(R.string.player_connecting)
        else -> stringResource(R.string.failed_playback)
    }
    val context = LocalContext.current
    val links = LocalUriHandler.current
    val label = media?.provider?.openOnErrorLabel
    fun failed() = android.widget.Toast.makeText(context, R.string.action_failed, android.widget.Toast.LENGTH_SHORT).show()
    Column {
        Text(message, color = MaterialTheme.colors.error, style = MaterialTheme.typography.caption)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            SmallAction(retry, Modifier.testTag("playback-retry")) { ScriptText(stringResource(R.string.retry)) }
            if (problem == PlaybackProblem.ACCESS) SmallAction({
                runCatching {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", context.packageName, null)))
                }.onFailure { failed() }
            }) { ScriptText(t("检查权限", "Permissions")) }
            if (media != null && label != null) {
                SmallAction(onClick = {
                    runCatching { links.openUri(media.url) }.onFailure { failed() }
                }, modifier = Modifier.testTag(media.provider.providerId + "-open-on-error")) {
                    ScriptText(stringResource(label))
                }
            }
        }
    }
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
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
        .toggleable(checked, role = Role.Switch, onValueChange = onValueChange),
        verticalAlignment = Alignment.CenterVertically) {
        ScriptText(stringResource(label), Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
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
    ScriptText(stringResource(R.string.media_eps_source) + "  " + source.joinToString(" · ").ifBlank { unknown })
    ScriptText(stringResource(R.string.media_eps_pcm) + "  " + rendered.joinToString(" · ").ifBlank { unknown })
}

@Composable private fun AudioOptions(page: PlaybackPage) {
    val context = LocalContext.current
    val info by PlaybackStatus.output.collectAsStateWithLifecycle()
    val route = info.route
    var options by remember(route) { mutableStateOf(context.listeningOptions(route)) }
    fun save(value: ListeningOptions) {
        options = value
        context.updateListening(route, value)
    }
    if (page == PlaybackPage.HEADSET) {
        ToggleOption(R.string.media_eps_resume, options.autoResume) { save(options.copy(autoResume = it)) }
        HeadsetChooser(R.string.media_eps_tap, options.tap) { save(options.copy(tap = it)) }
        HeadsetChooser(R.string.previous, options.previous) { save(options.copy(previous = it)) }
        HeadsetChooser(R.string.next, options.next) { save(options.copy(next = it)) }
        return
    }
    if (page == PlaybackPage.TRANSITIONS) {
        var seconds by remember(route) { mutableIntStateOf(options.transition) }
        SectionHeader(stringResource(R.string.media_eps_crossfade, seconds))
        Slider(seconds.toFloat(), { seconds = it.roundToInt() }, Modifier.testTag("media-transition"),
            valueRange = 0f..12f, steps = 11, onValueChangeFinished = { save(options.copy(transition = seconds)) })
        ScriptText(stringResource(R.string.media_eps_crossfade_hint), style = MaterialTheme.typography.body2, color = supportingColor())
        ToggleOption(R.string.media_eps_gentle, options.ramp) { save(options.copy(ramp = it)) }
        ToggleOption(R.string.media_eps_shuffle, options.smartShuffle) { save(options.copy(smartShuffle = it)) }
        return
    }
    AudioDetails(info)
    val output = stringResource(when (route) {
        OutputRoute.SPEAKER -> R.string.media_eps_speaker
        OutputRoute.WIRED -> R.string.media_eps_wired
        OutputRoute.BLUETOOTH -> R.string.media_eps_bluetooth
    })
    SectionHeader(stringResource(R.string.media_eps_route) + " · " + output)
    var pan by remember(route) { mutableIntStateOf(options.balance) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        ScriptText(stringResource(R.string.media_eps_balance), Modifier.weight(1f))
        SmallAction({ pan = 0; save(options.copy(balance = 0)) }) {
            ScriptText(when {
                pan < 0 -> stringResource(R.string.media_eps_balance_left, -pan)
                pan > 0 -> stringResource(R.string.media_eps_balance_right, pan)
                else -> stringResource(R.string.media_eps_center)
            })
        }
    }
    Slider(pan.toFloat(), { pan = it.roundToInt() }, Modifier.testTag("media-balance"),
        valueRange = -100f..100f, onValueChangeFinished = { save(options.copy(balance = pan)) })
    SectionHeader("ReplayGain")
    PlayerChoices(GainMode.entries, options.gain, { gain ->
        stringResource(when (gain) {
            GainMode.OFF -> R.string.media_eps_off
            GainMode.TRACK -> R.string.media_eps_track_mode
            GainMode.ALBUM -> R.string.media_eps_album_mode
        })
    }, { "playback-gain-$it" }) { save(options.copy(gain = it)) }
    if (!info.dsp || options.gain != GainMode.OFF && !info.hasGain)
        ScriptText(stringResource(if (!info.dsp) R.string.media_eps_dsp_hint else R.string.media_eps_gain_hint),
            style = MaterialTheme.typography.caption)
}

@Composable private fun HeadsetChooser(key: Int, current: HeadsetAction, change: (HeadsetAction) -> Unit) {
    SectionHeader(stringResource(key))
    PlayerChoices(HeadsetAction.entries, current, { action ->
        stringResource(when (action) {
            HeadsetAction.STANDARD -> R.string.media_eps_default_key
            HeadsetAction.PLAY_PAUSE -> R.string.media_eps_play_pause
            HeadsetAction.BACK -> R.string.media_eps_rewind
            HeadsetAction.FORWARD -> R.string.media_eps_skip
            HeadsetAction.NEXT -> R.string.next
            HeadsetAction.PREVIOUS -> R.string.previous
        })
    }, { "headset-$key-$it" }, change)
}

internal fun alarmText(hour: Int, minute: Int) = String.format(Locale.ROOT, "%02d:%02d", hour, minute)

@Composable internal fun sleepStatus(deadline: Long): String? {
    if (deadline == 0L) return null
    if (deadline < 0L) return stringResource(R.string.sleep_end)
    val minutes by key(deadline) {
        produceState(0L) {
            while (true) {
                val ms = (deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                value = (ms + 59_999L) / 60_000L
                if (ms == 0L) break
                delay((ms - 1L) % 60_000L + 1)
            }
        }
    }
    return if (minutes == 0L) null else stringResource(R.string.sleep_minutes, minutes)
}

private enum class PlaybackPage(val title: Int) {
    MAIN(R.string.zeta_playback), SLEEP(R.string.sleep_timer), ALARM(R.string.media_eps_alarm),
    OUTPUT(R.string.media_eps_quality), TRANSITIONS(R.string.media_eps_transitions),
    HEADSET(R.string.media_eps_headset)
}

private enum class AlarmTarget(val title: Int) {
    TRACK(R.string.media_eps_find_song), PLAYLIST(R.string.media_eps_choose_playlist)
}

@Composable
internal fun PlaybackPanel(model: MainViewModel, now: NowPlaying, timer: String?, alarm: PlaybackAlarm?,
    dismiss: () -> Unit, effects: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(PlaybackPage.MAIN) }
    var choosing by rememberSaveable { mutableStateOf<AlarmTarget?>(null) }
    val mainScroll = rememberScrollState()
    var unmuted by rememberSaveable { mutableFloatStateOf(1f) }
    val back: () -> Unit = {
        when {
            choosing != null -> choosing = null
            page != PlaybackPage.MAIN -> page = PlaybackPage.MAIN
            else -> dismiss()
        }
    }
    DetailPanel(stringResource(choosing?.title ?: page.title), back, Modifier.testTag("playback-panel-" + page.name)) {
        key(page) {
            if (page == PlaybackPage.ALARM) {
                PlaybackSchedule(model, now.song, alarm, choosing, { choosing = it }, back)
            } else {
                val scroll = if (page == PlaybackPage.MAIN) mainScroll else rememberScrollState()
                Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 8.dp)) {
                    when (page) {
                        PlaybackPage.MAIN -> {
                            val info by PlaybackStatus.output.collectAsStateWithLifecycle()
                            val output = stringResource(when (info.route) {
                                OutputRoute.SPEAKER -> R.string.media_eps_speaker
                                OutputRoute.WIRED -> R.string.media_eps_wired
                                OutputRoute.BLUETOOTH -> R.string.media_eps_bluetooth
                            })
                            PlaybackAdjustments(model, now, unmuted) { unmuted = it }
                            val off = stringResource(R.string.zeta_timer_off)
                            PanelDivider()
                            SectionHeader(stringResource(R.string.zeta_timers))
                            PanelRow(stringResource(R.string.sleep_timer), Modifier.testTag("player-timer"),
                                detail = timer ?: off, glyph = Glyph.Timer) { page = PlaybackPage.SLEEP }
                            PanelRow(stringResource(R.string.media_eps_alarm), Modifier.testTag("playback-schedule"),
                                detail = alarm?.let { alarmText(it.hour, it.minute) } ?: off, glyph = Glyph.Clock) { page = PlaybackPage.ALARM }
                            PanelDivider()
                            SectionHeader(stringResource(R.string.zeta_sound))
                            PanelRow(stringResource(R.string.player_audio_effects), glyph = Glyph.Equalizer,
                                modifier = Modifier.testTag("player-audio-effects"), onClick = effects)
                            PanelRow(stringResource(R.string.media_eps_quality), Modifier.testTag("playback-output"), detail = output,
                                Glyph.Volume) { page = PlaybackPage.OUTPUT }
                            PanelRow(stringResource(R.string.media_eps_transitions), glyph = Glyph.Next,
                                modifier = Modifier.testTag("playback-transitions")) { page = PlaybackPage.TRANSITIONS }
                            PanelRow(stringResource(R.string.media_eps_headset), glyph = Glyph.Controls,
                                modifier = Modifier.testTag("playback-headset")) { page = PlaybackPage.HEADSET }
                        }
                        PlaybackPage.SLEEP -> SleepOptions(model, timer, back)
                        PlaybackPage.ALARM -> Unit
                        else -> AudioOptions(page)
                    }
                }
            }
        }
    }
}

@Composable private fun PanelDivider() {
    Divider(Modifier.padding(top = 8.dp), color = MaterialTheme.colors.onSurface.copy(alpha = .1f))
}

@Composable private fun PlaybackAdjustments(model: MainViewModel, now: NowPlaying, unmuted: Float, rememberVolume: (Float) -> Unit) {
    val client = model.playback
    val level = rememberPlaybackControl(now.volume, client::volume)
    val rate = rememberPlaybackControl(now.speed, client::speed)
    val volume = level.visible
    fun speedText(value: Float) = value.toString().removeSuffix(".0") + "×"
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlyphIcon(Glyph.Volume, size = 20.dp)
        ScriptText(stringResource(R.string.app_volume), Modifier.weight(1f), style = MaterialTheme.typography.subtitle1)
        ScriptText((volume * 100).roundToInt().toString() + "%", color = MaterialTheme.colors.primary)
        SmallAction({
            if (volume == 0f) level.finish(unmuted)
            else { rememberVolume(volume); level.finish(0f) }
        }) { ScriptText(stringResource(if (volume == 0f) R.string.unmute_app else R.string.mute_app)) }
    }
    Slider(volume, { if (it > 0f) rememberVolume(it); level.move(it) }, Modifier.testTag("player-volume"),
        onValueChangeFinished = { level.finish() })
    Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlyphIcon(Glyph.Speed, size = 20.dp)
        ScriptText(stringResource(R.string.speed_setting), Modifier.weight(1f), style = MaterialTheme.typography.subtitle1)
        ScriptText(speedText(rate.visible), color = MaterialTheme.colors.primary)
    }
    Slider(rate.visible, { rate.move((it * 20).roundToInt() / 20f) }, Modifier.testTag("player-speed"),
        valueRange = .5f..2f, steps = 29, onValueChangeFinished = { rate.finish() })
    PlayerChoices(listOf(.75f, 1f, 1.25f, 1.5f), rate.visible, { speedText(it) },
        { "playback-speed-$it" }, { rate.finish(it) })
}

/** A single quiet segmented control. At large font scales, give each choice a second row if needed. */
@Composable
internal fun <T> PlayerChoices(values: List<T>, selected: T?, label: @Composable (T) -> String, tag: (T) -> String,
    choose: (T) -> Unit) {
    val color = MaterialTheme.colors.primary
    val text = MaterialTheme.colors.onSurface
    val style = MaterialTheme.typography.body2
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    val labels = values.map { label(it) }
    val minimumOptionWidth = with(LocalDensity.current) {
        labels.maxOf { measure.measure(it, style).size.width }.toDp() + 16.dp
    }.coerceAtLeast(48.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(text.copy(alpha = .055f)).padding(3.dp)) {
        val columns = (minOf(values.size, 4) downTo 2).firstOrNull {
            values.size % it == 0 && minimumOptionWidth * it <= maxWidth
        } ?: 1
        Column(Modifier.selectableGroup()) {
            values.indices.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { index ->
                        val option = values[index]
                        val active = option == selected
                        Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(13.dp))
                            .then(if (active) Modifier.background(color.copy(alpha = .16f)) else Modifier)
                            .selectable(active, role = Role.RadioButton, onClick = { choose(option) })
                            .testTag(tag(option)).padding(horizontal = 4.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center) {
                            ScriptText(labels[index], color = if (active) color else text, style = style,
                                textAlign = TextAlign.Center, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SleepOptions(model: MainViewModel, active: String?, close: () -> Unit) {
    var custom by rememberSaveable { mutableStateOf("") }
    fun select(n: Int) { model.sleep.set(n); close() }
    if (active != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScriptText(active, Modifier.weight(1f), color = MaterialTheme.colors.primary)
            SmallAction({ select(0) }, Modifier.testTag("player-stop-timer")) { ScriptText(stringResource(R.string.timer_off)) }
        }
    }
    PlayerChoices(listOf(15, 30, 45, 60), null, { stringResource(R.string.sleep_minutes, it) },
        { "sleep-preset-$it" }, ::select)
    PanelRow(stringResource(R.string.sleep_end), glyph = Glyph.Timer, modifier = Modifier.testTag("sleep-at-end")) { select(-1) }
    OutlinedTextField(custom, { custom = it.filter { ch -> ch in '0'..'9' }.take(4) }, Modifier.fillMaxWidth(),
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        label = { ScriptText(stringResource(R.string.sleep_custom)) })
    PillAction({ custom.toIntOrNull()?.let(::select) }, Modifier.padding(top = 10.dp).fillMaxWidth(),
        enabled = custom.toIntOrNull() in 1..1440) { ScriptText(stringResource(R.string.zeta_start_timer)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaybackSchedule(model: MainViewModel, song: QueueSong?, scheduled: PlaybackAlarm?, choosing: AlarmTarget?,
    choose: (AlarmTarget?) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val localSong = song?.takeUnless { it.id.startsWith("plugin:") }
    val original = remember { LocalTime.now().plusMinutes(5) }
    var hour by rememberSaveable { mutableIntStateOf(scheduled?.hour ?: original.hour) }
    var minute by rememberSaveable { mutableIntStateOf(scheduled?.minute ?: original.minute) }
    var days by rememberSaveable { mutableIntStateOf(scheduled?.weekdays ?: 0) }
    var targetSong by rememberSaveable { mutableStateOf(if (scheduled == null) localSong?.id else scheduled.trackId) }
    var targetList by rememberSaveable { mutableStateOf(scheduled?.playlistId) }
    var title by rememberSaveable { mutableStateOf(scheduled?.label ?: localSong?.title.orEmpty()) }
    var message by remember { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    fun select(trackId: String?, playlistId: Long?, label: String) {
        targetSong = trackId
        targetList = playlistId
        title = label
        choose(null)
    }
    when (choosing) {
        AlarmTarget.TRACK -> {
            AlarmTrackPicker(model, targetSong) { id, name -> select(id, null, name) }
            return
        }
        AlarmTarget.PLAYLIST -> {
            val playlists by model.playlists.collectAsStateWithLifecycle()
            if (playlists.isEmpty()) ScriptText(stringResource(R.string.zeta_no_playlists), Modifier.padding(vertical = 16.dp))
            else CandidateList(playlists, { it.id.toString() }) { index, list ->
                CandidateRow(index, playlists.size, list.name, subtitle = pluralStringResource(R.plurals.track_count, list.count, list.count),
                    selected = targetList == list.id, enabled = list.count > 0) { select(null, list.id, list.name) }
            }
            return
        }
        null -> Unit
    }
    Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 12.dp)) {
        PanelRow(stringResource(R.string.zeta_play_at), detail = alarmText(hour, minute), glyph = Glyph.Clock) {
            TimePickerDialog(context, { _, h, m -> hour = h; minute = m }, hour, minute, true).show()
        }
        SectionHeader(stringResource(R.string.media_eps_alarm_days))
        val locale = LocalConfiguration.current.locales[0]
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DayOfWeek.values().forEach { day ->
                val mask = 1 shl (day.value - 1)
                ChoicePill(day.getDisplayName(TextStyle.SHORT, locale), days and mask != 0, { days = days xor mask })
            }
        }
        ScriptText(stringResource(R.string.media_eps_alarm_hint), Modifier.padding(top = 10.dp),
            color = supportingColor(), style = MaterialTheme.typography.body2)
        SectionHeader(stringResource(R.string.zeta_play_content))
        if (title.isNotBlank()) ScriptText(title, Modifier.padding(vertical = 8.dp),
            style = MaterialTheme.typography.subtitle1, color = MaterialTheme.colors.primary)
        if (localSong != null && targetSong != localSong.id) {
            PanelRow(stringResource(R.string.zeta_current_track), detail = localSong.title, glyph = Glyph.Music) {
                select(localSong.id, null, localSong.title)
            }
        }
        PanelRow(stringResource(R.string.media_eps_find_song), glyph = Glyph.Search) { choose(AlarmTarget.TRACK) }
        PanelRow(stringResource(R.string.media_eps_choose_playlist), glyph = Glyph.Playlist) { choose(AlarmTarget.PLAYLIST) }
        if (message != 0) ScriptText(stringResource(message), color = MaterialTheme.colors.error)
        if (message == R.string.media_eps_alarm_access) SmallAction({
            runCatching { AlarmPlan.requestAccess(context) }.onFailure { message = R.string.media_eps_alarm_failed }
        }) { ScriptText(stringResource(R.string.media_eps_alarm_grant)) }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            if (scheduled != null) SmallAction({
                runCatching { AlarmPlan.update(context, null) }.onSuccess { close() }
                    .onFailure { message = R.string.media_eps_alarm_failed }
            }) { ScriptText(stringResource(R.string.media_eps_alarm_cancel)) }
            PillAction({
                if (!AlarmPlan.canSchedule(context)) message = R.string.media_eps_alarm_access
                else {
                    val value = PlaybackAlarm(hour, minute, days, targetSong, targetList, title)
                    runCatching { AlarmPlan.update(context, value) }.onSuccess { close() }
                        .onFailure { message = R.string.media_eps_alarm_failed }
                }
            }, enabled = targetSong != null || targetList != null) { ScriptText(stringResource(R.string.save)) }
        }
    }
}

@Composable private fun AlarmTrackPicker(model: MainViewModel, selected: String?, select: (String, String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(query, { query = it.take(200) }, Modifier.fillMaxWidth(), singleLine = true,
        label = { ScriptText(stringResource(R.string.media_eps_find_song)) })
    val term by produceState(query.trim(), query) {
        delay(240)
        value = query.trim()
    }
    key(term) {
        val results = remember(term) { model.library.tracks(TrackSelection(query = term)) }.collectAsLazyPagingItems()
        TrackedColumn(Modifier.fillMaxWidth()) {
            if (results.itemCount == 0 && results.loadState.refresh is LoadState.NotLoading) {
                item { ScriptText(stringResource(R.string.no_results), Modifier.padding(vertical = 12.dp)) }
            }
            items(results.itemCount, key = results.itemKey { it.id }) { index ->
                results[index]?.let { track ->
                    CandidateRow(index, results.itemCount, track.title, subtitle = track.artist, album = track.album,
                        enabled = query.trim() == term && track.uri.startsWith("content://"), selected = selected == track.id) {
                        select(track.id, track.title)
                    }
                }
            }
            pageLoadState(results.loadState.refresh, results::retry)
        }
    }
}
