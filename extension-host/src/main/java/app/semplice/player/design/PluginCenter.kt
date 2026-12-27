package app.semplice.player.design

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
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
        "domain","address" -> invoke("只接受公开 HTTPS 地址","Public HTTPS URLs only")
        else -> invoke("操作失败，请检查插件、权限和连接","Check the plugin, permissions and connection")
    }
}
@Composable internal fun labels() = Labels(LocalConfiguration.current.locales[0].language == "zh")

// These are the grants used to render home() in the bundled release. A newer
// package can change its requirements independently of the player.
internal fun PluginManifest.homePermissions(): Set<String> {
    if (version != BUNDLED_PLUGIN_VERSION) return emptySet()
    return when (id) {
        "ai-library" -> setOf("storage", "library")
        "batch-workspace" -> setOf("storage", "library", "events")
        "ai-statistics", "listening-statistics" -> setOf("statistics")
        else -> emptySet()
    }
}

@Composable
internal fun PluginIcon(model: MainViewModel, p: InstalledPlugin) {
    val icon = p.manifest.icon
    val bitmap by produceState<android.graphics.Bitmap?>(null, p.digest) {
        value = if (icon == null) null else runCatching {
            withContext(Dispatchers.IO) {
                decodeIcon(model.scripts.store.asset(p.manifest.id,icon,p.digest),96)
            }
        }.getOrNull()
    }
    if (bitmap != null) CoverImage(bitmap, Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)))
    else Box(Modifier.size(46.dp).glassCard(),contentAlignment = Alignment.Center) { GlyphIcon(Glyph.Puzzle) }
}

@Composable
internal fun ImportPanel(model:MainViewModel, dismiss:()->Unit, initial: InstalledPlugin? = null,
    onSaved: () -> Unit = dismiss) {
    val store = model.scripts.store
    val t = labels()
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<PackagePreview?>(null) }
    var grants by remember { mutableStateOf(initial?.permissions ?: emptySet()) }
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    fun launch(block: suspend ()->Unit) {
        if (busy) return
        busy = true
        issue = null
        scope.launch {
            try { block() } catch(e:CancellationException) { throw e }
            catch(e:Exception) { issue = t.error(e) }
            finally { busy = false }
        }
    }
    fun show(p:PackagePreview) {
        preview = p
        val prior = store.installed.value.firstOrNull { it.manifest.id == p.manifest.id }
        val unchanged = prior?.manifest?.domains.orEmpty().containsAll(p.manifest.domains)
        grants = store.granted(p.manifest.id).intersect(p.manifest.permissions.toSet()).let {
            if (unchanged && p.signed) it else if(p.signed) it-"network" else emptySet()
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) launch { show(store.preview(uri)) }
    }
    val m = preview?.manifest ?: initial?.manifest
    val signed = preview?.signed ?: initial?.signed ?: false
    val firstReview = initial?.pendingReview == true
    val installed by store.installed.collectAsStateWithLifecycle()
    val old = installed.firstOrNull { it.manifest.id == m?.id }
    val savingAccess = busy && initial != null
    // The signature, domains and grants must remain reachable at large font scales.
    val reviewScroll = rememberScrollState()
    LaunchedEffect(m?.id) { reviewScroll.scrollTo(0) }
    GlassAlert({ if (!savingAccess) dismiss() }, title = { ScriptText(if (m == null) t("导入插件","Import plugin") else t.title(m)) },
        text = {
            Column(Modifier.verticalScroll(reviewScroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (m == null) {
                    ScriptText(t("选择 .js 脚本或 .zip 插件包，最大 8 MiB。","Choose a .js script or .zip package up to 8 MiB."))
                    PillAction({ picker.launch(arrayOf("*/*")) },Modifier.fillMaxWidth(),!busy) {
                        GlyphIcon(Glyph.Folder); Spacer(Modifier.width(8.dp)); ScriptText(t("选择本地文件","Choose a file"))
                    }
                    OutlinedTextField(url,{ url=it.take(4096) },Modifier.fillMaxWidth().testTag("plugin-url"),
                        label={ ScriptText(t("HTTPS 直链","HTTPS link")) },singleLine=true)
                } else {
                    ScriptText(m.author + "  ·  " + (old?.takeIf { initial == null }?.let { it.manifest.version + " → " } ?: "") + m.version)
                    ScriptText(t.detail(m))
                    ScriptText(if (signed) t("已验证发行签名","Verified publisher signature") else
                        t("未签名脚本。作者信息未经验证。请仅授予你信任的插件所需权限。","Unsigned code. The author is unverified. Grant access only if you trust this plugin."),
                        color=if(signed) MaterialTheme.colors.primary else MaterialTheme.colors.error)
                    if (firstReview) ScriptText(
                        t("这是预装插件。首次使用前，请选择要授予的权限。取消将保留未授权状态。",
                            "This plugin came with Semplice. Choose its access before first use. Cancel to leave it unapproved."),
                        Modifier.testTag("plugin-review-" + m.id), style=MaterialTheme.typography.body2)
                    if (m.domains.isNotEmpty()) ScriptText(m.domains.joinToString(" · "), style=MaterialTheme.typography.caption)
                    if (m.dependencies.isNotEmpty()) ScriptText(t("依赖 ","Requires ") + m.dependencies.entries.joinToString { it.key+" "+it.value })
                    if (!firstReview && m.permissions.any { it !in grants }) {
                        ScriptText(t("逐项选择权限。未授权的功能将无法使用，之后可在插件管理中调整。",
                            "Review each permission. Features without access will be unavailable. You can change this later."),
                            style=MaterialTheme.typography.body2)
                    }
                    val home = m.homePermissions()
                    m.permissions.forEach { key ->
                        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("plugin-grant-" + key)
                            .toggleable(key in grants, enabled = !busy, role = Role.Checkbox) { checked ->
                            grants=if(checked) grants+key else grants-key
                        },verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(key in grants,null,enabled = !busy)
                            val label = t.grant(key) + if (key in home) t("（打开主页所需）"," (needed for home)") else ""
                            ScriptText(label,Modifier.padding(start=12.dp))
                        }
                        if (key == "statistics" && m.id in setOf("listening-statistics", "ai-statistics")) {
                            val note = if (m.id == "listening-statistics")
                                t("授权后，播放器将在本机记录收听统计。","Allowing this lets Semplice log listening statistics on this device.")
                            else t("授权后，播放器可在本机记录模型用量。","Allowing this lets Semplice log model usage on this device.")
                            ScriptText(note,style=MaterialTheme.typography.caption)
                        }
                    }
                    ScriptText(m.id + "\nSHA-256  " + (preview?.digest ?: initial?.digest.orEmpty()),style=MaterialTheme.typography.caption)
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                issue?.let { ScriptText(it,color=MaterialTheme.colors.error) }
            }
        },confirmButton = {
            PillAction({ launch {
                when {
                    m == null -> show(store.preview(url.trim()))
                    initial != null -> { store.permissions(m.id,grants,initial.digest); onSaved() }
                    else -> {
                        store.install(checkNotNull(preview),grants) { model.scripts.engine.validate(it) }
                        dismiss()
                    }
                }
            } },Modifier.testTag("plugin-confirm"),enabled=!busy && (m != null || url.isNotBlank()) &&
                (!firstReview || grants.isNotEmpty())) {
                ScriptText(when {
                    m == null -> t("读取链接","Review link")
                    initial != null -> t("保存权限","Save access")
                    old != null -> t("更新","Update")
                    else -> t("确认导入","Import")
                })
            }
        },dismissButton={ TextButton(dismiss,Modifier.testTag("plugin-cancel"),enabled=!savingAccess) { ScriptText(stringResource(R.string.cancel)) } })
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

@Composable
internal fun PluginManager(model:MainViewModel,settings:AppSettings,bottom:Dp) {
    val t = labels()
    val scope=rememberCoroutineScope()
    val store=model.scripts.store
    val plugins by store.installed.collectAsStateWithLifecycle()
    var importing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<InstalledPlugin?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Pair<String,suspend () -> Unit>?>(null) }
    var config by remember { mutableStateOf(false) }
    if (config) ModelSettings(model) { config=false }
    fun run(task:suspend ()->Unit) {
        scope.launch {
            try { task() } catch(e:CancellationException) { throw e }
            catch(_:Exception) { model.showMessage(R.string.action_failed) }
        }
    }
    if (importing || editing != null) ImportPanel(model,{importing=false;editing=null},editing)
    pending?.let { request -> ConfirmDialog(request.first,t("确认执行此操作？","Continue?"),{pending=null},
        {pending=null;run(request.second)},android.R.string.ok) }
    TrackedColumn(contentPadding=PaddingValues(16.dp,10.dp,16.dp,bottom+16.dp),modifier=Modifier.testTag("settings-PLUGINS")) {
        item {
            PillAction({ importing=true },Modifier.fillMaxWidth().testTag("plugin-import")) {
                GlyphIcon(Glyph.Import); Spacer(Modifier.width(10.dp));ScriptText(t("导入或更新插件","Import or update"))
            }
            GuideLink()
        }
        items(plugins,key={it.manifest.id}) { p ->
            val m=p.manifest
            val id=m.id
            Column(Modifier.fillMaxWidth().padding(vertical=5.dp).glassCard().padding(12.dp)) {
                Row(Modifier.fillMaxWidth().clickable { expanded=if (expanded==id) null else id },
                    verticalAlignment=Alignment.CenterVertically) {
                    PluginIcon(model,p)
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        ScriptText(t.title(m),style=MaterialTheme.typography.subtitle1)
                        ScriptText("v"+m.version+" · "+m.author,style=MaterialTheme.typography.caption)
                        if (p.pendingReview) ScriptText(t("首次使用前需确认权限","Review access before first use"),
                            style=MaterialTheme.typography.caption, color=MaterialTheme.colors.primary)
                    }
                    Switch(p.enabled,{checked->run {
                        store.enable(id,checked)
                        if(!checked) model.applicationContext.sempliceGraph.downloads.stopPluginTasks("plugin:"+id)
                    }})
                    GlyphIcon(if (expanded==id) Glyph.Up else Glyph.Down,size=16.dp)
                }
                if (expanded==id) {
                    Spacer(Modifier.height(10.dp));ScriptText(t.detail(m))
                    if (p.lastError!=null) ScriptText(t("上次运行失败 · ","Last error · ")+p.lastError)
                    if (m.dependencies.isNotEmpty()) ScriptText(t("依赖 ","Requires ")+m.dependencies.keys.joinToString())
                    TextButton({editing=p}) { ScriptText(t("权限与签名","Access and signature")) }
                    if ("ai" in m.permissions) TextButton({config=true}) { ScriptText(t("模型设置","Model settings")) }
                    if (p.canRollback) TextButton({pending=t("回退到上个版本","Roll back") to suspend {store.rollback(id)}}) { ScriptText(t("回退版本","Roll back")) }
                    TextButton({pending=t("清除插件数据","Clear data") to suspend {store.clearData(id)}}) { ScriptText(t("清除插件数据","Clear data")) }
                    TextButton({pending=t("卸载并保留配置","Remove and keep settings") to suspend {
                        store.remove(id,false)
                        model.applicationContext.sempliceGraph.downloads.stopPluginTasks("plugin:"+id)
                    }}) { ScriptText(t("卸载并保留配置","Remove and keep settings"),color=MaterialTheme.colors.error) }
                }
            }
        }
        if (plugins.any { "downloads" in it.manifest.permissions }) item {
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
