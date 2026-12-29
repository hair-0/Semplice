package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.Role
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.*

internal val LocalStylePage = staticCompositionLocalOf { StylePage.GLOBAL }
internal val StylePage.label get() = when (this) {
    StylePage.GLOBAL -> R.string.scope_global
    StylePage.SONGS -> R.string.category_songs
    StylePage.LIBRARY -> R.string.nav_library
    StylePage.EXPLORE -> R.string.discover
    StylePage.SETTINGS -> R.string.settings
    StylePage.PLAYER -> R.string.now_playing
    StylePage.LYRICS -> R.string.player_lyrics
    StylePage.QUEUE -> R.string.queue
    StylePage.TOOLS -> R.string.scope_tools
}

internal val LocalDraftId = staticCompositionLocalOf<String?> { null }

@Composable
internal fun pageSourceLabel(style: ThemeAppearance, page: StylePage, pack: ThemePack): String {
    val t = labels()
    val bg = style.resolvePage(page, pack)
    return when {
        page == StylePage.LYRICS && bg.inherited -> t("跟随播放详情", "Follow player")
        bg.inherited -> t("跟随全局", "Follow global")
        bg.source == BackgroundSource.COVER -> t("当前封面", "Current cover")
        bg.source == BackgroundSource.SOLID || bg.wallpaper == null -> t("纯色", "Solid color")
        else -> when (bg.wallpaper.kind) {
            BackgroundKind.IMAGE -> t("自定义图片", "Custom image")
            BackgroundKind.GRADIENT -> stringResource(R.string.motion_gradient)
            BackgroundKind.ANIMATION -> t("动图", "Animated image")
            BackgroundKind.VIDEO -> stringResource(R.string.motion_video)
        }
    }
}

@Composable
internal fun PageDirectory(model: MainViewModel, settings: AppSettings, bottom: Dp) {
    val t = labels()
    val style = settings.snapshot()
    var editing by rememberSaveable { mutableStateOf<StylePage?>(null) }
    val initialPack = if (MaterialTheme.colors.isLight) ThemePack.LIGHT else ThemePack.DARK
    var pack by rememberSaveable { mutableStateOf(initialPack) }
    var unify by rememberSaveable { mutableStateOf<Boolean?>(null) }
    unify?.let { enabled ->
        val preview = style.copy(visual = style.visual.copy(globalWallpaper = enabled))
        GlassAlert({ unify = null }, title = {
            Text(if (enabled) t("统一使用全局背景？", "Use a shared background?") else t("使用分页面背景？", "Use page backgrounds?"))
        }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.epsilon_unified_hint))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (target in listOf(StylePage.SONGS, StylePage.LIBRARY, StylePage.PLAYER)) {
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            PageSample(model, preview, target, pack, Modifier.fillMaxWidth().height(96.dp), true)
                            Text(stringResource(target.label), style = MaterialTheme.typography.caption)
                        }
                    }
                }
            }
        }, confirmButton = {
            PrimaryAction(t("应用", "Apply"), true, Modifier.testTag("apply-unified")) {
                model.editVisual { it.copy(globalWallpaper = enabled) }
                unify = null
            }
        }, dismissButton = {
            SmallAction({ unify = null }) { Text(stringResource(R.string.cancel)) }
        })
    }
    val groups = listOf(
        t("全局设置", "Global") to listOf(StylePage.GLOBAL),
        t("主要页面", "Main pages") to listOf(StylePage.SONGS, StylePage.LIBRARY, StylePage.EXPLORE, StylePage.SETTINGS),
        t("播放页面", "Playback") to listOf(StylePage.PLAYER, StylePage.LYRICS, StylePage.QUEUE),
        t("其他", "Other") to listOf(StylePage.TOOLS),
    )
    TrackedColumn(Modifier.fillMaxWidth().testTag("theme-background-editor"),
        contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, bottom + 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ThemePackSelector(pack) { pack = it } }
        for ((label, pages) in groups) {
            item {
                Column {
                    AppearanceHeading(label)
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colors.surface.copy(alpha = .96f)) {
                        Column {
                            pages.forEachIndexed { index, page ->
                                if (index > 0) PageHairline()
                                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { editing = page }
                                    .testTag("edit-page-$page").padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    PageSample(model, style, page, pack, Modifier.size(48.dp, 60.dp), small = true)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(if (page == StylePage.GLOBAL) t("全局背景", "Global background")
                                            else stringResource(page.label), style = MaterialTheme.typography.subtitle1)
                                        Text(pageSourceLabel(style, page, pack), color = supportingColor(),
                                            style = MaterialTheme.typography.body2)
                                    }
                                    GlyphIcon(Glyph.Forward, size = 18.dp)
                                }
                            }
                            if (StylePage.GLOBAL in pages) {
                                PageHairline()
                                SwitchRow(stringResource(R.string.epsilon_unified),
                                    stringResource(R.string.epsilon_unified_hint),
                                    style.visual.globalWallpaper, true, "wallpaper-unified") { enabled ->
                                    unify = enabled
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    editing?.let { page -> PageEditor(model, settings, page, pack) { editing = null } }
}

@Composable
internal fun ThemePackSelector(pack: ThemePack, change: (ThemePack) -> Unit) {
    BubbleTabs(ThemePack.entries.map { stringResource(it.label) }, pack.ordinal,
        itemTag = { "background-pack-" + ThemePack.entries[it].name }) { change(ThemePack.entries[it]) }
}

@Composable
internal fun OptionRow(label: String, chosen: Boolean, tag: String, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(chosen, role = Role.RadioButton, onClick = click)
        .testTag(tag).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RadioButton(chosen, null, colors = RadioButtonDefaults.colors(selectedColor = LocalDecorativeAccent.current))
        Text(label, Modifier.weight(1f))
    }
}

@Composable
internal fun <T> SelectionFold(title: String, options: List<T>, current: T, label: @Composable (T) -> String, choose: (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        DetailRow(title, label(current), open) { open = !open }
        if (open) options.forEach { choice ->
            OptionRow(label(choice), current == choice, "select-$choice") { open = false; choose(choice) }
        }
    }
}

@Composable
internal fun DetailRow(title: String, summary: String?, expanded: Boolean, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).clickable(onClick = click).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.subtitle1)
            if (summary != null) Text(summary, style = MaterialTheme.typography.body2, color = supportingColor())
        }
        GlyphIcon(if (expanded) Glyph.Up else Glyph.Down, size = 18.dp)
    }
}
