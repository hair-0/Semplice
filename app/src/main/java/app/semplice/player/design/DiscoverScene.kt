package app.semplice.player.design

import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalDensity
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
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.script.PluginGroup
import app.semplice.player.script.matchesPlugin
import app.semplice.player.script.inGroup
import app.semplice.player.data.AppSettings
import app.semplice.player.data.DiscoverModule
import app.semplice.player.design.ScriptText as Text

internal val DiscoverModule.label get() = when (this) {
    DiscoverModule.YOUTUBE -> R.string.youtube_name
    DiscoverModule.BILIBILI -> R.string.bili_name
    DiscoverModule.LYRICS -> R.string.online_lyrics
    DiscoverModule.AI -> R.string.ai_tools
    DiscoverModule.BATCH -> R.string.batch_desk
    DiscoverModule.AI_STATS -> R.string.epsilon_ai_statistics
    DiscoverModule.STATS -> R.string.statistics
}
internal val DiscoverModule.icon get() = when (this) {
    DiscoverModule.YOUTUBE -> Glyph.Youtube
    DiscoverModule.BILIBILI -> Glyph.Bili
    DiscoverModule.LYRICS -> Glyph.Lyrics
    DiscoverModule.AI -> Glyph.AudioAI
    DiscoverModule.BATCH -> Glyph.Batch
    DiscoverModule.AI_STATS -> Glyph.AiStats
    DiscoverModule.STATS -> Glyph.Chart
}

/** The manager and Explore use the same order. Only Explore applies visibility. */
internal data class PluginLayout(val order: List<String>, val hidden: Set<String>) {
    fun arrange(ids: Set<String>, pins: Set<String> = emptySet()): List<String> =
        (order.filter { it in ids } + (ids - order.toSet()).sorted()).distinct().sortedByDescending { it in pins }
}

private val MainViewModel.pluginOrder
    get() = applicationContext.getSharedPreferences("plugin-order", 0)

@Composable
internal fun rememberPluginLayout(model: MainViewModel, settings: AppSettings): PluginLayout {
    val prefs = remember(model) { model.pluginOrder }
    val order = settings.discoverOrder
    val hidden = settings.hiddenModules
    fun read() = PluginLayout(prefs.getString("order", null)?.split(',') ?: order.map { it.pluginId },
        prefs.getStringSet("hidden", null)?.toSet() ?: hidden.map { it.pluginId }.toSet())
    var layout by remember(prefs, order, hidden) { mutableStateOf(read()) }
    DisposableEffect(prefs, order, hidden) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> layout = read() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        layout = read()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return layout
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverScene(model: MainViewModel, bottom: Dp, open: (String) -> Unit, downloads: () -> Unit, plugins: () -> Unit) {
    val t = labels()
    val prefs = LocalStyleSettings.current
    val records by model.scripts.store.installed.collectAsStateWithLifecycle()
    val layout = rememberPluginLayout(model, prefs)
    val byId = records.filterNot { it.retired }.associateBy { it.manifest.id }
    val all = layout.arrange(byId.keys)
    val visible = all.filterNot { it in layout.hidden }.sortedByDescending { byId.getValue(it).pinned }
    var group by rememberSaveable { mutableStateOf(PluginGroup.ALL) }
    var finding by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val groups = PluginGroup.entries.filter { category ->
        category == PluginGroup.ALL || visible.any { byId.getValue(it).inGroup(category) }
    }
    val active = group.takeIf { it in groups } ?: PluginGroup.ALL
    val choices = visible.filter { id ->
        val p = byId.getValue(id)
        p.inGroup(active) && (!finding || p.matchesPlugin(query))
    }
    var cards by remember(model) { mutableStateOf(model.pluginOrder.getBoolean("cards", false)) }
    val listState = rememberLazyListState()
    var editing by rememberSaveable { mutableStateOf(false) }
    if (editing && all.isNotEmpty()) {
        var order by remember(all) { mutableStateOf(all) }
        var hidden by remember(layout.hidden) { mutableStateOf(layout.hidden) }
        androidx.activity.compose.BackHandler { editing=false }
        TopLine(stringResource(R.string.discover_edit),{ editing=false }) {
            GlyphButton(Glyph.Check,stringResource(R.string.save),{
                model.pluginOrder.edit().putString("order",order.joinToString(",")).putStringSet("hidden",hidden).apply()
                editing=false
            })
        }
        ReorderList(order,{order=it},Modifier,itemKey={it},handlePrefix="reorder-",padding=PaddingValues(12.dp,8.dp,12.dp,bottom+16.dp),
            label={t.title(byId.getValue(it).manifest)}) { id ->
            val p=byId.getValue(id)
            PluginIcon(model,p)
            Text(t.title(p.manifest),Modifier.weight(1f).padding(start=8.dp))
            Switch(id !in hidden,{hidden=if(it) hidden-id else hidden+id})
        }
        return
    }
    TopLine(stringResource(R.string.discover)) {
        if (visible.isNotEmpty()) GlyphButton(if (cards) Glyph.ListView else Glyph.Grid,
            if (cards) t("列表视图","List view") else t("卡片视图","Card view"), {
                cards = !cards
                model.pluginOrder.edit().putBoolean("cards", cards).apply()
            }, Modifier.testTag("discover-view"))
        if (visible.isNotEmpty()) GlyphButton(Glyph.Plus,t("导入插件","Import plugin"),{model.pluginImport.show()},Modifier.testTag("discover-import"))
        if (all.isNotEmpty()) GlyphButton(Glyph.Edit,stringResource(R.string.discover_edit),{editing=true})
        if (records.any { "download" in it.manifest.capabilities })
            GlyphButton(Glyph.DownloadManager,stringResource(R.string.download_manager),downloads,Modifier.testTag("discover-downloads"))
        GlyphButton(Glyph.Puzzle,stringResource(R.string.plugin_management),plugins,Modifier.testTag("discover-plugins"))
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fontScale = LocalDensity.current.fontScale
        val columns = if (cards) ((maxWidth.value - 20f) / (152f * fontScale.coerceAtLeast(1f))).toInt().coerceIn(1, 4) else 1
        val rows = choices.chunked(columns)
        TrackedColumn(state=listState, modifier=Modifier.testTag("discover-list"),contentPadding=PaddingValues(16.dp,16.dp,16.dp,bottom+16.dp)) {
            if (visible.isEmpty()) item {
                Column(Modifier.fillMaxWidth().glassCard().padding(22.dp), horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    GlyphIcon(Glyph.Layers,size=46.dp,tint=LocalDecorativeAccent.current)
                    Text(if(all.isEmpty()) stringResource(R.string.zeta_local) else stringResource(R.string.discover_edit),
                        style=MaterialTheme.typography.h5)
                    Text(if(all.isEmpty()) stringResource(R.string.zeta_local_hint)
                        else stringResource(R.string.zeta_hidden),style=MaterialTheme.typography.body2)
                    PillAction({model.pluginImport.show()},Modifier.testTag("discover-import")) {
                        GlyphIcon(Glyph.Plus); Spacer(Modifier.width(6.dp)); Text(t("导入插件","Import plugin"))
                    }
                }
                Spacer(Modifier.height(12.dp))
                SettingRow(stringResource(R.string.plugin_management),null,Glyph.Puzzle,"explore-manage",onClick=plugins)
                GuideLink()
            }
            if (visible.isNotEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            BubbleTabs(groups.map { category ->
                                when (category) {
                                    PluginGroup.ALL -> t("全部","All")
                                    PluginGroup.LIBRARY -> t("曲库","Library")
                                    PluginGroup.REPORT -> t("统计","Reports")
                                    PluginGroup.EXTERNAL -> t("外部","External")
                                }
                            }, groups.indexOf(active), appearance = TabAppearance.DISCOVER,
                                itemTag = { "discover-group-${groups[it].name}" }) { group = groups[it] }
                        }
                        GlyphButton(if (finding) Glyph.Close else Glyph.Search,
                            if (finding) t("结束搜索","Close search") else t("搜索插件","Search plugins"), {
                                finding = !finding
                                query = ""
                            }, Modifier.testTag("discover-search"))
                    }
                    if (finding) OutlinedTextField(query, { query = it.take(100) },
                        Modifier.fillMaxWidth().testTag("discover-query"), singleLine = true,
                        label = { Text(t("插件名称、作者或标识","Name, author or plugin ID")) })
                    if (choices.isEmpty()) {
                        Text(t("没有匹配的插件","No matching plugins"), color = supportingColor())
                        SmallAction({ query = ""; group = PluginGroup.ALL }) {
                            Text(t("显示全部插件","Show all plugins"))
                        }
                    }
                }
            }
            items(rows, key = { it.first() }) { row ->
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { id ->
                        val p = byId.getValue(id)
                        val openPlugin = { if (p.enabled) open(id) else plugins() }
                        if (cards) Column(
                            Modifier.weight(1f).padding(bottom = 10.dp).glassCard()
                                .clickable(onClick = openPlugin).testTag("discover-$id").padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                PluginIcon(model, p)
                                Spacer(Modifier.weight(1f))
                                if (p.pinned) GlyphIcon(Glyph.Pin, size = 16.dp)
                            }
                            Text(t.title(p.manifest), style = MaterialTheme.typography.subtitle1)
                            if (p.enabled && p.pendingReview) Text(t("待确认权限", "Review access"),
                                Modifier.testTag("discover-pending-$id"), color = LocalDecorativeAccent.current,
                                style = MaterialTheme.typography.caption)
                            Text(if (p.enabled) t.detail(p.manifest) else stringResource(R.string.zeta_off),
                                color = supportingColor(), style = MaterialTheme.typography.body2)
                        } else Row(Modifier.weight(1f).clickable(onClick = openPlugin)
                            .testTag("discover-$id").padding(horizontal = 2.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            PluginIcon(model,p)
                            Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
                                        if (p.pinned) {
                                            GlyphIcon(Glyph.Pin, size = 16.dp)
                                            Spacer(Modifier.width(5.dp))
                                        }
                                        Text(t.title(p.manifest), style = MaterialTheme.typography.subtitle1)
                                    }
                                    if (p.enabled && p.pendingReview) Text(
                                        t("待确认权限", "Review access"), Modifier.align(Alignment.CenterVertically)
                                            .testTag("discover-pending-$id"),
                                        color = MaterialTheme.colors.primary, style = MaterialTheme.typography.caption,
                                    )
                                }
                                Text(if(p.enabled) t.detail(p.manifest) else stringResource(R.string.zeta_off),
                                    color=supportingColor(),style=MaterialTheme.typography.body2)
                            }
                            GlyphIcon(Glyph.Forward,size=16.dp)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
