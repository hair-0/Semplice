package app.semplice.player.design

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.AppSettings
import app.semplice.player.playback.NowPlaying
import app.semplice.player.script.*
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.*

internal class Labels(val zh: Boolean) {
    operator fun invoke(cn: String, en: String) = if (zh) cn else en
    fun title(m: PluginManifest) = invoke(m.name, m.nameEn ?: m.name)
    fun detail(m: PluginManifest) = invoke(m.description, m.descriptionEn ?: m.description)
    fun grant(key:String) = when(key) {
        "network" -> invoke("访问声明的网站","Contact listed websites")
        "player" -> invoke("查看和控制播放","Read and control playback")
        "lyrics" -> invoke("读取歌词和建议修改","Read and propose lyrics")
        "library" -> invoke("查看曲库并建议修改","Read library and propose edits")
        "events" -> invoke("查看已启用插件、调用任务","List enabled plugins and invoke tasks")
        "storage" -> invoke("保存插件数据","Store private plugin data")
        "downloads" -> invoke("添加下载任务","Queue downloads")
        "ai" -> invoke("请求使用模型，可能产生费用","Request model calls, which may incur fees")
        "statistics" -> invoke("读取统计和修改记录","Read statistics and change history")
        else -> key
    }
    fun error(e: Exception) = when(e.message) {
        "version" -> invoke("请选择更新的版本","Choose a newer version")
        "signature" -> invoke("签名无效或标识被保留","Invalid signature or reserved ID")
        "api" -> invoke("插件接口版本不兼容","Incompatible API")
        "domain" -> invoke("插件请求了未声明的域名或不安全的跳转","Unapproved domain or redirect")
        "address" -> invoke("DNS 返回不可用的地址，请检查代理或 VPN 分流","Check your DNS and VPN rules")
        "redirect" -> invoke("来源跳转异常，请尝试其他来源","Unexpected redirect. Try another source.")
        else -> invoke("操作失败，请检查插件、权限和连接","Check the plugin, permissions and connection")
    }
}
@Composable internal fun labels() = Labels(LocalConfiguration.current.locales[0].language == "zh")

// These are the grants used to render home() in the bundled release. A newer
// package can change its requirements independently of the player.
internal fun PluginManifest.homePermissions(): Set<String> {
    if (!bundledUi) return emptySet()
    return when (id) {
        "ai-library" -> setOf("storage", "library")
        "library-health" -> setOf("library", "lyrics")
        "batch-workspace" -> setOf("storage", "library", "events")
        "ai-statistics", "listening-statistics" -> setOf("statistics")
        else -> emptySet()
    }
}

@Composable
internal fun PluginIcon(model: MainViewModel, p: InstalledPlugin) {
    val icons = model.scripts.icons
    val bitmap by key(p.digest) {
        produceState(icons.cached(p), icons) {
            if (value == null) value = try {
                icons.load(p)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) { null }
        }
    }
    if (bitmap != null) CoverImage(bitmap, Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)))
    else Box(Modifier.size(46.dp).glassCard(),contentAlignment = Alignment.Center) { GlyphIcon(Glyph.Puzzle) }
}

@Composable
internal fun PluginAccessDialog(model: MainViewModel, dismiss: () -> Unit, initial: InstalledPlugin,
                               onSaved: () -> Unit = dismiss) {
    val t = labels()
    val m = initial.manifest
    val scope = rememberCoroutineScope()
    var grants by remember(initial.digest) { mutableStateOf(initial.permissions) }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    GlassAlert({ if (!busy) dismiss() }, title = { ScriptText(t.title(m)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ScriptText(m.author + "  ·  " + m.version)
                if (initial.pendingReview) ScriptText(
                    t("运行前请确认所需权限，取消可留到下次再决定。","Review access before running. You can decide later."),
                    Modifier.testTag("plugin-review-" + m.id), style = MaterialTheme.typography.body2)
                PluginGrantDetails(m, initial.signed, initial.digest, grants, busy) { key ->
                    grants = if (key in grants) grants - key else grants + key
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                issue?.let { ScriptText(it, color = MaterialTheme.colors.error) }
            }
        }, confirmButton = {
            PillAction({
                busy = true
                scope.launch {
                    try {
                        model.scripts.store.permissions(m.id, grants, initial.digest)
                        onSaved()
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (e: Exception) { issue = t.error(e) }
                    finally { busy = false }
                }
            }, Modifier.testTag("plugin-confirm"), enabled = !busy && (!initial.pendingReview || grants.isNotEmpty())) {
                ScriptText(t("保存权限","Save access"))
            }
        }, dismissButton = {
            SmallAction(dismiss, Modifier.testTag("plugin-cancel"), enabled = !busy) { ScriptText(stringResource(R.string.cancel)) }
        })
}

@Composable
internal fun PluginGrantDetails(m: PluginManifest, signed: Boolean, digest: String, grants: Set<String>,
                               busy: Boolean, toggle: (String) -> Unit) {
    val t = labels()
    var more by remember(digest) { mutableStateOf(false) }
    ScriptText(t.detail(m))
    ScriptText(if (signed) t("已验证发行签名","Verified publisher signature") else
        t("未签名，无法确认作者身份。请仅向可信插件授予所需权限。","Unsigned code. Grant access only if you trust its source."),
        color = if (signed) MaterialTheme.colors.primary else MaterialTheme.colors.error)
    if (m.domains.isNotEmpty()) ScriptText(t("可访问的网站 · ","Websites · ") + m.domains.joinToString(" · "),
        style = MaterialTheme.typography.caption)
    if (m.dependencies.isNotEmpty()) ScriptText(t("依赖 · ","Requires · ") +
        m.dependencies.entries.joinToString { it.key+" "+it.value })
    if (m.permissions.isNotEmpty()) ScriptText(t("按需授权，可随时在插件管理中调整。","Choose access. Change it later in plugin settings."),
        style = MaterialTheme.typography.body2)
    val home = m.homePermissions()
    m.permissions.forEach { key ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("plugin-grant-" + key)
            .toggleable(key in grants, enabled = !busy, role = Role.Checkbox) { toggle(key) },
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(key in grants, null, enabled = !busy)
            val label = t.grant(key) + if (key in home) t("（主页所需）"," (needed for home)") else ""
            ScriptText(label, Modifier.padding(start = 12.dp))
        }
        if (key == "statistics" && m.id in setOf("listening-statistics", "ai-statistics")) {
            ScriptText(if (m.id == "listening-statistics")
                t("授权后，播放器将在本机记录收听统计。","This enables local listening statistics.")
                else t("授权后，播放器可在本机记录模型用量。","This enables local model usage metering."),
                style = MaterialTheme.typography.caption)
        }
    }
    SmallAction({ more = !more }) { ScriptText(t("查看标识和校验值","ID and checksum")) }
    if (more) ScriptText(m.id + "\nSHA-256  " + digest, style = MaterialTheme.typography.caption)
}

@Composable
internal fun GuideLink() {
    val t=labels()
    val ctx=LocalContext.current
    SettingRow(t("插件开发指南","Developer guide"),t("接口、模板和可导入示例","API, templates and examples"),Glyph.Book,"plugin-guide") {
        val doc = if (t.zh) "README.md" else "README.en.md"
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/hair-0/Semplice/blob/main/sdk/" + doc))) }
    }
}

private class PluginConfirmation(
    val title: String,
    val description: String,
    val execute: suspend () -> Unit,
)

@Composable
internal fun PluginManager(model: MainViewModel, settings: AppSettings, bottom: Dp, playerUpdate: () -> Unit) {
    val t = labels()
    val scope=rememberCoroutineScope()
    val store=model.scripts.store
    val plugins by store.installed.collectAsStateWithLifecycle()
    var section by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    val issues = remember(plugins, t.zh) {
        val byId = plugins.associateBy { it.manifest.id }
        plugins.associate { it.manifest.id to t.pluginIssues(it, byId, store) }
    }
    val reviewCount = issues.count { it.value.isNotEmpty() }
    val listed = remember(plugins, section, query, issues) {
        plugins.filter { plugin ->
            when (section) {
                1 -> true
                2 -> issues[plugin.manifest.id].orEmpty().isNotEmpty()
                else -> plugin.matchesPlugin(query)
            }
        }.sortedByDescending { it.pinned }
    }
    var editing by remember { mutableStateOf<InstalledPlugin?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<PluginConfirmation?>(null) }
    var config by remember { mutableStateOf(false) }
    if (config) ModelSettings(model) { config=false }
    fun run(task:suspend ()->Unit) {
        scope.launch {
            try { task() } catch(e:CancellationException) { throw e }
            catch(_:Exception) { model.showMessage(R.string.action_failed) }
        }
    }
    editing?.let { PluginAccessDialog(model, { editing = null }, it) }
    pending?.let { request -> ConfirmDialog(request.title,request.description,{pending=null},
        {pending=null;run(request.execute)},android.R.string.ok) }
    TrackedColumn(contentPadding=PaddingValues(16.dp,10.dp,16.dp,bottom+16.dp),modifier=Modifier.testTag("settings-PLUGINS")) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BubbleTabs(listOf(t("已安装","Installed"), t("更新中心","Updates"), t("待检查 · $reviewCount","Review · $reviewCount")),
                    section) { section = it; expanded = null }
                if (section == 1) UpdateChannels(model, plugins, playerUpdate)
                if (section == 0) {
                    PillAction({ model.pluginImport.show() },Modifier.fillMaxWidth().testTag("plugin-import")) {
                        GlyphIcon(Glyph.Import); Spacer(Modifier.width(10.dp)); ScriptText(t("导入或更新插件","Import or update"))
                    }
                    if (plugins.size > 5 || query.isNotEmpty()) OutlinedTextField(query, { query = it.take(100) },
                        Modifier.fillMaxWidth().testTag("plugins-search"), singleLine = true,
                        label = { ScriptText(t("名称、作者或标识","Name, author or ID")) })
                    GuideLink()
                }
                if (listed.isEmpty() && section != 1)
                    ScriptText(when {
                        section == 2 -> t("签名、权限、依赖和运行状态均正常。","No issues with signatures, access, dependencies or operation.")
                        query.isNotEmpty() -> t("没有匹配的插件","No matching plugins")
                        else -> t("尚未安装插件，可在更新中心恢复内置插件。","Restore built-ins in Updates.")
                    }, color = supportingColor())
            }
        }
        items(listed,key={it.manifest.id}) { p ->
            val m=p.manifest
            val id=m.id
            Column(Modifier.fillMaxWidth().padding(vertical=5.dp).glassCard().padding(12.dp)) {
                Row(Modifier.fillMaxWidth().testTag("plugin-card-$id").clickable { expanded=if (expanded==id) null else id },
                    verticalAlignment=Alignment.CenterVertically) {
                    PluginIcon(model,p)
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        ScriptText(t.title(m),style=MaterialTheme.typography.subtitle1)
                        val channel = if (p.isBundled) t("内置","Built-in") else t("外部","External")
                        val pin = if (p.pinned) t(" · 置顶"," · Pinned") else ""
                        ScriptText("v${m.version} · $channel$pin",style=MaterialTheme.typography.caption)
                        if (section != 1) {
                            val notes = issues[id].orEmpty()
                            if (notes.isNotEmpty()) ScriptText(if (section == 2) notes.joinToString("\n") else notes.first(),
                                style=MaterialTheme.typography.caption, color=MaterialTheme.colors.primary)
                        }
                    }
                    Switch(p.enabled,{checked->run {
                        store.enable(id,checked)
                        if(!checked) model.applicationContext.sempliceGraph.downloads.stopPluginTasks("plugin:"+id)
                    }})
                    GlyphIcon(if (expanded==id) Glyph.Up else Glyph.Down,size=16.dp)
                }
                if (section == 1) PluginChannel(model, p)
                if (expanded==id) {
                    Spacer(Modifier.height(10.dp))
                    ScriptText(m.author + "  ·  " + id, style = MaterialTheme.typography.caption)
                    ScriptText(t.detail(m))
                    if (section != 2) issues[id].orEmpty().drop(if (section == 0) 1 else 0).forEach {
                        ScriptText(it, color = MaterialTheme.colors.error, style = MaterialTheme.typography.body2)
                    }
                    SmallAction({ run { store.pin(id, !p.pinned) } }, Modifier.testTag("plugin-pin-$id")) {
                        GlyphIcon(Glyph.Pin, size = 16.dp)
                        Spacer(Modifier.width(6.dp))
                        ScriptText(if (p.pinned) t("取消置顶","Unpin") else t("在探索中置顶","Pin in Explore"))
                    }
                    PillAction({editing=p}) { ScriptText(t("权限与签名","Access and signature")) }
                    if ("ai" in m.permissions) PillAction({config=true}) { ScriptText(t("模型设置","Model settings")) }
                    if (p.canRollback) PillAction({
                        pending = PluginConfirmation(t("回退到上个版本", "Roll back"),
                            t.title(m) + t(" 将恢复旧版代码和对应配置。", " will use the previous version and its saved settings.")) {
                            store.rollback(id)
                        }
                    }) { ScriptText(t("回退版本","Roll back")) }
                    PillAction({
                        val detail = when (id) {
                            "listening-statistics" -> t("将清除插件设置、关闭并清除所有分时数据。保留每日收听记录和每日推荐。",
                                "Clear plugin settings and disable and delete hourly totals. Daily history and mixes will be kept.")
                            "library-health" -> t("将停止检查并清除扫描进度和报告。音乐文件会保留。",
                                "Stop the scan and clear progress and reports. Music files will be kept.")
                            "batch-workspace" -> t("将清除流程设置和任务历史。已完成的修改会保留。",
                                "Clear workflow settings and task history. Completed edits will remain.")
                            else -> t("将清除该插件保存的设置和数据，保留已授予的权限。",
                                "Clear settings and data stored by this plugin. Permissions will be kept.")
                        }
                        pending = PluginConfirmation(t("清除插件数据","Clear data"), t.title(m) + "\n" + detail) {
                            store.clearData(id)
                        }
                    }) { ScriptText(t("清除插件数据","Clear data")) }
                    PillAction({
                        pending = PluginConfirmation(t("卸载并保留配置","Remove and keep settings"),
                            t.title(m) + t(" 将停止运行。重新安装后需再次确认权限。",
                                " will stop running. Review permissions again after reinstalling.")) {
                            store.remove(id, false)
                            model.applicationContext.sempliceGraph.downloads.stopPluginTasks("plugin:"+id)
                        }
                    }) { ScriptText(t("卸载并保留配置","Remove and keep settings"),color=MaterialTheme.colors.error) }
                }
            }
        }
        if (section == 0 && plugins.any { "downloads" in it.manifest.permissions }) item {
            SwitchRow(stringResource(R.string.source_artist),null,settings.downloadAuthor,true,"download-author") { model.setDownloadMetadata(false,it) }
            SwitchRow(stringResource(R.string.source_art),null,settings.downloadCover,true,"download-art") { model.setDownloadMetadata(true,it) }
        }
    }
}

@Composable
internal fun ExtensionPage(id:String,model:MainViewModel,now:NowPlaying,bottom:Dp,back:()->Unit,manage:()->Unit,downloads:()->Unit) {
    val list by model.scripts.store.installed.collectAsStateWithLifecycle()
    val p = list.firstOrNull { it.manifest.id == id }
    if(p == null || !p.enabled || (!p.pendingReview && !model.scripts.store.allowed(id,p.digest))) {
        BackOnly(back)
        EmptyScene(Glyph.Puzzle, labels()("插件未启用或缺少依赖","Disabled or missing dependencies")) {
            PillAction(manage) { ScriptText(stringResource(R.string.plugin_management)) }
        }
    } else key(p.digest,p.permissions) { PluginPage(p,model,bottom,back,downloads,now.song?.id) }
}
