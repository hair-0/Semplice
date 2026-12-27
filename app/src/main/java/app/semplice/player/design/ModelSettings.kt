package app.semplice.player.design

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.*
import kotlinx.coroutines.*

/** Model credentials are collected by the player. A script receives only the result of an approved call. */
@Composable
internal fun ModelSettings(model: MainViewModel, close:()->Unit) {
    val t=labels()
    val profiles=model.aiTools.profiles
    val scope=rememberCoroutineScope()
    var speech by remember { mutableStateOf(false) }
    var vendor by remember { mutableStateOf<AiVendor?>(null) }
    var service by remember { mutableStateOf<SpeechService?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var endpoint by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(speech,service,vendor) {
        ready=false;token="";error=false
        try {
            if(speech) {
                val info=profiles.audioInfo(service)
                service=info.service;endpoint=info.endpoint;name=info.model;saved=info.saved
            } else {
                val info=vendor?.let { profiles.info(it) } ?: profiles.activeInfo()
                vendor=info.vendor;endpoint=info.base;name=info.model;saved=info.configured
            }
            ready=true
        } catch(e:CancellationException) { throw e } catch(_:Exception) {error=true}
    }
    GlassAlert(close,title={ScriptText(t("模型设置","Model settings"))},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Row {
                listOf(t("文本模型","Text"),t("音频听写","Speech")).forEachIndexed { i,label ->
                    TextButton({expanded=false;speech=i==1}) {
                        ScriptText((if(speech==(i==1)) "✓  " else "")+label)
                    }
                }
            }
            FoldPill((if(speech) service?.title else vendor?.label).orEmpty(),expanded,{expanded=!expanded},Modifier.fillMaxWidth())
            if(expanded) {
                if(speech) SpeechService.entries.forEach { entry ->
                    TextButton({service=entry;expanded=false}){ ScriptText(entry.title) }
                } else AiVendor.entries.forEach { entry ->
                    TextButton({vendor=entry;expanded=false}) {ScriptText(entry.label)}
                }
            }
            OutlinedTextField(endpoint,{endpoint=it},Modifier.fillMaxWidth(),label={ScriptText("HTTPS")},enabled=ready,singleLine=true)
            OutlinedTextField(name,{name=it},Modifier.fillMaxWidth(),label={ScriptText(t("模型名称","Model"))},enabled=ready,singleLine=true)
            OutlinedTextField(token,{token=it},Modifier.fillMaxWidth(),label={ScriptText(if(saved) t("留空保留密钥","Leave blank to keep key") else "API Key")},
                visualTransformation=PasswordVisualTransformation(),enabled=ready,singleLine=true)
            ScriptText(t("密钥加密保存在本机。切换接口地址后需要重新输入。","Keys stay encrypted on this device. Enter a key again after changing the endpoint."),style=MaterialTheme.typography.caption)
            if(saved) SmallAction({scope.launch {
                if(speech) profiles.clearAudio(requireNotNull(service)) else profiles.clear(requireNotNull(vendor))
                token="";saved=false
            }}) { ScriptText(t("移除已存密钥","Remove saved key"),color=MaterialTheme.colors.error) }
            if(error) ScriptText(t("请核对接口、模型和密钥","Check the endpoint, model and key"),color=MaterialTheme.colors.error)
        }
    },confirmButton={
        PillAction({scope.launch {
            ready=false
            try {
                if(speech) profiles.saveAudio(profiles.draftAudio(requireNotNull(service),endpoint,name,token))
                else profiles.save(profiles.draft(requireNotNull(vendor),endpoint,name,token))
                profiles.setEnabled(true)
                close()
            } catch(e:CancellationException) { throw e } catch(_:Exception) { error=true;ready=true }
        }},enabled=ready) {ScriptText(stringResource(R.string.save))}
    },dismissButton={ SmallAction(close){ScriptText(stringResource(R.string.cancel))} })
}
