package app.semplice.player.design

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.script.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun Labels.pluginIssues(plugin: InstalledPlugin, installed: Map<String, InstalledPlugin>, store: PackageStore) = buildList {
    val m = plugin.manifest
    if (!plugin.signed) add(invoke("未签名，仅向信任的来源授权","Unsigned. Review access for this source"))
    if (!plugin.enabled) add(invoke("已停用","Disabled"))
    if (plugin.pendingReview) add(invoke("待确认权限","Access review needed"))
    else {
        val missing = m.homePermissions() - plugin.permissions
        if (missing.isNotEmpty()) add(invoke("打开首页还需要 · ","Home requires · ") + missing.joinToString { grant(it) })
    }
    val dependencies = m.missingDependencies(installed) { store.allowed(it.manifest.id, it.digest) }
    if (dependencies.isNotEmpty()) add(invoke("请安装、授权或启用 · ", "Install, review or enable · ") +
        dependencies.entries.joinToString { it.key + " " + it.value })
    plugin.lastError?.let { add(if (it == "recovered") invoke("已恢复上个可用版本，请核对后启用","Recovered an earlier version. Review it before enabling.")
        else invoke("上次运行失败 · ","Last error · ") + it) }
}

@Composable
internal fun UpdateChannels(model: MainViewModel, plugins: List<InstalledPlugin>, playerUpdate: () -> Unit) {
    val t = labels()
    val installed = plugins.count { it.isBundled }
    val total = BUNDLED_RELEASES.size
    Column(Modifier.fillMaxWidth().glassCard().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        ScriptText(t("内置插件  $installed / $total", "Built-in  $installed / $total"),
            style = MaterialTheme.typography.subtitle1)
        ScriptText(t("随播放器更新，保留配置和权限。新增权限会再次询问，卸载的插件可以在这里恢复。",
            "Built-ins update with the player. Settings and grants stay in place. Review any new access or restore removed plugins here."),
            style = MaterialTheme.typography.body2)
        PillAction(playerUpdate, Modifier.testTag("plugin-player-update")) {
            GlyphIcon(Glyph.Update)
            Spacer(Modifier.width(8.dp))
            ScriptText(t("检查播放器更新","Check player updates"))
        }
        if (installed < total) SmallAction({ model.pluginImport.show(ImportStep.RESTORE) }) {
            ScriptText(t("恢复内置插件","Restore built-ins"))
        }
        ScriptText(t("外部插件", "External plugins"), style = MaterialTheme.typography.subtitle1)
        ScriptText(t("在浏览器登录并下载 ZIP，可一次选择多个文件比对版本。发布页快捷入口仅保存在本机。",
            "Sign in and download ZIPs in a browser. Select one or more files to compare versions. Release shortcuts stay on this device."),
            style = MaterialTheme.typography.body2)
        PillAction({ model.pluginImport.show() }, Modifier.testTag("plugin-compare"), primary = true) {
            ScriptText(t("选择插件包比对版本","Compare plugin packages"))
        }
    }
}

@Composable
internal fun PluginChannel(model: MainViewModel, plugin: InstalledPlugin) {
    val t = labels()
    val context = LocalContext.current
    val m = plugin.manifest
    if (plugin.isBundled) {
        val bundled = BUNDLED_RELEASES.getValue(m.id).version
        val message = when (comparePluginVersions(m.version, bundled)) {
            0 -> t("与播放器内置版本一致","Matches this player")
            in Int.MIN_VALUE..-1 -> t("已保留所选版本 · 内置 v$bundled","Kept selected version · bundled v$bundled")
            else -> t("高于内置版本 v$bundled","Newer than bundled v$bundled")
        }
        ScriptText(message, style = MaterialTheme.typography.body2)
    } else {
        var editing by remember(plugin.digest) { mutableStateOf(false) }
        if (editing) ReleasePageEditor(model.scripts.store, plugin) { editing = false }
        plugin.releasePage?.let { page ->
            PillAction({
                try {
                    val url = requireNotNull(releasePage(page))
                    context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (_: Exception) { model.showMessage(R.string.action_failed) }
            }, Modifier.testTag("release-open-${m.id}")) {
                GlyphIcon(Glyph.External, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                ScriptText(t("打开发布页","Open release page"))
            }
            ScriptText(page, style = MaterialTheme.typography.caption, color = supportingColor())
        }
        SmallAction({ editing = true }, Modifier.testTag("release-edit-${m.id}")) {
            ScriptText(if (plugin.releasePage == null) t("保存发布页","Save release page")
                else t("编辑或移除发布页","Edit or remove shortcut"))
        }
    }
}

@Composable
private fun ReleasePageEditor(store: PackageStore, plugin: InstalledPlugin, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val t = labels()
    var raw by remember { mutableStateOf(plugin.releasePage.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    val save = { value: String ->
        if (!busy) {
            busy = true
            scope.launch {
                try {
                    store.setReleasePage(plugin.manifest.id, plugin.digest, value)
                    dismiss()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    issue = if (e.message == "https" || e.message == "github")
                        t("请输入公开域名的 HTTPS 网页地址，去掉登录信息、参数和片段。",
                            "Use an HTTPS website with a public domain, without credentials, query or fragment.")
                    else t.error(e)
                } finally { busy = false }
            }
        }
    }
    GlassAlert({ if (!busy) dismiss() }, title = { ScriptText(t.title(plugin.manifest)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ScriptText(t("只保存网址。GitHub 仓库地址会转到发布页，请在浏览器登录。",
                "Saves the URL only. GitHub repositories open their releases. Sign in through your browser."))
            OutlinedTextField(raw, { raw = it.take(2049); issue = null }, Modifier.fillMaxWidth().testTag("release-url"),
                enabled = !busy, singleLine = true, label = { ScriptText(t("HTTPS 发布页","HTTPS release page")) })
            issue?.let { ScriptText(it, color = MaterialTheme.colors.error) }
            if (plugin.releasePage != null) SmallAction({ save("") }, enabled = !busy) {
                ScriptText(t("移除快捷入口","Remove shortcut"))
            }
        }
    }, confirmButton = {
        PillAction({ save(raw) }, enabled = raw.isNotBlank() && !busy) { ScriptText(stringResource(R.string.save)) }
    }, dismissButton = {
        SmallAction(dismiss, enabled = !busy) { ScriptText(stringResource(R.string.cancel)) }
    })
}
