package app.semplice.player.design

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
    DiscoverModule.YOUTUBE -> R.string.youtube_name
    DiscoverModule.BILIBILI -> R.string.bili_name
    DiscoverModule.LYRICS -> R.string.online_lyrics
    DiscoverModule.AI -> R.string.ai_tools
    DiscoverModule.BATCH -> R.string.batch_desk
    DiscoverModule.AI_STATS -> R.string.epsilon_ai_statistics
    DiscoverModule.STATS -> R.string.statistics
    DiscoverModule.INFO -> R.string.info_title
}
private val DiscoverModule.icon get() = when (this) {
    DiscoverModule.YOUTUBE -> Glyph.Youtube
    DiscoverModule.BILIBILI -> Glyph.Bili
    DiscoverModule.LYRICS -> Glyph.Lyrics
    DiscoverModule.AI -> Glyph.AudioAI
    DiscoverModule.BATCH -> Glyph.Batch
    DiscoverModule.AI_STATS -> Glyph.AiStats
    DiscoverModule.STATS -> Glyph.Chart
    DiscoverModule.INFO -> Glyph.ArchiveMusic
}

@Composable
internal fun DiscoverScene(model: MainViewModel, bottom: Dp, open: (DiscoverModule) -> Unit, downloads: () -> Unit, plugins: () -> Unit) {
    val prefs = LocalStyleSettings.current
    var editing by rememberSaveable { mutableStateOf(false) }
    if (editing) {
        var order by remember { mutableStateOf(prefs.discoverOrder) }
        var hidden by remember { mutableStateOf(prefs.hiddenModules) }
        androidx.activity.compose.BackHandler { editing = false }
        TopLine(stringResource(R.string.discover_edit), { editing = false }) {
            GlyphButton(Glyph.Check, stringResource(R.string.save), { model.setModules(order, hidden); editing = false })
        }
        ReorderRows(order, { order = it }, padding = PaddingValues(start = 12.dp, end = 12.dp, bottom = bottom + 12.dp),
            label = { stringResource(it.label) }) { module ->
            GlyphIcon(module.icon, size = 18.dp)
            Text(stringResource(module.label), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.body2)
            Switch(module !in hidden, { hidden = if (it) hidden - module else hidden + module })
        }
        return
    }
    TopLine(stringResource(R.string.discover)) {
        GlyphButton(Glyph.Edit, stringResource(R.string.discover_edit), { editing = true })
        GlyphButton(Glyph.DownloadManager, stringResource(R.string.download_manager), downloads, Modifier.testTag("discover-downloads"))
        GlyphButton(Glyph.Puzzle, stringResource(R.string.plugin_management), plugins, Modifier.testTag("discover-plugins"))
    }
    TrackedColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        items(prefs.discoverOrder.filterNot { it in prefs.hiddenModules }, key = { it.name }) { module ->
            SettingRow(stringResource(module.label), null, module.icon, "discover-" + module.name) { open(module) }
        }
    }

}

@Composable
internal fun TrackToolScene(module: DiscoverModule, model: MainViewModel, now: NowPlaying, bottom: Dp,
    back: () -> Unit, plugins: () -> Unit) {
    val ai by model.aiEnabled.collectAsStateWithLifecycle()
    val enabled = if (module == DiscoverModule.LYRICS) LocalStyleSettings.current.lyricsEnabled else ai
    val workflowPrefs by model.workflow.preferences.collectAsStateWithLifecycle(app.semplice.player.ai.WorkflowPreferences())
    val task = LibraryTask.entries.find { it.name == workflowPrefs.mode } ?: LibraryTask.METADATA
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var helper by rememberSaveable { mutableStateOf(false) }
    if (module == DiscoverModule.AI && helper && ai) {
        AssistantScene(model, bottom) { helper = false }
        return
    }
    if (module == DiscoverModule.AI) TopLine(stringResource(R.string.ai_tools), back) {
        if (ai) GlyphButton(Glyph.AudioAI, stringResource(R.string.epsilon_assist), { helper = true }, Modifier.testTag("ai-assistant"))
    } else BackOnly(back)
    if (!enabled) {
        EmptyScene(module.icon, stringResource(module.label), stringResource(R.string.enable_module)) {
            TextButton(plugins) { Text(stringResource(R.string.plugin_management)) }
        }
        return
    }
    var sources by rememberSaveable { mutableStateOf(false) }
    if (module == DiscoverModule.LYRICS) {
        TextButton({ sources = !sources }) { Text(stringResource(R.string.lyrics_sources)) }
        if (sources) Column { LyricSource.entries.forEach { item ->
            SwitchRow(item.label, null, item.name !in LocalStyleSettings.current.hiddenLyricSources, true, "source-" + item.name) {
                model.setLyricSource(item.name, it)
            }
        } }
    }
    if (module == DiscoverModule.AI) {
        var expanded by remember { mutableStateOf(false) }
        var edit by remember { mutableStateOf(false) }
        val ordered = remember(workflowPrefs.modeOrder) {
            (workflowPrefs.modeOrder.mapNotNull { name -> LibraryTask.entries.find { it.name == name } } + LibraryTask.entries).distinct()
        }
        FoldPill(stringResource(task.label), expanded, { expanded = !expanded },
            Modifier.padding(horizontal = 16.dp).testTag("workflow-mode"))
        if (expanded) TrackedColumn(Modifier.fillMaxWidth().heightIn(max = 250.dp)) {
            items(ordered, key = { it.name }) { action ->
                Row(Modifier.fillMaxWidth().selectable(selected = task == action, role = Role.RadioButton, onClick = {
                    model.workflow.preferences { it.copy(mode = action.name) }; expanded = false
                }).heightIn(min = 48.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(action.label), Modifier.weight(1f))
                    if (task == action) GlyphIcon(Glyph.Check)
                }
            }
            item { TextButton({ edit = true }) { Text(stringResource(R.string.workflow_mode_order)) } }
        }
        if (edit) {
            var draft by remember { mutableStateOf(ordered) }
            GlassAlert({ edit = false }, title = { Text(stringResource(R.string.workflow_mode_order)) }, text = {
                ReorderRows(draft, { draft = it }, Modifier.heightIn(max = 340.dp), label = { stringResource(it.label) }) { action ->
                    Text(stringResource(action.label), Modifier.weight(1f))
                }
            }, confirmButton = { PillAction({
                model.workflow.preferences { it.copy(modeOrder = draft.map(LibraryTask::name)) }; edit = false; expanded = false
            }) { Text(stringResource(R.string.save)) } }, dismissButton = { TextButton({ edit = false }) { Text(stringResource(R.string.cancel)) } })
        }
        Spacer(Modifier.height(16.dp))
    }
    val songs = remember { model.library.tracks(TrackSelection()) }.collectAsLazyPagingItems()
    val numberWidth = rankWidth(songs.itemCount)
    TrackedColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
        now.song?.takeIf { module == DiscoverModule.LYRICS || !it.id.startsWith("plugin:") }?.let { song ->
            item { SettingRow(stringResource(R.string.now_playing), song.title, Glyph.Play, "discover-current") { chosen = song.id } }
        }
        items(songs.itemCount, key = songs.itemKey { it.id }) { index ->
            songs[index]?.let { track ->
                Row(Modifier.fillMaxWidth().clickable { chosen = track.id }.testTag("tool-track:" + track.id)
                    .padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RankLabel(index + 1, numberWidth, "tool-rank:" + track.id)
                    Artwork(track, model.covers, 44.dp)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(songTitle(track.id, track.title), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(track.artist, style = MaterialTheme.typography.caption, color = supportingColor())
                    }
                }
            }
        }
        pageLoadState(songs.loadState.refresh, songs::retry)
    }
    chosen?.let { id ->
        if (module == DiscoverModule.AI) {
            val local by remember(id) { model.library.observeTrack(id) }.collectAsStateWithLifecycle(null)
            local?.let { track -> when (task) {
                LibraryTask.METADATA, LibraryTask.COVER -> AiBatchDialog(model, setOf(id),
                    if (task == LibraryTask.COVER) app.semplice.player.ai.AiTask.COVER else app.semplice.player.ai.AiTask.METADATA,
                    fixedTask = true) { chosen = null }
                LibraryTask.LANGUAGE -> SongLanguageDialog(model, id, track.title) { chosen = null }
                LibraryTask.TRANSCRIBE, LibraryTask.SEARCH -> ExploreLyricTool(model, track, task) { chosen = null }
            } }
        } else {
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
    val enabledSources = LyricSource.entries.filter { it.name !in LocalStyleSettings.current.hiddenLyricSources }
    if (enabledSources.isEmpty()) {
        GlassAlert(dismiss, title = { Text(stringResource(R.string.online_lyrics)) }, text = { Text(stringResource(R.string.enable_lyrics_source)) },
            confirmButton = { PillAction(dismiss) { Text(stringResource(R.string.done)) } })
        return
    }
    var source by rememberSaveable(enabledSources) { mutableStateOf(enabledSources.first()) }
    var selected by remember(id, source, name, singer) { mutableStateOf<LyricMatch?>(null) }
    var request by remember(id, source, name, singer) { mutableIntStateOf(0) }
    var results by remember(id, source, name, singer) { mutableStateOf(emptyList<LyricMatch>()) }
    var lyrics by remember(selected) { mutableStateOf<LyricVersions?>(null) }
    var synced by remember(selected) { mutableStateOf(false) }
    val resultsState = rememberLazyListState()
    val previewState = rememberLazyListState()
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val text = lyrics?.let { if (synced) it.timed else it.plain }
    val previewLines = remember(text) { text.orEmpty().lines() }
    LaunchedEffect(id, source, name, singer, request) {
        error = 0
        busy = request > 0
        if (!busy) return@LaunchedEffect
        try {
            results = emptyList()
            resultsState.scrollToItem(0)
            results = model.lyricLookup.search(source, name, singer, duration)
        } catch (e: CancellationException) { throw e }
        catch (_: LyricsRateLimit) { error = R.string.lyrics_limit }
        catch (_: Exception) { error = R.string.lyrics_unavailable }
        finally { busy = false }
    }
    LaunchedEffect(selected) {
        val match = selected ?: return@LaunchedEffect
        busy = true
        error = 0
        try {
            previewState.scrollToItem(0)
            lyrics = model.lyricLookup.read(match)
            synced = !lyrics?.timed.isNullOrBlank()
        } catch (e: CancellationException) { throw e }
        catch (_: LyricsRateLimit) { error = R.string.lyrics_limit }
        catch (_: Exception) { error = R.string.lyrics_unavailable }
        finally { busy = false }
    }
    GlassAlert(dismiss, title = { Text(stringResource(R.string.online_lyrics)) }, text = {
        TrackedColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), state = if (selected == null) resultsState else previewState,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                OutlinedTextField(name, { name = it.take(250) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.metadata_track_title)) }, visualTransformation = scriptInput())
                OutlinedTextField(singer, { singer = it.take(250) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.metadata_artist)) }, visualTransformation = scriptInput())
                FlowRow(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    enabledSources.forEach { item ->
                        val chosen = source == item
                        val accent = LocalDecorativeAccent.current
                        val shape = RoundedCornerShape(24.dp)
                        Surface(Modifier.heightIn(min = 48.dp).glassMaterial(shape, app.semplice.player.data.SurfaceMaterial.LIQUID,
                            .5f, LocalWallpaperLayers.current).selectable(chosen, enabled = !saving, role = Role.RadioButton) { source = item },
                            shape, color = if (chosen) accent.copy(alpha = .14f) else Color.Transparent,
                            border = if (chosen) androidx.compose.foundation.BorderStroke(1.5.dp, accent) else null) {
                            Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                Text(if (item == LyricSource.KUGOU) stringResource(R.string.kugou) else item.label,
                                    style = MaterialTheme.typography.button, color = MaterialTheme.colors.onSurface)
                            }
                        }
                    }
                }
                PrimaryAction(stringResource(R.string.delta_search_lyrics), name.isNotBlank() && !saving,
                    Modifier.testTag("lyric-search"), busy = busy, icon = Glyph.Search) { selected = null; request++ }
                if (error != 0) Text(stringResource(error), color = MaterialTheme.colors.error)
            }
            if (selected == null) {
                if (request > 0 && results.isEmpty() && !busy && error == 0) item { Text(stringResource(R.string.no_lyrics_results)) }
                items(results, key = { it.id }) { match ->
                    SettingRow(match.title, match.artist, Glyph.Lyrics, "lyrics-result:" + match.id) { selected = match }
                }
            } else { item {
                Text(listOfNotNull(selected?.title, selected?.artist, source.label).joinToString(" · "), style = MaterialTheme.typography.subtitle2)
                if (lyrics?.timed?.isNotBlank() == true) SwitchRow(stringResource(R.string.timed_lyrics), null, synced, true, "lyrics-timed") { synced = it }
                TextButton({ selected = null; error = 0 }, enabled = !saving) { Text(stringResource(R.string.back)) }
                }
                items(previewLines.size) { i -> Text(previewLines[i], Modifier.fillMaxWidth().padding(vertical = 3.dp), style = MaterialTheme.typography.body2) }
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
