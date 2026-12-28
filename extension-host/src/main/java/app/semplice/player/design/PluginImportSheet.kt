package app.semplice.player.design

import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.script.*

private fun Labels.importIssue(code: String) = when (code) {
    "limit" -> invoke("一次最多选择 12 个插件，请分批导入。","Choose up to 12 plugins at once.")
    "memory" -> invoke("本批预览达到 16 MiB，请单独导入此文件。","Batch preview reached 16 MiB. Import this file separately.")
    "duplicate" -> invoke("本批次已有这个文件。","Already in this selection.")
    "count" -> invoke("最多可安装 128 个插件。请先移除不再使用的插件。","Remove an unused plugin to stay within the 128 plugin limit.")
    "install" -> invoke("安装未完成，请检查本机存储空间后重试。","Installation failed. Check device storage and try again.")
    "interrupted" -> invoke("插件检查中断，请重试或关闭。","The plugin check was interrupted. Retry or close this window.")
    "slow_file" -> invoke("读取超时。请先将文件下载到手机，再单独选择它。","Reading timed out. Download the file to your phone, then select it separately.")
    "uri" -> invoke("无法读取文件，请将 ZIP 保存到手机后重新选择。", "Cannot read this file. Save it on your phone and select it again.")
    "https" -> invoke("请使用 HTTPS 链接，不要粘贴账号、密码或访问令牌。","Use an HTTPS link without credentials or tokens.")
    "github", "webpage" -> invoke("这是网页。请在浏览器登录后下载单个插件 ZIP，再用 Semplice 打开或分享。","Open the page in a browser, sign in and download one plugin ZIP. Open or share it with Semplice.")
    "access" -> invoke("链接需要登录、已失效或文件不存在。请在浏览器中重新下载。","Sign-in may be required or the link has expired. Download the file in your browser.")
    "source_zip" -> invoke("这个 ZIP 里没有插件清单。请从发布页下载单个插件包，跳过 Source code。","No plugin manifest. Download one plugin ZIP from the release assets. Skip Source code.")
    "size" -> invoke("文件为空或过大。ZIP 上限 8 MiB，JS 上限 4 MiB。","Empty or oversized file. ZIP limit 8 MiB, JS limit 4 MiB.")
    "address", "domain", "network" -> invoke("无法连接下载地址。请检查网络或代理，也可在浏览器下载后从手机安装。","Check the network or proxy. You can also download in a browser and choose the file.")
    "signature" -> invoke("签名无效或插件标识受保护。请重新获取原始签名包。","Invalid signature or reserved ID. Get the original signed package.")
    "version" -> invoke("已安装更高版本。如需回退，请使用插件管理。","A newer version is installed. Use plugin settings to roll back.")
    "conflict" -> invoke("版本号相同但内容不同。请获取版本号更高的安装包。","Same version, different contents. Get a newer package.")
    "retired" -> invoke("此插件已停用，无法重新安装。旧版可在插件管理中卸载。",
        "This plugin is retired. Remove an existing copy in plugin management.")
    "api" -> invoke("插件需要其他版本的播放器，请检查兼容性。","This plugin requires another player version.")
    "changed", "installed" -> invoke("安装状态已变化，请重新选择文件。","The installation changed. Choose the file again.")
    "header" -> invoke("请选择 Semplice 插件 ZIP，或带清单的 JS 文件。","Choose a Semplice plugin ZIP or JS with a manifest.")
    "browser" -> invoke("无法打开浏览器，请自行打开发布页。","Open the release page in your browser.")
    "picker" -> invoke("找不到文件选择器，请从文件管理器分享 ZIP 给 Semplice。","No file picker. Share a plugin ZIP from your file manager.")
    else -> invoke("插件文件损坏或格式不兼容。请重新下载，无需解压。","The package is damaged or incompatible. Download it again and keep it zipped.")
}

@Composable
private fun ImportChoice(icon: Glyph, title: String, detail: String, tag: String, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag(tag).clickable(onClick = action).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(46.dp), contentAlignment = Alignment.Center) { GlyphIcon(icon) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ScriptText(title, style = MaterialTheme.typography.subtitle1)
            ScriptText(detail, color = supportingColor(), style = MaterialTheme.typography.caption)
        }
        GlyphIcon(Glyph.Forward, size = 16.dp)
    }
}

@Composable
internal fun PluginImportSheet(model: MainViewModel, open: (String) -> Unit, manage: () -> Unit) {
    val controller = model.pluginImport
    val state by controller.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) controller.receive(files)
    }
    val s = state ?: return
    val t = labels()
    val context = LocalContext.current
    val installed by model.scripts.store.installed.collectAsStateWithLifecycle()
    // Keep the batch position across individual reviews, including the install progress pane.
    val batchScroll = key(s.queue.isNotEmpty()) { rememberScrollState() }
    val batch = remember(s.queue, installed) { ImportBatch(s.queue, installed) }
    val pkg = s.preview
    val old = installed.firstOrNull { it.manifest.id == pkg?.manifest?.id }
    val saving = s.busy && s.step == ImportStep.REVIEW
    val incoming by controller.incoming.collectAsStateWithLifecycle()
    fun choose(all: Boolean) {
        val types = if (all) arrayOf("*/*") else (PLUGIN_FILE_TYPES + setOf("text/plain", "application/octet-stream")).toTypedArray()
        runCatching { picker.launch(types) }.onFailure { controller.fail("picker") }
    }
    fun back() = controller.back()
    val title = when (s.step) {
        ImportStep.CHOOSE -> t("添加插件", "Add a plugin")
        ImportStep.LINK -> t("从链接安装", "Install from a link")
        ImportStep.RESTORE -> t("恢复内置插件", "Restore built-in plugins")
        ImportStep.BATCH -> if (s.busy || batch.pending > 0) t("检查所选插件", "Review selected plugins")
            else t("导入结果", "Import results")
        ImportStep.HELP -> t("如何安装插件", "How to install")
        ImportStep.REVIEW -> if (old == null) t("确认安装", "Review installation") else t("确认更新", "Review update")
        ImportStep.COMPLETE -> if (s.duplicate) t("已安装此版本", "Already installed") else t("安装完成", "Installed")
    }
    Dialog(onDismissRequest = ::back,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(10.dp), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null, !saving) { controller.close() })
            Surface(Modifier.widthIn(max = 540.dp).fillMaxWidth().heightIn(min = 130.dp)
                .testTag("plugin-import-sheet"), shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colors.surface, elevation = 10.dp) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (s.step !in setOf(ImportStep.CHOOSE, ImportStep.COMPLETE, ImportStep.BATCH))
                            GlyphButton(Glyph.Back, t("返回","Back"), ::back, enabled = !saving)
                        ScriptText(title, Modifier.weight(1f), style = MaterialTheme.typography.h6)
                        GlyphButton(Glyph.Close, t("关闭","Close"), controller::close, Modifier.testTag("import-close"), enabled = !saving)
                    }
                    if (s.busy) {
                        val file = s.checking
                        if (file != null) {
                            LinearProgressIndicator((file.number - 1).toFloat() / file.total, Modifier.fillMaxWidth())
                            ScriptText(t("正在检查文件 ", "Checking file ") + file.number + " / " + file.total)
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            ScriptText(if (saving) t("正在安装…","Installing…") else t("正在读取并检查插件…","Checking the package…"))
                        }
                    } else key(s.step, pkg?.digest) {
                        val scroll = if (s.step == ImportStep.BATCH) batchScroll else rememberScrollState()
                        Column(Modifier.weight(1f, fill = false).verticalScroll(scroll),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            s.issue?.let { ScriptText(t.importIssue(it),
                                color = if (it == "github") supportingColor() else MaterialTheme.colors.error,
                                modifier = Modifier.testTag("import-issue")) }
                            when (s.step) {
                                ImportStep.CHOOSE -> {
                                    ImportChoice(Glyph.Folder, t("从手机安装","Choose files"),
                                        t("可多选 ZIP 或 JS，最多 12 个，无需解压","Choose up to 12 ZIP or JS files. Keep ZIPs intact."), "import-file") { choose(false) }
                                    ImportChoice(Glyph.External, t("从链接安装","Install from a link"),
                                        t("粘贴 HTTPS 直链或 GitHub 仓库地址","HTTPS download or GitHub repository"), "import-link") { controller.show(ImportStep.LINK) }
                                    ImportChoice(Glyph.Restore, t("恢复内置插件","Restore built-ins"),
                                        t("重新安装已卸载的内置插件","Reinstall a removed plugin offline"), "import-restore") { controller.show(ImportStep.RESTORE) }
                                    ImportChoice(Glyph.Help, t("安装帮助","Installation help"),
                                        t("私有仓库、文件格式和签名","Private repositories, file types and signatures"), "import-help") { controller.show(ImportStep.HELP) }
                                    SmallAction({ choose(true) }) { ScriptText(t("找不到文件？显示所有文件","Missing a file? Show all files")) }
                                }
                                ImportStep.BATCH -> BatchImportList(batch, controller::inspect)
                                ImportStep.HELP -> {
                                    ScriptText(t("1. 在手机浏览器打开插件发布页。私有仓库需要先登录有权限的 GitHub 账号。","1. Open the release in your browser. Sign in to an authorized GitHub account for private repositories."))
                                    ScriptText(t("2. 点开 Assets，下载所需插件的 ZIP。跳过 Source code，保留 ZIP 原样。","2. Under Assets, download the individual ZIP. Skip Source code. Keep the ZIP intact."))
                                    ScriptText(t("3. 用 Semplice 打开或分享文件，核对签名、版本与权限后安装。","3. Open or share the file with Semplice. Review its signature, version and access before installing."))
                                    PillAction({ choose(false) }) { ScriptText(t("选择本地文件","Choose a file")) }
                                }
                                ImportStep.LINK -> {
                                    OutlinedTextField(s.url, controller::link, Modifier.fillMaxWidth().testTag("plugin-url"),
                                        label = { ScriptText(t("HTTPS 链接","HTTPS link")) }, singleLine = true)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PillAction({
                                            val value = runCatching { context.getSystemService(ClipboardManager::class.java)
                                                ?.primaryClip?.getItemAt(0)?.text?.toString() }.getOrNull()
                                            if (value.isNullOrBlank()) controller.fail("https") else controller.link(value)
                                        }) { ScriptText(t("粘贴","Paste")) }
                                        PillAction(controller::fetch, Modifier.testTag("plugin-fetch"), s.url.isNotBlank(), primary = true) {
                                            ScriptText(t("继续","Continue"))
                                        }
                                    }
                                    ScriptText(t("公开直链可直接读取。私有仓库请用浏览器登录下载，切勿填写令牌。",
                                        "Public links work directly. For private downloads, sign in through your browser. Never enter a token."),
                                        style = MaterialTheme.typography.body2)
                                    s.browser?.let { url ->
                                        PillAction({ runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                                        }.onFailure { controller.fail("browser") } }, Modifier.testTag("import-browser")) {
                                            ScriptText(t("在浏览器中下载","Download in browser"))
                                        }
                                    }
                                    if (s.issue != null) PillAction({ choose(false) }) { ScriptText(t("选择已下载的文件","Choose downloaded file")) }
                                }
                                ImportStep.RESTORE -> {
                                    val missing = BUNDLED_PLUGIN_IDS - installed.map { it.manifest.id }.toSet()
                                    if (missing.isEmpty()) ScriptText(t("内置插件均已安装。","All built-ins are installed."))
                                    for (id in missing) {
                                        val name = when (id) {
                                            "ai-library" -> t("AI 曲库工具","AI library")
                                            "batch-workspace" -> t("批量操作台","Batch workspace")
                                            "ai-statistics" -> t("AI 统计","AI statistics")
                                            "library-health" -> t("曲库健康检查","Library health")
                                            else -> t("听歌统计","Listening statistics")
                                        }
                                        ImportChoice(Glyph.Restore, name, "v" + BUNDLED_RELEASES.getValue(id).version, "restore-$id") {
                                            controller.restore(id)
                                        }
                                    }
                                }
                                ImportStep.REVIEW -> if (pkg != null) {
                                    val m = pkg.manifest
                                    ScriptText(t.title(m), style = MaterialTheme.typography.h6)
                                    ScriptText(m.author + "   ·   " + (old?.let { it.manifest.version + " → " } ?: "") + m.version)
                                    val missing = m.dependencies.filter { (id, version) ->
                                        installed.none { it.manifest.id == id && it.readyToRun && pluginVersionMatches(it.manifest.version, version) }
                                    }
                                    if (missing.isNotEmpty()) ScriptText(t("需要先安装或启用 · ","Install or enable · ") +
                                        missing.keys.joinToString(), color = MaterialTheme.colors.error)
                                    if (old != null && !old.manifest.domains.containsAll(m.domains))
                                        ScriptText(t("访问范围有变化，请重新核对网络权限。","Review changed network access."))
                                    PluginGrantDetails(m, pkg.signed, pkg.digest, s.grants, s.busy, controller::selectGrants)
                                }
                                ImportStep.COMPLETE -> if (pkg != null) {
                                    ScriptText(t.title(pkg.manifest) + "  ·  v" + pkg.manifest.version, style = MaterialTheme.typography.subtitle1)
                                    if (old?.enabled == false) ScriptText(t("插件已停用，可在插件管理中启用。","Enable this plugin in settings to open it."))
                                }
                            }
                        }
                        if (s.step == ImportStep.BATCH)
                            PillAction(controller::close, Modifier.fillMaxWidth().testTag("import-done"), primary = true) {
                                ScriptText(if (batch.pending == 0) t("完成", "Done")
                                    else t("完成，跳过剩余 ${batch.pending} 项", "Done and skip the remaining ${batch.pending}"))
                            }
                        if (s.step == ImportStep.REVIEW)
                            PillAction(controller::confirm, Modifier.fillMaxWidth().testTag("plugin-confirm"), primary = true) {
                                ScriptText(if (old == null) t("确认安装","Install") else t("确认更新","Update"))
                            }
                        if (s.step == ImportStep.COMPLETE) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillAction({ controller.close(); manage() }) { ScriptText(t("插件管理","Manage")) }
                            if (old?.enabled == true && (old.pendingReview || model.scripts.store.allowed(old.manifest.id, old.digest)))
                                PillAction({ controller.close(); open(old.manifest.id) }, Modifier.testTag("import-open"), primary = true) {
                                ScriptText(t("立即使用","Open"))
                            }
                        }
                    }
                }
            }
        }
    }
    if (!saving) incoming?.let { offer ->
        val count = offer.files.size
        val problem = when {
            count == 0 -> "uri"
            count > MAX_IMPORT_FILES -> "limit"
            else -> null
        }
        val keep = { controller.resolve(offer, false) }
        GlassAlert(keep, title = { ScriptText(t("收到新的插件文件", "New plugin files")) }, text = {
            ScriptText(if (problem != null) t.importIssue(problem) else t(
                "切换到新收到的 $count 个文件？未安装的选择会清空，已安装的插件不受影响。",
                "Review the new selection ($count)? This clears pending choices and keeps installed plugins."))
        }, confirmButton = {
            if (problem == null) PillAction({ controller.resolve(offer, true) }, Modifier.testTag("import-switch")) {
                ScriptText(t("检查新文件", "Check new files"))
            }
        }, dismissButton = {
            SmallAction(keep, Modifier.testTag("import-keep")) { ScriptText(t("继续当前导入", "Keep current import")) }
        })
    }
}

@Composable
private fun BatchImportList(batch: ImportBatch, review: (Int) -> Unit) {
    val t = labels()
    ScriptText(t("待确认 ${batch.pending}  ·  已安装 ${batch.completed}  ·  已跳过 ${batch.skipped}",
        "To review ${batch.pending}  ·  Installed ${batch.completed}  ·  Skipped ${batch.skipped}"),
        Modifier.testTag("import-summary"))
    if (batch.pending > 0) ScriptText(t("点选需要的插件，逐个确认权限。", "Select each plugin to review its access."),
        style = MaterialTheme.typography.body2)
    for (row in batch.rows) {
        val item = row.item
        val m = item.manifest
        val old = row.old
        val problem = row.problem
        val available = row.available
        val version = if (old != null && !item.installed && problem != "installed")
            "${old.manifest.version} → ${m?.version.orEmpty()}" else m?.version.orEmpty()
        val message = when {
            item.installed -> t("安装完成","Installed")
            problem == "installed" -> t("已是此版本","Already installed")
            problem != null -> t.importIssue(problem)
            old != null -> t("核对更新","Review update")
            else -> t("核对安装","Review installation")
        }
        Column(Modifier.fillMaxWidth().testTag("import-item-${item.number}")
            .then(if (available) Modifier.clickable { review(item.number) } else Modifier)
            .padding(vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScriptText("${item.number}. " + (m?.let { t.title(it) } ?: t("无法读取的文件","Unreadable file")),
                    Modifier.weight(1f), style = MaterialTheme.typography.subtitle1)
                if (available) GlyphIcon(Glyph.Forward, size = 16.dp)
            }
            if (item.fileName.isNotBlank()) ScriptText(item.fileName, style = MaterialTheme.typography.caption,
                color = supportingColor())
            if (m != null) ScriptText("${m.id}  ·  $version", style = MaterialTheme.typography.caption)
            ScriptText(message, color = when {
                available -> MaterialTheme.colors.primary
                problem in setOf(null, "installed", "duplicate") -> supportingColor()
                else -> MaterialTheme.colors.error
            }, style = MaterialTheme.typography.body2)
        }
    }
}
