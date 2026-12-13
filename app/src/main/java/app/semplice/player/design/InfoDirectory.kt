package app.semplice.player.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.info.*
import app.semplice.player.library.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable internal data class InfoRoute(
    val kind: String, val key: String, val title: String, val artist: String = "", val trackId: String = "",
    val profile: InfoEntry? = null, val queryOnly: Boolean = false,
)

internal class InfoRoutes(initial: List<InfoRoute> = emptyList()) {
    private val pages = mutableStateListOf<InfoRoute>().apply { addAll(initial) }
    val current get() = pages.lastOrNull()
    fun open(route: InfoRoute) {
        if (current == route) return
        if (pages.size >= 8) pages.removeAt(0)
        pages.add(route.copy(profile = route.profile?.copy(aliases = emptyList())))
    }
    fun back() { if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) }
    fun clear() = pages.clear()
    fun snapshot() = Json.encodeToString(pages.toList())
}
internal val LocalInfoRoutes = staticCompositionLocalOf { InfoRoutes() }
@Composable internal fun rememberInfoRoutes() = rememberSaveable(saver = Saver<InfoRoutes,String>(
    save = { it.snapshot() }, restore = { InfoRoutes(Json.decodeFromString(it)) })) { InfoRoutes() }

@Composable internal fun InfoConsent(model: MainViewModel, close: () -> Unit) {
    GlassAlert(onDismissRequest = { model.allowInfoNetwork(false); close() },
        title = { ScriptText(stringResource(R.string.info_network)) },
        text = { ScriptText(stringResource(R.string.info_consent)) },
        confirmButton = { PillAction({ model.allowInfoNetwork(true); close() },Modifier.testTag("info-consent")) {
            ScriptText(stringResource(R.string.info_allow))
        } },
        dismissButton = { TextButton({ model.allowInfoNetwork(false); close() }) { ScriptText(stringResource(R.string.info_offline)) } })
}

@Composable internal fun InfoPluginSettings(model: MainViewModel) {
    val settings = LocalStyleSettings.current
    var prompt by remember { mutableStateOf(false) }
    SwitchRow(stringResource(R.string.info_title), stringResource(R.string.info_summary),
        settings.infoEnabled, true, "plugin-info", model::setInfoEnabled)
    if (settings.infoEnabled) {
        SwitchRow(stringResource(R.string.info_network), stringResource(R.string.info_grant_hint), settings.infoNetwork == "ALLOW", true,
            "info-network") { if (it) prompt = true else model.allowInfoNetwork(false) }
    }
    SettingRow(stringResource(R.string.info_clear), stringResource(R.string.info_clear_hint), Glyph.Trash, "info-clear") {
        model.clearInfoCache()
    }
    if (prompt) InfoConsent(model) { prompt = false }
}

@Composable internal fun InfoUndoButton(model: MainViewModel) {
    val undo by model.musicInfo.undo.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    if (undo != null) TextButton({ scope.launch {
        infoAction(model) { model.musicInfo.undoLast() }
    } },Modifier.testTag("info-undo")) { ScriptText(stringResource(R.string.info_undo)) }
}

internal suspend fun infoAction(model: MainViewModel, task: suspend () -> Unit) {
    try { task() }
    catch (c: CancellationException) { throw c }
    catch (_: Exception) { model.showMessage(R.string.action_failed) }
}

@Composable internal fun InfoHint(value: String) {
    ScriptText(value, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        style = MaterialTheme.typography.body2, color = supportingColor())
}

@Composable internal fun InfoTitle(value: String) {
    ScriptText(value, Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 6.dp),
        style = MaterialTheme.typography.h6)
}

internal fun infoFilter(kind: String) = if (kind == ARTIST) TrackFilter.ARTIST else TrackFilter.ALBUM
internal fun infoGlyph(kind: String) = if (kind == ARTIST) Glyph.Artist else Glyph.Music

/** A suggestion is only a shortcut to review. Name equivalence is never proof of identity. */
internal fun candidateKey(label: String) = searchScript(label).filter(Char::isLetterOrDigit)
internal fun infoSuggestions(
    groups: List<LibraryGroup>, entities: Map<String,InfoEntity>, separated: Set<String> = emptySet(),
): Set<String> {
    val seen = hashMapOf<String,String>()
    val candidates = linkedSetOf<String>()
    groups.forEach { group ->
        if (group.id in separated) return@forEach
        val labels = entities[group.id]?.aliases?.lines().orEmpty() + group.name
        for (label in labels) {
            val key = candidateKey(label)
            if (key.isEmpty()) continue
            val other = seen.putIfAbsent(key,group.id)
            if (other != null && other != group.id) {
                candidates.add(group.id)
                candidates.add(other)
            }
        }
    }
    return candidates
}

@Composable internal fun MusicInfoDirectory(model: MainViewModel, bottom: Dp, back: () -> Unit) {
    val routes = LocalInfoRoutes.current
    val cfg = LocalStyleSettings.current
    TopLine(stringResource(R.string.info_title),back) { InfoUndoButton(model) }
    if (!cfg.infoEnabled) {
        SwitchRow(stringResource(R.string.info_title),stringResource(R.string.info_summary),false,true,"info-enable",model::setInfoEnabled)
        return
    }
    var kind by rememberSaveable { mutableStateOf(ARTIST) }
    var query by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val groups by model.groups(infoFilter(kind)).collectAsStateWithLifecycle()
    val identities by remember { model.musicInfo.dao.entities() }.collectAsStateWithLifecycle(emptyList())
    val entities = remember(identities) { identities.associateBy(InfoEntity::uid) }
    val separated by remember { model.musicInfo.dao.separated() }.collectAsStateWithLifecycle(emptyList())
    val result by produceState(emptyList<LibraryGroup>(),groups,entities,separated,tab,query,kind) {
        value = withContext(Dispatchers.Default) {
            val pattern = searchScript(query.trim())
            val suggested = if (tab == 1) infoSuggestions(groups,entities,separated.toSet()) else emptySet()
            groups.filter { row ->
                row.name.isNotBlank() && (tab==0 || (tab==1 && row.id in suggested) || (tab==2 && row.id in entities)) &&
                    (pattern.isBlank() || searchScript(row.name).contains(pattern) || entities[row.id]?.aliases?.contains(pattern) == true)
            }
        }
    }
    LazyRow(contentPadding = PaddingValues(horizontal=14.dp), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        item { ChoicePill(stringResource(R.string.category_artists), kind==ARTIST, { kind=ARTIST }) }
        item { ChoicePill(stringResource(R.string.category_albums), kind==ALBUM, { kind=ALBUM }) }
    }
    OutlinedTextField(query,{query = it.take(200)},Modifier.fillMaxWidth().padding(horizontal=16.dp).testTag("info-search"),
        singleLine=true, label={ ScriptText(stringResource(R.string.info_search)) }, trailingIcon = {
            if (query.isNotBlank()) GlyphButton(Glyph.Search,stringResource(R.string.info_online_search), {
                routes.open(InfoRoute(kind,"",query.trim(),queryOnly = true))
            })
        })
    LazyRow(contentPadding=PaddingValues(horizontal=10.dp)) {
        listOf(R.string.info_local,R.string.info_review,R.string.info_linked).forEachIndexed { index, label -> item {
            TextButton({ tab = index }) { ScriptText(stringResource(label), color = if (tab == index)
                LocalDecorativeAccent.current else supportingColor()) }
        } }
    }
    key(tab, kind, query) {
        TrackedColumn(Modifier.fillMaxSize(), contentPadding=PaddingValues(bottom=bottom+12.dp)) {
            if (tab==1) item { InfoHint(stringResource(R.string.info_review_hint)) }
            if (result.isEmpty()) item { InfoHint(stringResource(R.string.info_no_local)) }
            items(result, key = { it.id }) { group ->
                val track by remember(group.sampleTrackId) { model.library.observeTrack(group.sampleTrackId) }.collectAsStateWithLifecycle(null)
                val details = if (kind == ARTIST) track?.album else track?.artist
                SettingRow(group.name,listOfNotNull(details?.takeIf(String::isNotBlank), stringResource(R.string.info_track_count,group.count))
                    .joinToString(" · "), infoGlyph(kind), "info-group-" + group.id) {
                    routes.open(InfoRoute(kind,group.id,group.name,if (kind == ALBUM) track?.artist.orEmpty() else "",group.sampleTrackId))
                }
            }
        }
    }
}

@Composable internal fun InfoPickLocal(model: MainViewModel, kind: String, current: String, dismiss: () -> Unit,
    choose: (LibraryGroup) -> Unit) {
    val groups by model.groups(infoFilter(kind)).collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val rows = remember(groups,query,current) {
        val pattern = searchScript(query)
        groups.filter { it.id!=current && it.name.isNotBlank() && searchScript(it.name).contains(pattern) }
    }
    GlassAlert(dismiss, title = { ScriptText(stringResource(R.string.info_choose)) }, text={
        Column {
            OutlinedTextField(query,{ query=it.take(200) },Modifier.fillMaxWidth(),singleLine=true,
                label={ScriptText(stringResource(R.string.info_search))})
            TrackedColumn(Modifier.heightIn(max=320.dp)) {
                items(rows, key={it.id}) { row ->
                    val sample by remember(row.sampleTrackId) { model.library.observeTrack(row.sampleTrackId) }.collectAsStateWithLifecycle(null)
                    SettingRow(row.name, sample?.let { if (kind == ARTIST) it.title else it.artist },infoGlyph(kind),"info-target-" + row.id) {
                        choose(row)
                    }
                }
            }
        }
    }, confirmButton={ TextButton(dismiss) { ScriptText(stringResource(R.string.cancel)) } })
}

internal data class InfoProposal(
    val item: InfoEntry, val extra: List<Track> = emptyList(), val source: List<Track>? = null,
)

@Composable internal fun InfoBindDialog(model: MainViewModel, tracks: List<Track>, target: InfoProposal,
    cancel: () -> Unit, success: (String) -> Unit) {
    val chosen = remember(tracks, target) { mutableStateMapOf<String,Boolean>() }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    GlassAlert({ if (!busy) cancel() }, title={ ScriptText(stringResource(R.string.info_link)) }, text={
        Column {
            ScriptText(target.item.name,style=MaterialTheme.typography.h6)
            InfoHint(stringResource(R.string.info_confirm,target.extra.size))
            TrackedColumn(Modifier.heightIn(max=290.dp)) {
                items(tracks,key={it.id}) { track ->
                    val selected = chosen[track.id] != false
                    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable { chosen[track.id] = !selected },
                        verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(selected,null)
                        Column(Modifier.padding(start=10.dp)) {
                            ScriptText(track.title,maxLines=1,overflow=TextOverflow.Ellipsis)
                            ScriptText(listOf(track.artist, track.album).joinToString(" · "),style=MaterialTheme.typography.caption,maxLines=1)
                        }
                    }
                }
            }
        }
    }, confirmButton={
        PillAction({
            busy=true
            val selected = tracks.filter { chosen[it.id] != false }
            scope.launch {
                try { infoAction(model) {
                    model.musicInfo.bind(selected+target.extra,target.item)
                    success(selected.first().id)
                } } finally { busy=false }
            }
        }, Modifier.testTag("info-confirm-link"),enabled=!busy && tracks.any { chosen[it.id] != false }) {
            ScriptText(stringResource(R.string.info_link))
        }
    }, dismissButton={ TextButton(cancel,enabled=!busy) { ScriptText(stringResource(R.string.cancel)) } })
}
