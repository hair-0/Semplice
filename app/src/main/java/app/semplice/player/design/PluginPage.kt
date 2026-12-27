package app.semplice.player.design

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.semplice.player.R
import app.semplice.player.script.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*

private data class Approval(val title:String,val body:String,val picture:ByteArray?,val answer:CompletableDeferred<Boolean>)

@Composable
internal fun PluginPage(plugin:InstalledPlugin,model:MainViewModel,bottom:Dp,back:()->Unit,
    downloads:(()->Unit)?=null,initialId:String?=null,initialMethod:String="home",initialQuery:String="",
    task:String="",initialSelection:Set<String> = emptySet(),initialData:JsonObject=buildJsonObject {}) {
    val t = labels()
    if (plugin.pendingReview) {
        key(plugin.digest) {
            TopLine(t.title(plugin.manifest),back)
            // Only cancellation navigates away. A successful save publishes the
            // reviewed revision, which replaces this dialog with the plugin page.
            ImportPanel(model,back,plugin,onSaved={})
        }
        return
    }
    key(plugin.digest,plugin.permissions) {
        val required = when {
            initialMethod == "home" -> plugin.manifest.homePermissions()
            initialId != null || initialMethod in setOf("lookupForm","localEntry") -> setOf("library")
            else -> emptySet()
        }
        val missing = required - plugin.permissions
        if (missing.isNotEmpty()) {
            var reviewing by remember { mutableStateOf(false) }
            if (reviewing) ImportPanel(model,{reviewing=false},plugin)
            TopLine(t.title(plugin.manifest),back)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                EmptyScene(Glyph.Permission,t("需要以下权限","Access required"),missing.joinToString("\n", transform=t::grant)) {
                    PillAction({reviewing=true},Modifier.testTag("plugin-review-access")) {
                        ScriptText(t("权限与签名","Access and signature"))
                    }
                }
            }
        } else PluginContent(plugin,model,bottom,back,downloads,initialId,initialMethod,initialQuery,task,initialSelection,initialData)
    }
}

@Composable
private fun PluginContent(plugin:InstalledPlugin,model:MainViewModel,bottom:Dp,back:()->Unit,
    downloads:(()->Unit)?=null,initialId:String?=null,initialMethod:String="home",initialQuery:String="",
    task:String="",initialSelection:Set<String> = emptySet(),initialData:JsonObject=buildJsonObject {}) {
    val t=labels()
    val m=plugin.manifest
    val host=model.scripts
    val pendingProvider = if (m.id == "batch-workspace" && m.version == BUNDLED_PLUGIN_VERSION) {
        val installed by host.store.installed.collectAsStateWithLifecycle()
        installed.firstOrNull { it.manifest.id == "ai-library" && it.enabled && !it.availableToBatch }
    } else null
    val uri=LocalUriHandler.current
    val keyboard=LocalSoftwareKeyboardController.current
    val scope=rememberCoroutineScope()
    val authorize=rememberAiWriteAuthorization()
    var approval by remember { mutableStateOf<Approval?>(null) }
    var config by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var page by remember { mutableStateOf(buildJsonObject {}) }
    val stack=remember { mutableStateListOf<Pair<JsonObject,String>>() }
    var query by remember { mutableStateOf(initialQuery) }
    var selected by remember { mutableStateOf(initialSelection) }
    val fields=remember { mutableStateMapOf<String,String>() }
    val list=rememberLazyListState()
    var job by remember { mutableStateOf<Job?>(null) }
    var zoom by remember { mutableStateOf<Bitmap?>(null) }
    fun display(result:JsonObject) {
        page=result
        fields.clear()
        result.array("fields").filterIsInstance<JsonObject>().take(30).forEach { fields[it.str("key")]=it.str("value").take(20000) }
        // A script may finish while the list is being measured. Apply the position
        // with the new rows on the next layout pass, without forcing a nested measure.
        list.requestScrollToItem(0)
    }
    val bridge=remember(plugin.digest,plugin.permissions) {
        ScriptCallbacks(plugin,model,t,{title,body,picture ->
            val pending=Approval(title,body,picture,CompletableDeferred())
            approval=pending
            try { pending.answer.await() } finally { if(approval===pending) approval=null }
        },authorize,{message=it},{uri.openUri(it)},{config=true})
    }
    fun run(method:String,data:JsonObject=buildJsonObject {},first:Boolean=false) {
        if(working || method.isBlank()) return
        keyboard?.hide()
        working=true
        message=""
        job=scope.launch {
            try {
                val input=buildJsonObject {
                    put("lang",if(t.zh) "zh" else "en")
                    put("query",query.take(4096));put("task",task)
                    if (method=="prepare" && data.isEmpty() && initialId!=null && "library" in plugin.permissions) {
                        val chosen=model.library.track(initialId)
                        putJsonObject("data"){put("task",task);if(chosen!=null)put("track",chosen.asScriptItem())}
                    } else put("data",data)
                    put("fields",Json.encodeToJsonElement(fields.toMap()))
                    if ("library" in plugin.permissions) {
                        put("selected",Json.encodeToJsonElement(selected.take(500)))
                        initialId?.let { model.library.track(it) }?.let { put("track",it.asScriptItem()) }
                    }
                }
                val response=host.invoke(m.id,method,input,digest=plugin.digest,callback=bridge::call) as? JsonObject ?: return@launch
                val answer=if (m.id=="online-lyrics" && "actions" in response) {
                    JsonObject(response + ("actions" to JsonArray(response.array("actions").filterNot {
                        val args=(it as? JsonObject)?.get("data") as? JsonObject
                        args!=null && args.str("id").startsWith("plugin:") && args.str("writeBack")=="true"
                    })))
                } else response
                if (answer.containsKey("rows") || answer.containsKey("actions") || answer.containsKey("fields") || answer.containsKey("query")) {
                    if(!first && answer != page && page.isNotEmpty()) {
                        if(stack.size==8) stack.removeAt(0)
                        stack.add(page to query)
                    }
                    display(answer)
                }
                message=answer.str("message").take(4000)
            } catch(e:CancellationException) { throw e }
            catch(e:Exception) {
                message=when(e) {
                    is MissingPluginAccess -> t("请在「插件管理 → 权限与签名」中授权","Grant access in Plugin management → Access and signature") + " · " + t.grant(e.grant)
                    is app.semplice.player.ai.AiFailure -> when (e.issue) {
                        app.semplice.player.ai.AiIssue.CHANGED -> t("歌曲或封面已改变，请重新预览","Song or cover changed. Review again.")
                        app.semplice.player.ai.AiIssue.NETWORK -> t("模型连接失败，请稍后重试","Cannot reach the model. Try again later.")
                        app.semplice.player.ai.AiIssue.RATE_LIMIT -> t("服务繁忙，请稍后重试","Rate limit reached. Try again later.")
                        else -> t("检查模型和密钥配置","Check the model and key")
                    }
                    else -> t.error(e)
                }
            } finally { working=false }
        }
    }
    fun trigger(action:JsonObject) = run(action.str("method"),action["data"] as? JsonObject ?: buildJsonObject {})
    fun pop() {
        if(working) { job?.cancel();return }
        if(stack.isEmpty()) back() else {
            val previous=stack.removeAt(stack.lastIndex)
            message="";query=previous.second;display(previous.first)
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
    if(config) ModelSettings(model) {config=false}
    zoom?.let { image ->
        GlassAlert({zoom=null}, {PillAction({zoom=null}){ScriptText(t("完成","Done"))}}, text={
            CoverImage(image,Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)))
        })
    }
    approval?.let { request ->
        GlassAlert({request.answer.complete(false)},
            confirmButton={ PillAction({request.answer.complete(true)}) { ScriptText(t("确认","Confirm")) }},
            dismissButton={ TextButton({request.answer.complete(false)}) { ScriptText(stringResource(R.string.cancel)) }},
            title={ ScriptText(request.title) },
            text={
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    ScriptText(t.title(m),style=MaterialTheme.typography.caption)
                    request.picture?.let { bytes ->
                        val image=remember(bytes) {decodeIcon(bytes,512)}
                        CoverImage(image,Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)))
                    }
                    ScriptText(request.body)
                }
            })
    }
    TopLine(page.str("title").take(90).ifBlank {t.title(m)},::pop) {
        if ("ai" in m.permissions) GlyphButton(Glyph.Controls,t("模型设置","Model settings"),{config=true})
        if(downloads!=null && "download" in m.capabilities) GlyphButton(Glyph.DownloadManager,stringResource(R.string.download_manager),downloads)
        GlyphButton(if(working) Glyph.Close else Glyph.Reload,t("停止或刷新","Stop or refresh"), {
            if(working) job?.cancel() else {stack.clear();run(initialMethod,initialData,true)}
        })
    }
    if(working) LinearProgressIndicator(Modifier.fillMaxWidth())
    if(message.isNotBlank()) ScriptText(message,Modifier.padding(horizontal=18.dp,vertical=8.dp).testTag("plugin-message"),
        style=MaterialTheme.typography.body2)
    TrackedColumn(state=list,contentPadding=PaddingValues(14.dp,10.dp,14.dp,bottom+18.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp),modifier=Modifier.testTag((if(!working && page.isNotEmpty()) "plugin-ready-" else "plugin-page-")+m.id)) {
        if (pendingProvider != null) item {
            var reviewing by remember(pendingProvider) { mutableStateOf(false) }
            if (reviewing) ImportPanel(model,{reviewing=false},pendingProvider)
            PillAction({reviewing=true},Modifier.testTag("batch-review-ai"),enabled=!working) {
                ScriptText(t("授权 AI 曲库工具访问曲库和模型","Review library and model access for AI library"))
            }
        }
        if ("query" in page) item {
            Row(verticalAlignment=Alignment.CenterVertically) {
                OutlinedTextField(query,{query=it.take(4096)},Modifier.weight(1f).testTag("plugin-search"),
                    singleLine=true,label={ScriptText(page.str("query"))},
                    keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
                    keyboardActions=KeyboardActions(onSearch={run("search")}),
                    trailingIcon={if(query.isNotBlank()) GlyphButton(Glyph.Close,t("清空","Clear"),{query="";stack.clear();run("home",first=true)})})
                GlyphButton(Glyph.Search,t("搜索","Search"),{run("search")},Modifier.testTag("plugin-submit"))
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
        if(page.array("actions").isNotEmpty()) item { PluginActions(page,!working,::trigger) }
        if(page.array("rows").any { it is JsonObject && it.containsKey("selectable") }) item {
            val ids=page.array("rows").filterIsInstance<JsonObject>().map { it.str("selectable") }.filter(String::isNotEmpty).toSet()
            TextButton({selected=if(selected.containsAll(ids)) selected-ids else (selected+ids).take(500).toSet()}) {
                ScriptText(t("全选本页","Select page")+" · "+selected.size)
            }
        }
        itemsIndexed(page.array("rows").filterIsInstance<JsonObject>().take(1000)) { index,row ->
            val choice=row.str("selectable")
            val enabled=!working && (row.str("method").isNotBlank() || choice.isNotBlank())
            val click:()->Unit = {
                if(choice.isNotBlank()) selected=if(choice in selected) selected-choice else (selected+choice).take(500).toSet()
                else trigger(row)
            }
            Column(Modifier.fillMaxWidth().glassCard().then(if(enabled) Modifier.clickable(onClick=click) else Modifier)
                .padding(horizontal=14.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    ScriptText((index+1).toString().padStart(2,'0'),color=supportingColor(),style=MaterialTheme.typography.caption)
                    if (choice.isNotBlank()) Checkbox(choice in selected,null)
                    val url=row.str("image")
                    if(url.isNotBlank()) {
                        val image by produceState<Bitmap?>(null,url,plugin.digest) {
                            value=withContext(Dispatchers.IO) { runCatching {
                                if(url.startsWith("https://")) decodeIcon(host.image(plugin,url),512)
                                else if(url.startsWith("track:") && "statistics" in plugin.permissions)
                                    model.library.track(url.removePrefix("track:"))?.let { model.covers.load(it,128) }
                                else null
                            }.getOrNull() }
                        }
                        CoverImage(image,Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).clickable {zoom=image})
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        ScriptText(row.str("title"),style=MaterialTheme.typography.subtitle1)
                        if(row.str("subtitle").isNotBlank()) ScriptText(row.str("subtitle"),style=MaterialTheme.typography.body2,color=supportingColor())
                    }
                    if(row.str("method").isNotBlank()) GlyphIcon(Glyph.Forward,size=16.dp)
                }
                row.str("bar").toFloatOrNull()?.takeIf(Float::isFinite)?.let {
                    LinearProgressIndicator(it.coerceIn(0f,1f),Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)))
                }
                if(row.array("actions").isNotEmpty()) PluginActions(row,!working,::trigger)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginActions(group:JsonObject, enabled:Boolean, trigger:(JsonObject)->Unit) {
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        group.array("actions").filterIsInstance<JsonObject>().take(40).forEach { action ->
            PillAction({trigger(action)},enabled=enabled) { ScriptText(action.str("title")) }
        }
    }
}
