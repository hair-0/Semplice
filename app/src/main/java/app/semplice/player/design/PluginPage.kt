package app.semplice.player.design

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.library.HealthComparison
import app.semplice.player.R
import app.semplice.player.sempliceGraph
import app.semplice.player.script.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*

// Retain only a selection while reviewing lyrics access. Never carry drafts or edit handles across a grant.
private data class LyricSelection(val id: String, val task: String)

private data class PluginHistory(val page: JsonObject, val query: String, val fields: Map<String,String>,
                                 val position: Int, val offset: Int)
private data class Approval(val title:String,val body:String,val picture:ByteArray?,val backup:Boolean,val answer:CompletableDeferred<Boolean>)

@Composable
internal fun PluginPage(plugin:InstalledPlugin,model:MainViewModel,bottom:Dp,back:()->Unit,
    downloads:(()->Unit)?=null,initialId:String?=null,initialMethod:String="home",initialQuery:String="",
    task:String="",initialSelection:Set<String> = emptySet(),initialData:JsonObject=buildJsonObject {},
    onFolders:(()->Unit)?=null) {
    val t = labels()
    if (plugin.pendingReview) {
        key(plugin.digest) {
            TopLine(t.title(plugin.manifest),back)
            // Only cancellation navigates away. A successful save publishes the
            // reviewed revision, which replaces this dialog with the plugin page.
            PluginAccessDialog(model,back,plugin,onSaved={})
        }
        return
    }
    var pendingLyrics by remember(plugin.digest) { mutableStateOf<LyricSelection?>(null) }
    key(plugin.digest,plugin.permissions) {
        val resume = remember { pendingLyrics?.takeIf { "lyrics" in plugin.permissions && "library" in plugin.permissions } }
        LaunchedEffect(Unit) { pendingLyrics = null }
        val required = when {
            initialMethod == "home" -> plugin.manifest.homePermissions()
            initialId != null || initialMethod in setOf("lookupForm","localEntry") -> setOf("library")
            else -> emptySet()
        }
        val missing = required - plugin.permissions
        if (missing.isNotEmpty()) {
            var reviewing by remember { mutableStateOf(false) }
            if (reviewing) PluginAccessDialog(model,{reviewing=false},plugin)
            TopLine(t.title(plugin.manifest),back)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = bottom)) {
                EmptyScene(Glyph.Permission,t("需要以下权限","Access required"),missing.joinToString("\n", transform=t::grant)) {
                    PillAction({reviewing=true},Modifier.testTag("plugin-review-access")) {
                        ScriptText(t("权限与签名","Access and signature"))
                    }
                }
            }
        } else PluginContent(plugin, model, bottom, back, downloads,
            resume?.id ?: initialId, if (resume == null) initialMethod else "prepare", initialQuery,
            resume?.task ?: task, initialSelection, if (resume == null) initialData else buildJsonObject {},
            onFolders, onLyricsAccess = { pendingLyrics = it })
    }
}

@Composable
private fun PluginContent(plugin:InstalledPlugin,model:MainViewModel,bottom:Dp,back:()->Unit,
    downloads:(()->Unit)?=null,initialId:String?=null,initialMethod:String="home",initialQuery:String="",
    task:String="",initialSelection:Set<String> = emptySet(),initialData:JsonObject=buildJsonObject {},
    onFolders:(()->Unit)?=null, onLyricsAccess: (LyricSelection?) -> Unit) {
    val t=labels()
    val m=plugin.manifest
    val host=model.scripts
    val pendingProvider = if (m.id == "batch-workspace" && m.bundledUi) {
        val installed by host.store.installed.collectAsStateWithLifecycle()
        installed.firstOrNull { it.manifest.id == "ai-library" && it.enabled && !it.availableToBatch }
    } else null
    val uri=LocalUriHandler.current
    val resources = LocalResources.current
    val keyboard=LocalSoftwareKeyboardController.current
    val scope=rememberCoroutineScope()
    val authorize=rememberWriteAuthorization(model)
    var approval by remember { mutableStateOf<Approval?>(null) }
    var config by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf<JsonObject?>(null) }
    var message by remember { mutableStateOf("") }
    var missingGrant by remember { mutableStateOf<String?>(null) }
    var grantDialog by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(buildJsonObject {}) }
    val stack=remember { mutableStateListOf<PluginHistory>() }
    var query by remember { mutableStateOf(initialQuery) }
    var selected by remember { mutableStateOf(initialSelection) }
    val defaults = remember { PluginSelectionDefaults(initialSelection.isNotEmpty()) }
    val fields=remember { mutableStateMapOf<String,String>() }
    val list=rememberLazyListState()
    var job by remember { mutableStateOf<Job?>(null) }
    var zoom by remember { mutableStateOf<Bitmap?>(null) }
    val healthPage = plugin.signed && m.id == "library-health"
    fun sameCategory(result: JsonObject) = healthPage && result.str("healthCategory").isNotEmpty() &&
        result.str("healthCategory") == page.str("healthCategory") && result.str("healthReport") == page.str("healthReport")
    fun toggle(ids: Set<String>) {
        val next = togglePluginSelection(selected, ids)
        if (next != null) selected = next
        else model.showMessage(R.string.plugin_selection_limit)
    }
    fun lyricSelection(result: JsonObject): LyricSelection? {
        if (!plugin.signed || m.id != "ai-library" || "library" !in plugin.permissions ||
            "lyrics" in plugin.permissions) return null
        val mode = result.str("lyricAccessTask")
        if (mode !in setOf("search", "format", "transcribe", "align", "language")) return null
        val id = (result["track"] as? JsonObject)?.str("id")?.takeIf { it.isNotBlank() } ?: return null
        return LyricSelection(id, mode)
    }
    fun display(result:JsonObject, previous: PluginHistory? = null, reset: Boolean = true) {
        val ids = result.array("rows").asSequence().filterIsInstance<JsonObject>().take(1000)
            .map { it.str("selectable") }.filter { it.isNotBlank() && it.length <= 512 }.toSet()
        val group = if (healthPage) result.str("healthReport") + "/" + result.str("healthCategory")
            else result.str("selectionScope")
        selected = defaults.page(selected, ids, group)
        if (defaults.overflow) model.showMessage(R.string.plugin_selection_limit)
        page=result
        missingGrant = if (lyricSelection(result) == null) null else "lyrics"
        if (previous == null && "queryValue" in result) query = result.str("queryValue").take(4096)
        fields.clear()
        result.array("fields").filterIsInstance<JsonObject>().take(30).forEach { fields[it.str("key")]=it.str("value").take(20000) }
        // A script may finish while the list is being measured. Apply the position
        // with the new rows on the next layout pass, without forcing a nested measure.
        if (previous != null) fields.putAll(previous.fields)
        if (reset) list.requestScrollToItem(previous?.position ?: 0, previous?.offset ?: 0)
    }
    val bridge=remember(plugin.digest,plugin.permissions) {
        ScriptCallbacks(plugin,model,t,{title,body,picture,backup ->
            val pending=Approval(title,body,picture,backup,CompletableDeferred())
            approval=pending
            try { pending.answer.await() } finally { if(approval===pending) approval=null }
        },authorize,{message=it},{uri.openUri(it)},{config=true},{partial=it})
    }
    fun run(method:String,data:JsonObject=buildJsonObject {},first:Boolean=false) {
        if(working || method.isBlank()) return
        keyboard?.hide()
        partial=null
        working=true
        missingGrant = null
        message=""
        job=scope.launch {
            try {
                val input=buildJsonObject {
                    put("lang",if(t.zh) "zh" else "en")
                    if (method == "catalog") put("progressive", true)
                    put("query",query.take(4096));put("task",task)
                    if (method=="prepare" && data.isEmpty() && initialId!=null && "library" in plugin.permissions) {
                        val chosen=model.library.track(initialId)
                        putJsonObject("data"){put("task",task);if(chosen!=null)put("track",chosen.asScriptItem())}
                    } else put("data",data)
                    put("fields",Json.encodeToJsonElement(fields.toMap()))
                    if ("library" in plugin.permissions) {
                        put("selected",Json.encodeToJsonElement(selected.take(PLUGIN_SELECTION_LIMIT)))
                        initialId?.let { model.library.track(it) }?.let { put("track",it.asScriptItem()) }
                    }
                }
                val response=host.invoke(m.id,method,input,digest=plugin.digest,callback=bridge.forInvocation(method, input)) as? JsonObject ?: return@launch
                val answer=if (m.id=="online-lyrics" && "actions" in response) {
                    JsonObject(response + ("actions" to JsonArray(response.array("actions").filterNot {
                        val args=(it as? JsonObject)?.get("data") as? JsonObject
                        args!=null && args.str("id").startsWith("plugin:") && args.str("writeBack")=="true"
                    })))
                } else response
                if (listOf("rows", "actions", "fields", "query", "toolbar", "charts", "metrics", "track").any { it in answer }) {
                    val group = answer.str("selectionGroup")
                    val replace = (answer.str("replace") == "true" && page.str("replace") == "true") ||
                        (group.isNotEmpty() && group == page.str("selectionGroup"))
                    if (plugin.signed && m.id == "ai-library" && method == "save" && answer.str("saved") == "true") {
                        // Keep the user's search and scroll position. Completed edit forms are obsolete.
                        while (stack.isNotEmpty() && "searchData" !in stack.last().page) stack.removeAt(stack.lastIndex)
                    } else if (plugin.signed && m.id == "online-lyrics" && method == "save" && answer.str("saved") == "true") {
                        // Plain and synced editions share a target. Their old review tokens
                        // were invalidated together, so Back should return to the matches.
                        while (stack.lastOrNull()?.page?.array("actions")?.any {
                                (it as? JsonObject)?.str("method") == "save"
                            } == true) stack.removeAt(stack.lastIndex)
                    } else if (!first && !replace && !sameCategory(answer) && answer != page && page.isNotEmpty()) {
                        if (stack.size == 8) stack.removeAt(0)
                        stack.add(PluginHistory(page, query, fields.toMap(), list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset))
                    }
                    display(answer, reset = !replace)
                }
                message=answer.str("message").take(4000)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                missingGrant = (e as? MissingPluginAccess)?.grant
                list.requestScrollToItem(0)
                message = if (e is app.semplice.player.MetadataWriteFailure) resources.getString(e.reason) else t.error(e)
            } finally { working=false; partial=null }
        }
    }
    fun search() = run("search", page["searchData"] as? JsonObject ?: buildJsonObject {})
    var batchSelection by remember { mutableStateOf<Set<String>?>(null) }
    val report = (page["report"] as? JsonObject)?.takeIf {
        plugin.signed && m.id in setOf("ai-statistics", "listening-statistics") && "statistics" in plugin.permissions && it.validReportRange()
    }
    val toolbar = remember(page, report) {
        val all = page.array("toolbar")
        if (report == null) all else JsonArray(all.filterNot { (it as? JsonObject)?.str("method") == "shareReport" })
    }
    val shareReport = report != null && toolbar.size < page.array("toolbar").size
    var dateRange by remember(report) { mutableStateOf(false) }
    var sharingReport by remember(report) { mutableStateOf(false) }
    fun viewDate(label: String) {
        if (report != null && !working) reportDetails(page, label)?.let { run("home", it) }
    }
    if (dateRange && report != null) ReportPeriodDialog(report, { dateRange = false }) {
        dateRange = false
        run("home", it)
    }
    if (sharingReport && report != null) ShareStatistics(page) { sharingReport = false }
    var comparison by remember(plugin.digest) { mutableStateOf<HealthComparison?>(null) }
    comparison?.let { HealthComparisonDialog(model, plugin, it) { comparison = null } }
    fun trigger(action: JsonObject) {
        if (report != null) when (action.str("method")) {
            "pickPeriod" -> { dateRange = true; return }
            "shareReport" -> { sharingReport = true; return }
            "reportDetails" -> { viewDate((action["data"] as? JsonObject)?.str("label").orEmpty()); return }
        }
        if (healthPage && action.str("method") == "compareCopies") {
            val data = action["data"] as? JsonObject ?: return
            val token = data.str("report").toLongOrNull() ?: return
            comparison = HealthComparison(token, data.str("category"), data.str("id"))
            return
        }
        if (healthPage && action.str("method") == "reviewBatch" && selected.isNotEmpty()) {
            val batch = host.store.installed.value.firstOrNull { it.manifest.id == "batch-workspace" && it.enabled }
            if (batch != null) batchSelection = selected.toSet()
            else message = t("请先在插件管理中恢复或启用批量操作台。", "Restore or enable the batch workspace first.")
        } else run(action.str("method"), action["data"] as? JsonObject ?: buildJsonObject {})
    }
    batchSelection?.let { ids ->
        ToolWindow(model, "batch-workspace", null, { batchSelection = null }, selected = ids)
    }
    if (healthPage && page.containsKey("healthStatus")) {
        val health = model.applicationContext.sempliceGraph.health
        val scan by health.state.collectAsStateWithLifecycle(initialValue = null)
        if (scan != null && scan?.status == "running" && page.str("healthStatus") == "running") {
            val progress = requireNotNull(scan)
            LinearProgressIndicator((progress.done.toFloat() / progress.total.coerceAtLeast(1)).coerceIn(0f, 1f),
                Modifier.fillMaxWidth().testTag("scan-progress"))
            ScriptText(t("正在检查 ", "Checking ") + progress.done + " / " + progress.total,
                Modifier.padding(horizontal = 16.dp))
        }
        LaunchedEffect(scan?.status, working, page.str("healthStatus")) {
            if (scan != null && scan?.status != "running" && page.str("healthStatus") == "running" && !working)
                run("home", first = true)
        }
    }
    fun pop() {
        if(working) { job?.cancel();return }
        if(stack.isEmpty()) back() else {
            val previous=stack.removeAt(stack.lastIndex)
            message=previous.page.str("message").take(4000);query=previous.query;display(previous.page, previous)
        }
    }
    BackHandler(working || stack.isNotEmpty()) { pop() }
    LaunchedEffect(plugin.digest,initialMethod,pendingProvider?.digest) {
        val handlesShares=m.id=="bilibili" && initialMethod=="home"
        if (!handlesShares || model.pendingBiliInput.value==null) run(initialMethod,initialData,true)
        if (handlesShares) model.pendingBiliInput.filterNotNull().collect { link ->
            // A second share may arrive while an approval or a prior search is still in progress.
            snapshotFlow { working }.first { !it }
            if (model.pendingBiliInput.compareAndSet(link,null)) {
                stack.clear()
                query=link
                run("search",first=true)
            }
        }
    }
    if (grantDialog) PluginAccessDialog(model, { onLyricsAccess(null); grantDialog = false }, plugin,
        onSaved = { grantDialog = false })
    if(config) ModelSettings(model) {config=false}
    zoom?.let { image ->
        GlassAlert({zoom=null}, {PillAction({zoom=null}){ScriptText(t("完成","Done"))}}, text={
            CoverImage(image,Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)))
        })
    }
    approval?.let { request ->
        GlassAlert({request.answer.complete(false)},
            confirmButton={ PillAction({request.answer.complete(true)}) { ScriptText(t("确认","Confirm")) }},
            dismissButton={ SmallAction({request.answer.complete(false)}) { ScriptText(stringResource(R.string.cancel)) }},
            title={ ScriptText(request.title) },
            text={
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    ScriptText(t.title(m),style=MaterialTheme.typography.caption)
                    request.picture?.let { bytes ->
                        val image=remember(bytes) {decodeIcon(bytes,512)}
                        CoverImage(image,Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                    }
                    ScriptText(request.body)
                    if (request.backup) OriginalBackupFolder()
                }
            })
    }
    TopLine(page.str("title").take(90).ifBlank {t.title(m)},::pop) {
        if (shareReport) GlyphButton(Glyph.Share, t("分享报告", "Share report"), { sharingReport = true },
            Modifier.testTag("report-share"), enabled = !working)
        if ("ai" in m.permissions && page.array("toolbar").isEmpty()) GlyphButton(Glyph.Controls,t("模型设置","Model settings"),{config=true})
        if(downloads!=null && "download" in m.capabilities) GlyphButton(Glyph.DownloadManager,stringResource(R.string.download_manager),downloads)
        GlyphButton(if(working) Glyph.Close else Glyph.Reload,t("停止或刷新","Stop or refresh"), {
            if(working) job?.cancel() else {stack.clear();run(initialMethod,initialData,true)}
        })
    }
    if(working) LinearProgressIndicator(Modifier.fillMaxWidth())
    val pageTag = if (!working && page.isNotEmpty()) "plugin-ready-" else "plugin-page-"
    TrackedColumn(state = list, contentPadding = PaddingValues(14.dp, 10.dp, 14.dp, bottom + 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.pageEntrance(stack.size, stack.isNotEmpty()).testTag(pageTag + m.id)) {
        partial?.let { early ->
            item {
                Column(Modifier.fillMaxWidth().glassCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScriptText(early.str("message"), style = MaterialTheme.typography.body2)
                    early.array("rows").filterIsInstance<JsonObject>().take(5).forEach { option ->
                        Column(Modifier.fillMaxWidth().clickable {
                            val searchJob = job
                            scope.launch {
                                if (searchJob != null && searchJob === job) {
                                    searchJob.cancelAndJoin()
                                    if (job === searchJob) trigger(option)
                                }
                            }
                        }.padding(vertical = 8.dp)) {
                            ScriptText(option.str("title"), style = MaterialTheme.typography.subtitle1)
                            ScriptText(option.str("subtitle"), color = supportingColor())
                        }
                    }
                }
            }
        }
        if (pendingProvider != null) item {
            var reviewing by remember(pendingProvider) { mutableStateOf(false) }
            if (reviewing) PluginAccessDialog(model,{reviewing=false},pendingProvider)
            PillAction({reviewing=true},Modifier.testTag("batch-review-ai"),enabled=!working) {
                ScriptText(t("授权 AI 曲库工具访问曲库和模型","Review library and model access for AI library"))
            }
        }
        if (report != null) item {
            SmallAction({ dateRange = true }, Modifier.testTag("report-dates"), enabled = !working) {
                ScriptText(report.str("from") + "  –  " + report.str("to"),
                    Modifier.weight(1f, fill = false), style = MaterialTheme.typography.body2)
                Spacer(Modifier.width(6.dp))
                GlyphIcon(Glyph.Down, size = 14.dp)
            }
        }
        if (toolbar.isNotEmpty()) item { PluginActions(toolbar, !working, ::trigger) }
        if (message.isNotBlank()) item {
            ScriptText(message, Modifier.padding(horizontal = 4.dp, vertical = 4.dp).testTag("plugin-message"),
                style = MaterialTheme.typography.body2)
        }
        // Only the signed health page may navigate here. The system picker stays in the host.
        if (healthPage && onFolders != null && page["showFolders"] == JsonPrimitive(true)) item {
            PillAction(onFolders, Modifier.testTag("health-folders"), enabled = !working) {
                GlyphIcon(Glyph.Folder, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                ScriptText(stringResource(R.string.folder_settings))
            }
        }
        if (missingGrant?.let { it in m.permissions } == true) item {
            PillAction({
                onLyricsAccess(lyricSelection(page))
                grantDialog = true
            }, Modifier.testTag("plugin-review-access")) {
                ScriptText(t("权限与签名", "Access and signature"))
            }
        }
        if ("library" in plugin.permissions) (page["track"] as? JsonObject)?.let { track ->
            item {
                val id = track.str("id")
                val cover by produceState<Bitmap?>(null, id, plugin.digest) {
                    value = withContext(Dispatchers.IO) {
                        try { model.library.track(id)?.let { model.covers.load(it, 200) } }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CoverImage(cover, Modifier.size(66.dp).clip(RoundedCornerShape(13.dp)))
                    Column(Modifier.weight(1f)) {
                        ScriptText(track.str("title"), style = MaterialTheme.typography.subtitle1, maxLines = 2)
                        ScriptText(track.str("subtitle"), style = MaterialTheme.typography.body2,
                            color = supportingColor(), maxLines = 2)
                    }
                    (track["action"] as? JsonObject)?.let { action ->
                        PillAction({ trigger(action) }, enabled = !working) { ScriptText(action.str("title")) }
                    }
                }
            }
        }
        if (page.array("metrics").isNotEmpty()) item { PluginMetrics(page.array("metrics")) }
        page.array("charts").filterIsInstance<JsonObject>().take(4).forEach { chart ->
            val controls = chart.array("controls")
            if (controls.isNotEmpty()) item { PluginActions(controls, !working, ::trigger) }
            item { PluginChart(chart, if (!working && report != null && chart.str("drill") == "true") ::viewDate else null) }
        }
        if ("query" in page) item {
            Row(verticalAlignment=Alignment.CenterVertically) {
                OutlinedTextField(query,{query=it.take(4096)},Modifier.weight(1f).testTag("plugin-search"),
                    singleLine=true,label={ScriptText(page.str("query"))},
                    keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
                    keyboardActions=KeyboardActions(onSearch={search()}),
                    trailingIcon={if(query.isNotBlank()) GlyphButton(Glyph.Close,t("清空","Clear"),{
                        query=""
                        if ("searchData" in page) search() else { stack.clear(); run("home", first=true) }
                    }, enabled = !working)})
                GlyphButton(Glyph.Search,t("搜索","Search"),::search,Modifier.testTag("plugin-submit"),enabled=!working)
            }
        }
        page.array("fields").filterIsInstance<JsonObject>().take(30).forEach { field ->
            item {
                val key=field.str("key")
                OutlinedTextField(fields[key].orEmpty(),{fields[key]=it.take(20000)},Modifier.fillMaxWidth(),
                    label={ScriptText(field.str("label"))},maxLines=5,
                    visualTransformation=if(field.str("secret")=="true") PasswordVisualTransformation() else VisualTransformation.None)
            }
        }
        if (page.str("hint").isNotBlank()) item {
            ScriptText(page.str("hint").take(1000), style = MaterialTheme.typography.caption, color = supportingColor())
        }
        if(page.array("actions").isNotEmpty()) item { PluginActions(page.array("actions"),!working,::trigger) }
        if(page.array("rows").any { it is JsonObject && it.containsKey("selectable") }) item {
            val ids=page.array("rows").filterIsInstance<JsonObject>().take(1000).map { it.str("selectable") }
                .filter { it.isNotBlank() && it.length <= 512 }.toSet()
            if (ids.isNotEmpty()) PluginSelectionBar(ids, selected, !working, ::toggle) { selected = emptySet() }
        }
        itemsIndexed(page.array("rows").filterIsInstance<JsonObject>().take(1000)) { index,row ->
            val choice=row.str("selectable").takeIf { it.isNotBlank() && it.length <= 512 }.orEmpty()
            val check = when (row.str("checkState")) {
                "all" -> ToggleableState.On
                "some" -> ToggleableState.Indeterminate
                "none" -> ToggleableState.Off
                else -> null
            }
            val interaction = when {
                choice.isNotEmpty() -> Modifier.toggleable(choice in selected, enabled = !working,
                    role = Role.Checkbox) { toggle(setOf(choice)) }
                check != null -> Modifier.triStateToggleable(check, !working, Role.Checkbox) { trigger(row) }
                row.str("method").isNotBlank() -> Modifier.clickable(enabled = !working) { trigger(row) }
                else -> Modifier
            }
            val target = if (healthPage && row.str("method") == "compareCopies")
                Modifier.testTag("health-compare-$index") else Modifier
            Column(Modifier.fillMaxWidth().then(target).then(interaction)
                .heightIn(min=48.dp).padding(horizontal=6.dp,vertical=7.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    if (check == null && choice.isBlank() && (m.id.endsWith("-statistics") || row.str("image").isNotBlank())) ScriptText((index+1).toString().padStart(2,'0'),color=supportingColor(),style=MaterialTheme.typography.caption)
                    if (choice.isNotBlank()) Checkbox(choice in selected, null, enabled = !working)
                    else if (check != null) TriStateCheckbox(check, null, enabled = !working)
                    val url=row.str("image")
                    if(url.isNotBlank()) {
                        key(url, plugin.digest) {
                            var retry by remember { mutableIntStateOf(0) }
                            var failed by remember { mutableStateOf(false) }
                            val image by produceState<Bitmap?>(null, retry) {
                                failed = false
                                value = try {
                                    withContext(Dispatchers.IO) {
                                        when {
                                            url.startsWith("https://") -> decodeIcon(host.image(plugin, url), 512)
                                            url.startsWith("track:") && "statistics" in plugin.permissions ->
                                                model.library.track(url.removePrefix("track:"))?.let { model.covers.load(it, 128) }
                                            else -> null
                                        }
                                    }
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { null }
                                failed = value == null && url.startsWith("https://")
                            }
                            if (failed) GlyphButton(Glyph.Reload, t("重新加载图片", "Retry image"), { retry++ },
                                Modifier.size(52.dp).testTag("plugin-image-retry-$index"))
                            else CoverImage(image, Modifier.size(52.dp).clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = image != null) { zoom = image })
                        }
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        ScriptText(row.str("title"),style=MaterialTheme.typography.subtitle1)
                        if(row.str("subtitle").isNotBlank()) ScriptText(row.str("subtitle"),style=MaterialTheme.typography.body2,color=supportingColor())
                    }
                    if(row.str("method").isNotBlank()) GlyphIcon(Glyph.Forward,size=16.dp)
                }
                row.str("bar").toFloatOrNull()?.takeIf(Float::isFinite)?.let { fraction ->
                    val tint = LocalDecorativeAccent.current
                    LinearProgressIndicator(fraction.coerceIn(0f, 1f),
                        Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                        color = tint, backgroundColor = tint.copy(alpha = .16f))
                }
                if(row.array("actions").isNotEmpty()) PluginActions(row.array("actions"),!working,::trigger)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginActions(actions: JsonArray, enabled: Boolean, trigger: (JsonObject) -> Unit) {
    val buttons = actions.filterIsInstance<JsonObject>().take(40)
    val groups = buttons.filter { it.str("group").isNotBlank() }.groupBy { it.str("group") }
    val others = buttons.filter { it.str("group").isBlank() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        groups.values.forEach { group ->
            BubbleTabs(group.map { it.str("title").take(80) }, group.indexOfFirst { it.str("selected") == "true" }, enabled) {
                trigger(group[it])
            }
        }
        if (others.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            others.forEach { action ->
                val primary = action.str("kind") == "primary"
                PillAction({ trigger(action) }, if (primary && others.size == 1) Modifier.fillMaxWidth() else Modifier,
                    enabled = enabled, primary = primary) {
                    if (action.str("method") == "catalog") {
                        GlyphIcon(Glyph.Search, size = 18.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    ScriptText(action.str("title").take(240))
                }
            }
        }
    }
}
