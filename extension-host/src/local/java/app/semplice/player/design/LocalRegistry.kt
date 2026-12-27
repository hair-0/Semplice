package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.ExtensionHost
import app.semplice.player.MainViewModel
import app.semplice.player.ai.AiTask
import app.semplice.player.data.DiscoverModule
import app.semplice.player.library.*
import app.semplice.player.plugins.*
import app.semplice.player.script.*
import kotlinx.serialization.json.*

// Compatibility keys for previously saved navigation, media queues and playback actions.
// Discover itself uses manifest IDs and accepts new IDs without changing this table.
internal val DiscoverModule.pluginId get() = when(this) {
    DiscoverModule.AI -> "ai-library"
    DiscoverModule.LYRICS -> "online-lyrics"
    DiscoverModule.INFO -> "music-database"
    DiscoverModule.STATS -> "listening-statistics"
    DiscoverModule.AI_STATS -> "ai-statistics"
    DiscoverModule.BATCH -> "batch-workspace"
    else -> name.lowercase()
}

internal val installedExtensions:Map<DiscoverModule,ExtensionEntry> get() {
    val packages=ScriptRegistry.packages.value
    return registerExtensions(DiscoverModule.entries.mapNotNull { id ->
        val p=packages.firstOrNull { it.manifest.id==id.pluginId && it.enabled } ?: return@mapNotNull null
        val capabilities=p.manifest.capabilities.mapNotNull { raw ->
            Capability.entries.find { it.name.equals(raw,true) }
        }.toSet()
        if(capabilities.isEmpty()) return@mapNotNull null
        val media=when(id) {
            DiscoverModule.BILIBILI -> MediaSource(p.manifest.id,::bilibiliPage,comments={ host,url,close ->
                ToolWindow(host,id.pluginId,null,close,method="comments",data=buildJsonObject {
                    put("url",url);put("sourceId",url.substringAfter("/video/").substringBefore('?').substringBefore('/'))
                })
            })
            DiscoverModule.YOUTUBE -> MediaSource(p.manifest.id,{ key,_-> youtubePage(key) })
            else -> null
        }
        ExtensionEntry(id,p.manifest.version,capabilities,mediaSource=media) { host,nav ->
            PluginPage(p,host as MainViewModel,nav.bottom,nav.back,nav.downloads,nav.now.song?.id)
        }
    })
}

private fun directory(kind:String,title:String,artist:String) = buildJsonObject {
    val type=kind.lowercase()
    putJsonObject("item") {
        put("kind",type);put("name",title);put("artist",artist)
        put("key",Json.encodeToString(listOf(type,title,artist)))
    }
}

@Composable
internal fun ToolWindow(host:ExtensionHost,id:String,trackId:String?,close:()->Unit,
    method:String="home",task:String="",selected:Set<String> = emptySet(),data:JsonObject=buildJsonObject {}) {
    val model=host as MainViewModel
    val plugins by model.scripts.store.installed.collectAsStateWithLifecycle()
    val plugin=plugins.firstOrNull { it.manifest.id==id && it.enabled }
    if(plugin==null) { LaunchedEffect(Unit){close()};return }
    GlassAlert(onDismissRequest=close,confirmButton={},text={
        Column(Modifier.fillMaxWidth().heightIn(max=530.dp)) {
            PluginPage(plugin,model,8.dp,close,initialId=trackId,initialMethod=method,task=task,initialSelection=selected,initialData=data)
        }
    })
}

internal val extensionPanels = object:ExtensionPanels {
    @Composable override fun DirectLyricsDialog(model:ExtensionHost,id:String,title:String,artist:String,duration:Long,dismiss:()->Unit) {
        ToolWindow(model,"online-lyrics",id,dismiss,"lookupPage",data=buildJsonObject {
            putJsonObject("track") { put("id",id);put("title",title);put("artist",artist);put("durationMs",duration) }
        })
    }
    @Composable override fun AiBatchDialog(model:ExtensionHost,ids:Set<String>,initialTask:AiTask,fixedTask:Boolean,onClose:()->Unit) {
        val batch = ids.size>1 && ScriptRegistry.active("batch-workspace","library")
        val task=if(initialTask==AiTask.LYRICS) "search" else initialTask.name.lowercase()
        ToolWindow(model,if(batch) "batch-workspace" else "ai-library",ids.firstOrNull(),onClose,
            method=if(fixedTask && ids.size==1) "prepare" else "home",task=task,selected=ids)
    }
    @Composable override fun ExploreLyricTool(model:ExtensionHost,track:Track,initial:LibraryTask,formatOnly:Boolean,dismiss:()->Unit) {
        ToolWindow(model,"ai-library",track.id,dismiss,"prepare",if(formatOnly) "format" else initial.name.lowercase())
    }
    @Composable override fun PortraitDialog(model:ExtensionHost,group:LibraryGroup,close:()->Unit) {
        ToolWindow(model,"music-database",null,close,"lookupForm",data=directory("artist",group.name,""))
    }
    @Composable override fun InfoDetailScene(model:ExtensionHost,route:InfoRoute) {
        val routes=LocalInfoRoutes.current
        ExtensionInfo(model as MainViewModel,route) { routes.back() }
    }
    @Composable override fun AiSettingsScene(model:ExtensionHost,bottom:Dp) {
        var visible by remember { mutableStateOf(true) }
        if(visible) ModelSettings(model as MainViewModel) {visible=false}
        PillAction({visible=true}) {ScriptText(labels()("模型设置","Model settings"))}
    }
}

@Composable
private fun ExtensionInfo(model:MainViewModel,route:InfoRoute,close:()->Unit) {
    val plugins by model.scripts.store.installed.collectAsStateWithLifecycle()
    val p=plugins.firstOrNull { it.enabled && it.manifest.id=="music-database" }
    if(p==null) { BackOnly(close);return }
    PluginPage(p,model,20.dp,close,initialMethod="localEntry",initialData=directory(route.kind,route.title,route.artist))
}
