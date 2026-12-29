package app.semplice.player.design

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.UUID

private val pageSaver = Saver<PageEdit, String>(
    save = { Json.encodeToString(PageEdit.serializer(), it) },
    restore = { Json.decodeFromString(PageEdit.serializer(), it) },
)

private enum class EditorSection { BACKGROUND, FONTS, ADVANCED }

@Composable
internal fun PageEditor(model: MainViewModel, settings: AppSettings, page: StylePage,
    initialPack: ThemePack = if (MaterialTheme.colors.isLight) ThemePack.LIGHT else ThemePack.DARK,
    close: () -> Unit) {
    val t = labels()
    val scope = rememberCoroutineScope()
    val images = model.themeImages
    val id = rememberSaveable(page) { UUID.randomUUID().toString() }
    val before = rememberSaveable(page, saver = pageSaver) { settings.snapshot().editPage(page) }
    var edit by rememberSaveable(page, stateSaver = pageSaver) { mutableStateOf(before) }
    var pack by rememberSaveable(page) { mutableStateOf(initialPack) }
    var picking by rememberSaveable { mutableStateOf<ThemePack?>(null) }
    var pending by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var processing by remember { mutableStateOf(submitted) }
    val busy = processing || pending != null
    var lightInput by rememberSaveable { mutableStateOf<String?>(null) }
    var darkInput by rememberSaveable { mutableStateOf<String?>(null) }
    val input = if (pack == ThemePack.LIGHT) lightInput else darkInput
    fun hex(value: String?) {
        if (pack == ThemePack.LIGHT) lightInput = value else darkInput = value
    }
    val invalid = ThemePack.entries.firstOrNull {
        val raw = if (it == ThemePack.LIGHT) lightInput else darkInput
        edit.player[it.name]?.source == BackgroundSource.SOLID && raw != null && parseSolidColor(raw) == null
    }
    val currentPack = if (MaterialTheme.colors.isLight) ThemePack.LIGHT else ThemePack.DARK
    fun applied() {
        if (page == StylePage.PLAYER && edit.player[currentPack.name]?.source == BackgroundSource.COVER &&
            (before == edit || before.player[currentPack.name]?.source != BackgroundSource.COVER)) {
            model.playback.now.value.song?.let { model.covers.invalidate(it.id) }
        }
        close()
    }
    // If a configuration change interrupted the UI after a durable commit, reopen
    // only when the write did not land. The store lock waits out any in-flight copy.
    LaunchedEffect(id) {
        if (submitted) {
            if (images.hasApplied(page, edit)) applied()
            else { submitted = false; processing = false }
        }
    }
    var issue by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    var section by rememberSaveable { mutableStateOf<EditorSection?>(EditorSection.BACKGROUND) }
    var role by rememberSaveable(page) { mutableStateOf(TextRole.ALL) }
    val style = edit.applyTo(settings.snapshot(), page)
    val unified = style.visual.globalWallpaper && page != StylePage.PLAYER && page != StylePage.GLOBAL
    val needsImage = ThemePack.entries.firstOrNull { mode ->
        edit.player[mode.name]?.source == BackgroundSource.CUSTOM && edit.image(mode) == null
    }
    val ready = invalid == null && needsImage == null
    val failure = t("未能完成操作。请检查文件或可用空间，设置变化后请重新打开此页。",
        "Could not finish. Check the file and free space. Reopen this page if settings changed.")
    fun performEdit(action: suspend () -> Unit) {
        if (processing || pending != null) return
        processing = true
        issue = null
        scope.launch {
            try { action() }
            catch (cancel: CancellationException) { throw cancel }
            catch (missing: MissingDraftImage) {
                submitted = false
                val affected = ThemePack.entries.filter { edit.image(it)?.asset == missing.filename }
                pack = affected.firstOrNull() ?: pack
                for (mode in affected) {
                    val original = before.image(mode)?.takeUnless { it.asset == missing.filename }
                    val source = edit.player[mode.name]
                    edit = edit.withImage(mode, original)
                    if (source != null) edit = edit.withSource(mode, source.source, source.color)
                }
                section = EditorSection.BACKGROUND
                issue = t("临时背景已失效。请重新选择文件，其他修改已保留。",
                    "The temporary background expired. Select the file again. Other edits are still here.")
            }
            catch (_: Exception) {
                submitted = false
                issue = failure
            } finally { processing = false }
        }
    }
    fun discard() = performEdit { images.discardDraft(id); close() }
    fun back() {
        if (!busy) {
            if (edit != before || invalid != null) confirm = true else discard()
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && picking != null) pending = uri else picking = null
    }
    // Rotation can interrupt a large copy. Keep both the grant URI and the
    // destination pack until the new draft file is attached to this editor.
    LaunchedEffect(id, pending) {
        val uri = pending ?: return@LaunchedEffect
        val selected = picking ?: pack
        issue = null
        try {
            val image = images.stage(id, uri, edit.image(selected))
            edit = edit.withImage(selected, image)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { issue = failure }
        pending = null
        picking = null
    }
    fun choose(type: String) {
        if (busy || picking != null) return
        picking = pack
        try { picker.launch(arrayOf(type)) }
        catch (_: Exception) {
            picking = null
            issue = t("无法打开文件选择器", "File picker unavailable")
        }
    }
    LaunchedEffect(edit.light?.file, edit.dark?.file, busy) {
        if (!busy) images.pruneDraft(id, edit)
    }
    Dialog(onDismissRequest = ::back,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        DialogDensity {
            val detached = remember { GlassLayers(null, null) }
            CompositionLocalProvider(LocalDraftId provides id, LocalStylePage provides StylePage.GLOBAL,
                LocalPageLayers provides detached, LocalWallpaperLayers provides detached) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colors.background) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().testTag("page-editor-$page"),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        TopLine(if (page == StylePage.PLAYER) t("播放背景与文字", "Player background and text")
                            else stringResource(page.label), ::back)
                        BoxWithConstraints(Modifier.widthIn(max = 660.dp).fillMaxWidth().weight(1f)
                            .padding(horizontal = 16.dp)) {
                            val compact = maxHeight < 380.dp
                            val previewLimit = (maxHeight * .37f).coerceIn(112.dp, 254.dp)
                            val scroll = rememberScrollState()
                            Column(if (compact) Modifier.verticalScroll(scroll) else Modifier.fillMaxSize()) {
                                ThemePackSelector(pack) { if (!busy) pack = it }
                                val selected = edit.image(pack)
                                val manual = !busy && !unified && section == EditorSection.BACKGROUND &&
                                    selected?.fit == WallpaperFit.CUSTOM && selected.kind != BackgroundKind.GRADIENT &&
                                    (page != StylePage.PLAYER || edit.player[pack.name]?.source == BackgroundSource.CUSTOM)
                                Box(Modifier.padding(vertical = 8.dp).heightIn(max = previewLimit)) {
                                    key(pack) { PagePreview(model, page, pack, style, manual) { edit = edit.withImage(pack, it) } }
                                }
                                val controls = if (compact) Modifier else Modifier.weight(1f).verticalScroll(scroll)
                                Column(controls.fillMaxWidth().padding(bottom = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    if (unified) {
                                        ScriptText(t("当前使用统一背景。关闭分页面外观中的统一开关即可编辑此页背景。",
                                            "Unified backgrounds are on. Turn them off in Page appearance to edit this background."),
                                            color = supportingColor())
                                    }
                                    for (part in EditorSection.entries) {
                                        if (part == EditorSection.BACKGROUND && unified) continue
                                        if (part == EditorSection.ADVANCED && (page != StylePage.QUEUE || unified)) continue
                                        val title = when (part) {
                                            EditorSection.BACKGROUND -> t("背景来源与调整", "Background")
                                            EditorSection.FONTS -> t("字体与文字", "Fonts and text")
                                            EditorSection.ADVANCED -> t("高级设置", "Advanced")
                                        }
                                        val summary = when (part) {
                                            EditorSection.BACKGROUND -> pageSourceLabel(style, page, pack)
                                            EditorSection.FONTS -> if (edit.fonts.isEmpty()) stringResource(R.string.use_global)
                                                else t("已自定义", "Customized")
                                            EditorSection.ADVANCED -> stringResource(R.string.queue_opacity)
                                        }
                                        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colors.surface) {
                                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                                                .testTag("page-section-$part")) {
                                                DetailRow(title, summary, section == part) {
                                                    if (!busy) section = if (section == part) null else part
                                                }
                                                if (section == part && !busy) {
                                                    PageHairline()
                                                    when (part) {
                                                        EditorSection.BACKGROUND -> EditBackground(page, pack, edit, ::choose, input, ::hex) { edit = it }
                                                        EditorSection.FONTS -> EditFonts(model, page, edit, style.visual, role, { role = it },
                                                            { edit = it }, ::performEdit)
                                                        EditorSection.ADVANCED -> ValueSlider(stringResource(R.string.queue_opacity),
                                                            edit.queueOpacity ?: 85, 0..100, "%",
                                                            { edit = edit.copy(queueOpacity = it) }, "queue-opacity")
                                                    }
                                                    Spacer(Modifier.height(10.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (busy) androidx.compose.material.LinearProgressIndicator(Modifier.fillMaxWidth())
                        val notice = issue ?: if (invalid != null) {
                            val mode = stringResource(invalid.label)
                            t("请检查$mode 背景的六位色值。", "Check the six-digit hex color for $mode.")
                        } else if (needsImage != null) {
                            val mode = stringResource(needsImage.label)
                            t("请为${mode}模式选择图片、视频或渐变。", "Choose an image, video or gradient for $mode.")
                        } else null
                        if (notice != null) ScriptText(notice, Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                            color = MaterialTheme.colors.error, style = MaterialTheme.typography.body2)
                        Row(Modifier.widthIn(max = 660.dp).fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            PillAction(::back, Modifier.weight(1f).testTag("page-cancel"), enabled = !busy) {
                                ScriptText(stringResource(R.string.cancel))
                            }
                            PrimaryAction(t("应用", "Apply"), !busy && ready, Modifier.weight(1f).testTag("page-apply")) {
                                performEdit {
                                    submitted = true
                                    if (edit == before) images.discardDraft(id)
                                    else images.applyDraft(id, page, before, edit)
                                    if (page == StylePage.PLAYER) check(images.hasApplied(page, edit))
                                    applied()
                                }
                            }
                        }
                    }
                }
            }
        }
        if (confirm) GlassAlert(onDismissRequest = { confirm = false },
            title = { ScriptText(t("放弃未保存的修改？", "Discard changes?")) },
            text = { ScriptText(t("当前主题将保持不变。", "Your current theme will be kept.")) },
            confirmButton = { PillAction({ confirm = false; discard() }, Modifier.testTag("page-discard")) {
                ScriptText(t("放弃修改", "Discard"))
            } },
            dismissButton = { SmallAction({ confirm = false }) { ScriptText(t("继续编辑", "Keep editing")) } })
    }
}

@Composable
private fun PagePreview(model: MainViewModel, page: StylePage, pack: ThemePack, style: ThemeAppearance,
    manual: Boolean, change: (ThemeBackground) -> Unit) {
    val draftId = LocalDraftId.current
    val frame = style.resolvePage(page, pack).wallpaper
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val bitmap by produceState<WallpaperImage?>(null, frame?.file, manual) {
        value = if (manual && frame != null) model.themeImages.load(frame, draftId = draftId) else null
    }
    val latest by rememberUpdatedState(frame)
    val transform = rememberTransformableState { center, zoom, pan, _ ->
        val image = bitmap?.bitmap
        val current = latest
        if (current != null && image != null) {
            change(adjustFrame(current, zoom, pan.x, pan.y, image.width, image.height,
                viewport.width, viewport.height, center.x, center.y))
        }
    }
    var large by rememberSaveable { mutableStateOf(false) }
    val window = LocalWindowInfo.current.containerSize
    val ratio = window.width.coerceAtLeast(1).toFloat() / window.height.coerceAtLeast(1)
    val t = labels()
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val preview = Modifier.heightIn(max = if (manual) 320.dp else 218.dp)
            .aspectRatio(ratio, matchHeightConstraintsFirst = true)
            .clip(RoundedCornerShape(16.dp)).testTag("page-preview")
        if (manual) {
            Wallpaper(model.themeImages, frame, pack == ThemePack.DARK, preview.onSizeChanged { viewport = it }
                .ownZoomGestures().transformable(transform), editorPreview = true)
        } else {
            PageSample(model, style, page, pack, preview.clickable(onClickLabel = t("放大预览", "Enlarge preview")) {
                large = true
            }, small = false)
        }
    }
    if (large) Dialog({ large = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                TopLine(stringResource(page.label), { large = false })
                PageSample(model.themeImages, style, page, pack, Modifier.weight(1f).fillMaxWidth(),
                    small = false, live = true)
            }
        }
    }
}
