package app.semplice.player.design

import android.app.TimePickerDialog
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.library.AlarmPlaylist
import app.semplice.player.library.TrackSelection
import app.semplice.player.playback.AlarmPlan
import app.semplice.player.playback.PlaybackAlarm
import app.semplice.player.playback.QueueSong
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import kotlinx.coroutines.delay

internal enum class AlarmTarget(val title: Int) {
    TRACK(R.string.media_eps_find_song), PLAYLIST(R.string.media_eps_choose_playlist)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackSchedule(model: MainViewModel, song: QueueSong?, scheduled: PlaybackAlarm?, choosing: AlarmTarget?,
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
            val loaded by model.library.alarmPlaylists.collectAsStateWithLifecycle<List<AlarmPlaylist>?>(null)
            val playlists = loaded.orEmpty()
            if (loaded == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (playlists.isEmpty()) ScriptText(stringResource(R.string.zeta_no_playlists), Modifier.padding(vertical = 16.dp))
            else CandidateList(playlists, { it.id.toString() }) { index, list ->
                CandidateRow(index, playlists.size, list.name, subtitle = pluralStringResource(R.plurals.alarm_local_tracks, list.count, list.count),
                    selected = targetList == list.id, enabled = list.count > 0) { select(null, list.id, list.name) }
            }
            return
        }
        null -> Unit
    }
    LifecycleResumeEffect(context) {
        if (message == R.string.media_eps_alarm_access && AlarmPlan.canSchedule(context)) message = 0
        onPauseOrDispose { }
    }
    val hasTarget = targetSong != null || targetList != null
    val available = key(targetSong, targetList) {
        val ready by remember { model.library.alarmAvailable(targetSong, targetList) }
            .collectAsStateWithLifecycle<Boolean?>(null)
        ready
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
        AlarmPreview(hour, minute, days)
        ScriptText(stringResource(R.string.media_eps_alarm_hint), Modifier.padding(top = 6.dp),
            color = supportingColor(), style = MaterialTheme.typography.body2)
        SectionHeader(stringResource(R.string.zeta_play_content))
        if (title.isNotBlank()) ScriptText(title, Modifier.padding(vertical = 8.dp),
            style = MaterialTheme.typography.subtitle1, color = MaterialTheme.colors.primary)
        if (hasTarget && available == false) {
            ScriptText(stringResource(R.string.alarm_unavailable), Modifier.testTag("alarm-no-local"),
                color = MaterialTheme.colors.error)
        }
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
            }, modifier = Modifier.testTag("alarm-save"), enabled = hasTarget && available == true) {
                ScriptText(stringResource(R.string.save))
            }
        }
    }
}

@Composable
private fun AlarmPreview(hour: Int, minute: Int, days: Int) {
    val locale = LocalConfiguration.current.locales[0]
    val now by produceState(remember { ZonedDateTime.now() }) {
        while (true) {
            val current = ZonedDateTime.now()
            value = current
            delay((60 - current.second) * 1000L - current.nano / 1_000_000L)
        }
    }
    val next = remember(hour, minute, days, now) {
        PlaybackAlarm(hour, minute, days, null, null, "").next(now)
    }
    val dayFormat = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale) }
    ScriptText(stringResource(R.string.alarm_next_playback, next.format(dayFormat), alarmText(next.hour, next.minute)),
        Modifier.padding(top = 10.dp).testTag("alarm-next"), style = MaterialTheme.typography.body2)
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
                        enabled = query.trim() == term && !track.id.startsWith("plugin:") && track.uri.startsWith("content://"),
                        selected = selected == track.id) {
                        select(track.id, track.title)
                    }
                }
            }
            pageLoadState(results.loadState.refresh, results::retry)
        }
    }
}
