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

internal val DiscoverModule.label get() = when (this) {
    DiscoverModule.YOUTUBE -> R.string.youtube_name
    DiscoverModule.BILIBILI -> R.string.bili_name
    DiscoverModule.LYRICS -> R.string.online_lyrics
    DiscoverModule.AI -> R.string.ai_tools
    DiscoverModule.BATCH -> R.string.batch_desk
    DiscoverModule.AI_STATS -> R.string.epsilon_ai_statistics
    DiscoverModule.STATS -> R.string.statistics
    DiscoverModule.INFO -> R.string.info_title
}
internal val DiscoverModule.icon get() = when (this) {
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
internal fun DiscoverScene(model: MainViewModel, bottom: Dp, open: (String) -> Unit, downloads: () -> Unit, plugins: () -> Unit) {
    val t = labels()
    val prefs = LocalStyleSettings.current
    val records by model.scripts.store.installed.collectAsStateWithLifecycle()
    val favorites = remember { model.applicationContext.getSharedPreferences("plugin-order",0) }
    var customOrder by remember { mutableStateOf(favorites.getString("order",null)?.split(',') ?: prefs.discoverOrder.map { it.pluginId }) }
    var excluded by remember { mutableStateOf(favorites.getStringSet("hidden",null)?.toSet() ?: prefs.hiddenModules.map { it.pluginId }.toSet()) }
    val byId = records.associateBy { it.manifest.id }
    val all = (customOrder + byId.keys).distinct().filter { it in byId }
    val visible = all.filterNot { it in excluded }
    var editing by rememberSaveable { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    if (adding) ImportPanel(model,{adding=false})
    if (editing && all.isNotEmpty()) {
        var order by remember(all) { mutableStateOf(all) }
        var hidden by remember { mutableStateOf(excluded) }
        androidx.activity.compose.BackHandler { editing=false }
        TopLine(stringResource(R.string.discover_edit),{ editing=false }) {
            GlyphButton(Glyph.Check,stringResource(R.string.save),{
                customOrder=order; excluded=hidden
                favorites.edit().putString("order",order.joinToString(",")).putStringSet("hidden",hidden).apply()
                editing=false
            })
        }
        ReorderList(order,{order=it},Modifier,itemKey={it},handlePrefix="reorder-",glassRows=true,padding=PaddingValues(12.dp,8.dp,12.dp,bottom+16.dp),
            label={t.title(byId.getValue(it).manifest)}) { id ->
            val p=byId.getValue(id)
            PluginIcon(model,p)
            Text(t.title(p.manifest),Modifier.weight(1f).padding(start=8.dp))
            Switch(id !in hidden,{hidden=if(it) hidden-id else hidden+id})
        }
        return
    }
    TopLine(stringResource(R.string.discover)) {
        if (visible.isNotEmpty()) GlyphButton(Glyph.Plus,t("导入插件","Import plugin"),{adding=true},Modifier.testTag("discover-import"))
        if (all.isNotEmpty()) GlyphButton(Glyph.Edit,stringResource(R.string.discover_edit),{editing=true})
        if (records.any { "download" in it.manifest.capabilities })
            GlyphButton(Glyph.DownloadManager,stringResource(R.string.download_manager),downloads,Modifier.testTag("discover-downloads"))
        GlyphButton(Glyph.Puzzle,stringResource(R.string.plugin_management),plugins,Modifier.testTag("discover-plugins"))
    }
    TrackedColumn(modifier=Modifier.testTag("discover-list"),contentPadding=PaddingValues(16.dp,16.dp,16.dp,bottom+16.dp)) {
        if (visible.isEmpty()) item {
            Column(Modifier.fillMaxWidth().glassCard().padding(22.dp), horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(14.dp)) {
                GlyphIcon(Glyph.Layers,size=46.dp,tint=LocalDecorativeAccent.current)
                Text(if(all.isEmpty()) stringResource(R.string.zeta_local) else stringResource(R.string.discover_edit),
                    style=MaterialTheme.typography.h5)
                Text(if(all.isEmpty()) stringResource(R.string.zeta_local_hint)
                    else stringResource(R.string.zeta_hidden),style=MaterialTheme.typography.body2)
                PillAction({adding=true},Modifier.testTag("discover-import")) {
                    GlyphIcon(Glyph.Plus); Spacer(Modifier.width(6.dp)); Text(t("导入插件","Import plugin"))
                }
            }
            Spacer(Modifier.height(12.dp))
            SettingRow(stringResource(R.string.plugin_management),null,Glyph.Puzzle,"explore-manage",onClick=plugins)
            GuideLink()
        }
        items(visible,key={it}) { id ->
            val p=byId.getValue(id)
            Row(Modifier.fillMaxWidth().padding(bottom=10.dp).glassCard().clickable {
                if(p.enabled) open(id) else plugins()
            }.testTag("discover-"+id).padding(15.dp),verticalAlignment=Alignment.CenterVertically) {
                PluginIcon(model,p)
                Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                    Text(t.title(p.manifest),style=MaterialTheme.typography.subtitle1)
                    Text(if(p.enabled) t.detail(p.manifest) else stringResource(R.string.zeta_off),
                        color=supportingColor(),style=MaterialTheme.typography.body2)
                    if (p.enabled && p.pendingReview) Text(t("首次使用前需确认权限","Review access before first use"),
                        color=MaterialTheme.colors.primary,style=MaterialTheme.typography.caption)
                }
                GlyphIcon(Glyph.Forward,size=16.dp)
            }
        }
    }
}
