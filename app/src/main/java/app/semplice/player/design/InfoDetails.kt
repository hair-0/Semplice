package app.semplice.player.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.info.*
import app.semplice.player.library.Track
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private val InfoEntry.online get() = mb || uid.contains(":apple:")

@Composable
private fun InfoEntry.detailsText(): String {
    val data = buildList {
        if (date.isNotBlank()) add(date)
        if (type.isNotBlank()) add(type)
        if (collaboration) add(stringResource(R.string.info_collaboration))
        if (reissue) add(stringResource(R.string.info_reissue))
        if (artist.isNotBlank()) add(artist)
        if (context.isNotBlank()) add(context)
        if (online) add(if (mb) "MusicBrainz" else "Apple Music")
    }
    return data.distinct().joinToString(" · ")
}

@Composable private fun SourceButton(model: MainViewModel, label: String, url: String) {
    if (!url.startsWith("https://")) return
    val handler = LocalUriHandler.current
    TextButton({
        runCatching { handler.openUri(url) }.onFailure { model.showMessage(R.string.action_failed) }
    }) {
        ScriptText(label)
        GlyphIcon(Glyph.External, size=15.dp)
    }
}

@Composable
internal fun InfoDetailScene(model: MainViewModel, route: InfoRoute) = key(route) {
    val routes = LocalInfoRoutes.current
    val scope = rememberCoroutineScope()
    val repo = model.musicInfo
    val cfg = LocalStyleSettings.current
    val allow = cfg.infoNetwork == "ALLOW" && cfg.infoEnabled
    // Resolve both raw and linked keys atomically. Undoing a merge must return to the original local profile.
    val records by remember(route.trackId) { repo.dao.anchor(route.trackId, route.kind) }.collectAsStateWithLifecycle(null)
    val active = records?.firstOrNull()
    val key = active?.uid ?: active?.let { if (route.kind == ARTIST) it.artist else it.albumKey } ?: route.key
    val memberFlow = remember(key) {
        if (route.queryOnly || key.isEmpty() || route.trackId.startsWith("plugin:")) flowOf(emptyList())
        else repo.dao.local(route.kind, key)
    }
    val local by memberFlow.collectAsStateWithLifecycle(null)
    val tracks = local.orEmpty()
    val known = musicId.matches(key)
    val isArtist = route.kind==ARTIST
    val sourceArtist = if (isArtist) "" else route.artist.ifBlank { tracks.firstOrNull()?.artist.orEmpty() }
    val subject = route.profile ?: if (known) InfoEntry(key,route.title,artist=sourceArtist,edition=active?.edition.orEmpty()) else null
    val profile = subject?.takeIf { it.online }
    val links by remember(key) { if (known) repo.dao.members(key) else flowOf(emptyList()) }.collectAsStateWithLifecycle(emptyList())
    val original = links.firstOrNull()
    val title = original?.display ?: active?.takeIf { it.uid == null }?.let { if (isArtist) it.artist else it.album }
        ?.takeIf(String::isNotBlank) ?: route.title
    var prompt by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var proposal by remember { mutableStateOf<InfoProposal?>(null) }
    var split by remember { mutableStateOf<Track?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var searchOther by remember { mutableStateOf(false) }
    var lookup by rememberSaveable(key) { mutableStateOf(title) }
    var result by remember(key, lookup) { mutableStateOf<InfoResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editingName by remember { mutableStateOf(false) }
    val requestKey = if (profile != null && !searchOther) "details/" + profile.uid + "/" + profile.edition
        else listOf("search",route.kind,lookup,sourceArtist).joinToString("\u0000")
    val waiting = local == null || (route.trackId.isNotBlank() && records == null)
    LaunchedEffect(requestKey, allow, revision, waiting) {
        if (waiting || lookup.isBlank()) return@LaunchedEffect
        busy = true
        try {
            val cached = repo.load(requestKey,false,false) { error("Offline") }
            result = cached
            if (allow && (revision > 0 || cached.page == null || cached.stale)) {
                result = repo.load(requestKey,revision > 0,true) {
                    if (profile != null && !searchOther) details(profile) else search(route.kind,lookup,sourceArtist)
                }
            }
        } catch (c: CancellationException) { throw c }
        catch (_: Exception) { result = InfoResult(null,failed=true) }
        finally { busy=false }
    }
    val page = result?.page
    val current = page?.item
    val header = current?.name ?: title
    TopLine(header,routes::back) {
        InfoUndoButton(model)
        GlyphButton(Glyph.Reload,stringResource(R.string.info_reload), {
            if (allow) revision++ else prompt=true
        },Modifier.testTag("info-reload"),enabled=!busy)
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    TrackedColumn(Modifier.fillMaxSize().navigationBarsPadding().testTag("info-page"), contentPadding = PaddingValues(bottom=24.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp), verticalAlignment = Alignment.CenterVertically) {
                val sample = tracks.firstOrNull()
                if (sample!=null) Artwork(sample,model.covers,82.dp)
                else Box(Modifier.size(66.dp),contentAlignment=Alignment.Center) {
                    GlyphIcon(infoGlyph(route.kind),size=38.dp,tint=LocalDecorativeAccent.current)
                }
                Column(Modifier.weight(1f).padding(start=14.dp)) {
                    ScriptText(header,style=MaterialTheme.typography.h5)
                    val context = current?.detailsText()?.takeIf(String::isNotBlank) ?: sourceArtist
                    if (context.isNotBlank()) ScriptText(context,color=supportingColor())
                    if (tracks.isNotEmpty()) ScriptText(stringResource(R.string.info_track_count,tracks.size),color=supportingColor())
                }
            }
        }
        if (!allow) item {
            TextButton({ prompt = true }, Modifier.padding(horizontal=12.dp).testTag("info-grant")) {
                ScriptText(stringResource(R.string.info_offline_action))
            }
        }
        if (result?.failed==true) item { InfoHint(stringResource(R.string.info_problem)) }
        if (page?.partial==true) item { InfoHint(stringResource(R.string.info_partial)) }
        if (page!=null) item {
            val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(result?.savedAt ?: 0))
            InfoHint(stringResource(if (result?.stale==true) R.string.info_stale else R.string.info_fetched,time))
        }
        if (page!=null && current!=null) {
            if (page.about.isNotBlank() && page.about!=current.context) item { InfoHint(page.about) }
            if (current.aliases.isNotEmpty()) item {
                InfoHint(stringResource(R.string.info_aliases, current.aliases.take(14).joinToString(" · ")))
            }
            item {
                LazyRow(contentPadding=PaddingValues(horizontal=8.dp)) {
                    item { SourceButton(model,if (current.mb) "MusicBrainz" else "Apple Music",current.sourceUrl()) }
                    if (page.official.isNotBlank()) item { SourceButton(model,stringResource(R.string.info_official),page.official) }
                    if (page.wiki.isNotBlank()) item { SourceButton(model,"Wikidata",page.wiki) }
                }
            }
        }
        item {
            LazyRow(contentPadding=PaddingValues(horizontal=16.dp, vertical=4.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if (tracks.isNotEmpty() || profile != null) item {
                    PillAction({ picking=true },Modifier.testTag("info-choose")) { ScriptText(stringResource(R.string.info_merge)) }
                }
                item { PillAction({ editingName=true }) { ScriptText(stringResource(R.string.info_find_more)) } }
            }
        }
        if (page!=null && current==null) {
            item { InfoTitle(stringResource(R.string.info_matches)) }
            if (page.rows.isEmpty()) item { InfoHint(stringResource(R.string.info_none)) }
            items(page.rows,key={ "match:" + it.uid }) { row ->
                Row(Modifier.fillMaxWidth().padding(end=12.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SettingRow(row.name,row.detailsText(),infoGlyph(row.kind),"info-match-" + row.uid) {
                            routes.open(InfoRoute(row.kind,row.uid,row.name,row.artist,profile=row))
                        }
                    }
                    if (tracks.isNotEmpty() && row.uid!=key)
                        PillAction({ proposal = InfoProposal(row) }) { ScriptText(stringResource(R.string.info_link)) }
                }
            }
        }
        if (page!=null && current!=null) {
            if (isArtist) {
                item { InfoTitle(stringResource(R.string.info_latest)) }
                if (page.rows.isEmpty()) item { InfoHint(stringResource(R.string.info_empty_release)) }
                items(page.rows) { release ->
                    SettingRow(release.name,release.detailsText(),Glyph.Music,"info-release-" + release.uid) {
                        routes.open(InfoRoute(ALBUM,release.uid,release.name,release.artist,profile=release))
                    }
                }
            } else {
                if (page.rows.size>1) item {
                    InfoTitle(stringResource(R.string.info_editions))
                    LazyRow(contentPadding=PaddingValues(horizontal=14.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        items(page.rows) { edition ->
                            ChoicePill(edition.date + " · " + edition.context.ifBlank { edition.edition.take(6) },
                                current.edition==edition.edition, {
                                    routes.open(InfoRoute(ALBUM,edition.uid,edition.name,edition.artist,profile=edition))
                                })
                        }
                    }
                }
                item { InfoTitle(stringResource(R.string.info_tracklist)) }
                if (page.tracks.isEmpty()) item { InfoHint(stringResource(R.string.info_none)) }
                items(page.tracks) { name ->
                    ScriptText(name,Modifier.fillMaxWidth().padding(horizontal=18.dp, vertical=8.dp))
                }
            }
        }
        if (tracks.isNotEmpty()) {
            item { InfoTitle(stringResource(R.string.info_local)) }
            items(tracks,key={ "music:" + it.id }) { track ->
                Row(Modifier.fillMaxWidth().padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically) {
                    Artwork(track,model.covers,42.dp)
                    Column(Modifier.weight(1f).clickable { model.play(track) }.padding(10.dp)) {
                        ScriptText(track.title,maxLines=1,overflow=TextOverflow.Ellipsis)
                        ScriptText(listOf(track.artist,track.album).filter(String::isNotBlank).joinToString(" · "),
                            color=supportingColor(),style=MaterialTheme.typography.caption,maxLines=2,overflow=TextOverflow.Ellipsis)
                    }
                    TextButton({ split=track }) { ScriptText(stringResource(R.string.info_split)) }
                }
            }
        }
    }
    if (cfg.infoNetwork=="ASK" || prompt) InfoConsent(model) { prompt=false }
    if (picking) InfoPickLocal(model,route.kind,key,{picking=false}) { group ->
        picking=false
        scope.launch { infoAction(model) {
            val same = repo.dao.local(route.kind,group.id).first()
            require(same.isNotEmpty())
            proposal = when {
                // Retain a known identity (including its source) when adding a different local spelling.
                profile != null -> InfoProposal((current ?: profile).copy(edition=""), source=same)
                musicId.matches(group.id) -> InfoProposal(InfoEntry(group.id,group.name))
                known -> InfoProposal(InfoEntry(key,title),source=same)
                else -> InfoProposal(rawIdentity(route.kind,group.name), extra=same)
            }
        } }
    }
    if (editingName) {
        var input by rememberSaveable { mutableStateOf(lookup) }
        GlassAlert({ editingName=false },title={ ScriptText(stringResource(R.string.info_find_more)) },
            text={ OutlinedTextField(input,{input=it.take(200)},singleLine=true,modifier=Modifier.fillMaxWidth()) },
            confirmButton={ PillAction({
                lookup=input.trim(); searchOther=true; editingName=false
                if (!allow) prompt=true else revision++
            },enabled=input.isNotBlank()) { ScriptText(stringResource(R.string.info_online_search)) } },
            dismissButton={ TextButton({ editingName=false }) { ScriptText(stringResource(R.string.cancel)) } })
    }
    proposal?.let { target ->
        InfoBindDialog(model,target.source ?: tracks,target,{ proposal=null }) { first ->
            proposal=null
            routes.back()
            routes.open(InfoRoute(route.kind,target.item.uid,target.item.name,target.item.artist,first))
        }
    }
    split?.let { track ->
        GlassAlert({split=null},title={ScriptText(stringResource(R.string.info_split))},
            text={ ScriptText(stringResource(R.string.info_split_hint,track.title)) },
            confirmButton={ PillAction({
                split=null
                scope.launch { infoAction(model) { repo.split(track,route.kind,if (known) key else "") } }
            }) { ScriptText(stringResource(R.string.info_split)) } },
            dismissButton={ TextButton({ split=null }) { ScriptText(stringResource(R.string.cancel)) } })
    }
}
