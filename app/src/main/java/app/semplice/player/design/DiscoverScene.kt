package app.semplice.player.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.DiscoverModule
import app.semplice.player.design.ScriptText as Text
import app.semplice.player.library.TrackSelection
import app.semplice.player.playback.NowPlaying
import app.semplice.player.plugins.LyricMatch
import app.semplice.player.plugins.LyricSource
import app.semplice.player.plugins.LyricVersions
import app.semplice.player.plugins.LyricsRateLimit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val DiscoverModule.label get() = when (this) {
    DiscoverModule.BILIBILI -> R.string.bili_name
    DiscoverModule.LYRICS -> R.string.online_lyrics
    DiscoverModule.AI -> R.string.ai_tools
    DiscoverModule.DOWNLOADS -> R.string.download_manager
}
private val DiscoverModule.icon get() = when (this) {
    DiscoverModule.BILIBILI -> Glyph.Search
    DiscoverModule.LYRICS -> Glyph.Lyrics
    DiscoverModule.AI -> Glyph.Lightbulb
    DiscoverModule.DOWNLOADS -> Glyph.Download
}

@Composable
internal fun DiscoverScene(model: MainViewModel, bottom: Dp, open: (DiscoverModule) -> Unit, plugins: () -> Unit) {
    val prefs = LocalStyleSettings.current
    var editing by rememberSaveable { mutableStateOf(false) }
    TopLine(stringResource(R.string.discover)) {
        GlyphButton(Glyph.Edit, stringResource(R.string.discover_edit), { editing = true })
        GlyphButton(Glyph.Puzzle, stringResource(R.string.plugin_management), plugins, Modifier.testTag("discover-plugins"))
    }
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom + 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(prefs.discoverOrder.filterNot { it in prefs.hiddenModules }, key = { it.name }) { module ->
            Row(Modifier.fillMaxWidth().glassCard().clickable { open(module) }.heightIn(min = 64.dp)
                .padding(horizontal = 16.dp).testTag("discover-" + module.name), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(module.icon, tint = LocalDecorativeAccent.current)
                Text(stringResource(module.label), Modifier.weight(1f).padding(horizontal = 14.dp))
                GlyphIcon(Glyph.Forward, size = 18.dp)
            }
        }
    }
    if (editing) {
        var order by remember { mutableStateOf(prefs.discoverOrder) }
        var hidden by remember { mutableStateOf(prefs.hiddenModules) }
        GlassAlert({ editing = false }, title = { Text(stringResource(R.string.discover_edit)) },
            text = { LazyColumn { items(order, key = { it.name }) { module ->
                val index = order.indexOf(module)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(module.label), Modifier.weight(1f))
                    Switch(module !in hidden, { hidden = if (it) hidden - module else hidden + module })
                    val move: (Int) -> Unit = { by -> order = order.toMutableList().apply { removeAt(index); add(index + by, module) } }
                    GlyphButton(Glyph.Up, stringResource(R.string.move_earlier), { move(-1) }, enabled = index > 0)
                    GlyphButton(Glyph.ArrowDown, stringResource(R.string.move_later), { move(1) }, enabled = index < order.lastIndex)
                }
            } } }, confirmButton = { TextButton({ model.setModules(order, hidden); editing = false }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ editing = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
internal fun TrackToolScene(module: DiscoverModule, model: MainViewModel, now: NowPlaying, bottom: Dp,
    back: () -> Unit, plugins: () -> Unit) {
    val ai by model.aiEnabled.collectAsStateWithLifecycle()
    val enabled = if (module == DiscoverModule.LYRICS) LocalStyleSettings.current.lyricsEnabled else ai
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    TopLine(stringResource(module.label), back)
    if (!enabled) {
        EmptyScene(module.icon, stringResource(module.label), stringResource(R.string.enable_module)) {
            TextButton(plugins) { Text(stringResource(R.string.plugin_management)) }
        }
        return
    }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        label = { Text(stringResource(R.string.select_songs)) }, singleLine = true, visualTransformation = scriptInput())
    val songs = remember(query) { model.library.tracks(TrackSelection(query = query)) }.collectAsLazyPagingItems()
    LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        now.song?.takeIf { module == DiscoverModule.LYRICS || !it.id.startsWith("plugin:") }?.let { song ->
            item { SettingRow(stringResource(R.string.now_playing), song.title, Glyph.Play, "discover-current") { chosen = song.id } }
        }
        items(songs.itemCount, key = songs.itemKey { it.id }) { index ->
            songs[index]?.let { track -> SettingRow(track.title, track.artist, Glyph.Music, "tool-track:" + track.id) { chosen = track.id } }
        }
        pageLoadState(songs.loadState.refresh, songs::retry)
    }
    chosen?.let { id ->
        if (module == DiscoverModule.AI) AiBatchDialog(model, setOf(id)) { chosen = null }
        else {
            val local by remember(id) { model.library.observeTrack(id) }.collectAsStateWithLifecycle(null)
            val playing = now.song?.takeIf { it.id == id }
            if (local != null || playing != null) key(id) {
                DirectLyricsDialog(model, id, local?.title ?: playing!!.title, local?.artist ?: playing?.artist.orEmpty(),
                    local?.durationMs ?: now.durationMs) { chosen = null }
            } else LaunchedEffect(id) { if (model.library.track(id) == null) chosen = null }
        }
    }
}

@Composable
internal fun DirectLyricsDialog(model: MainViewModel, id: String, title: String, artist: String, duration: Long,
    dismiss: () -> Unit) {
    if (!LocalStyleSettings.current.lyricsEnabled) {
        LaunchedEffect(Unit) { dismiss() }
        return
    }
    var name by rememberSaveable(id) { mutableStateOf(title) }
    var singer by rememberSaveable(id) { mutableStateOf(artist) }
    var source by rememberSaveable { mutableStateOf(LyricSource.LRCLIB) }
    var selected by remember(id, source, name, singer) { mutableStateOf<LyricMatch?>(null) }
    var request by remember(id, source, name, singer) { mutableIntStateOf(0) }
    var results by remember(id, source, name, singer) { mutableStateOf(emptyList<LyricMatch>()) }
    var lyrics by remember(selected) { mutableStateOf<LyricVersions?>(null) }
    var synced by remember(selected) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val text = lyrics?.let { if (synced) it.timed else it.plain }
    LaunchedEffect(id, source, name, singer, request, selected) {
        error = 0
        busy = request > 0
        if (!busy) return@LaunchedEffect
        try {
            val match = selected
            if (match == null) results = model.lyricLookup.search(source, name, singer, duration)
            else lyrics = model.lyricLookup.read(match)
        } catch (e: CancellationException) { throw e }
        catch (_: LyricsRateLimit) { error = R.string.lyrics_limit }
        catch (_: Exception) { error = R.string.lyrics_unavailable }
        finally { busy = false }
    }
    GlassAlert(dismiss, title = { Text(stringResource(R.string.online_lyrics)) }, text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                OutlinedTextField(name, { name = it.take(250) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.metadata_track_title)) }, visualTransformation = scriptInput())
                OutlinedTextField(singer, { singer = it.take(250) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.metadata_artist)) }, visualTransformation = scriptInput())
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LyricSource.entries.forEach { ChoicePill(if (it == LyricSource.KUGOU) stringResource(R.string.kugou) else it.label,
                        it == source, { source = it }) }
                }
                TextButton({ selected = null; request++ }, enabled = name.isNotBlank() && !busy) { Text(stringResource(R.string.nav_search)) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error != 0) Text(stringResource(error), color = MaterialTheme.colors.error)
            }
            if (selected == null) {
                if (request > 0 && results.isEmpty() && !busy && error == 0) item { Text(stringResource(R.string.no_lyrics_results)) }
                items(results, key = { it.id }) { match ->
                    SettingRow(match.title, match.artist, Glyph.Lyrics, "lyrics-result:" + match.id) { selected = match }
                }
            } else item {
                Text(listOfNotNull(selected?.title, selected?.artist, source.label).joinToString(" · "), style = MaterialTheme.typography.subtitle2)
                if (lyrics?.timed?.isNotBlank() == true) SwitchRow(stringResource(R.string.timed_lyrics), null, synced, true, "lyrics-timed") { synced = it }
                text?.let { Text(it, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.body2) }
            }
        }
    }, confirmButton = {
        TextButton({ if (text != null && !saving) scope.launch {
            saving = true
            try { model.applyDirectLyrics(id, text); dismiss() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = R.string.player_lyrics_failed }
            finally { saving = false }
        } }, enabled = text != null && !saving) { Text(stringResource(R.string.import_lyrics)) }
    }, dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } })
}
