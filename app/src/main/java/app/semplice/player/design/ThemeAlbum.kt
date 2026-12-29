package app.semplice.player.design

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.semplice.player.R
import app.semplice.player.data.*
import kotlinx.coroutines.launch

// Prefer a page that distinguishes the preset, even when Songs inherits a plain background.
internal fun ThemeAppearance.albumCover(pack: ThemePack): StylePage =
    StylePage.entries.firstOrNull { resolvePage(it, pack).source == BackgroundSource.CUSTOM }
        ?: if (resolvePage(StylePage.PLAYER, pack).source == BackgroundSource.SOLID) StylePage.PLAYER else StylePage.SONGS

@Composable
internal fun ThemeAlbum(images: ThemeImages, settings: AppSettings, bottom: Dp,
    add: () -> Unit, rename: (String) -> Unit, update: (String) -> Unit,
    remove: (String) -> Unit, apply: (String) -> Unit) {
    val t = labels()
    val presets = remember(settings.themePresets) { settings.themePresets.distinctBy { it.id } }
    val current = settings.snapshot()
    val currentName = stringResource(R.string.theme_preset_current)
    val systemDark = isSystemInDarkTheme()
    var viewing by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var pack by rememberSaveable { mutableStateOf(ThemePack.LIGHT) }
    fun open(id: String?, target: ThemePack) {
        chosen = id
        pack = target
        viewing = true
    }
    LazyVerticalGrid(GridCells.Adaptive(136.dp), Modifier.fillMaxWidth().testTag("theme-presets"),
        contentPadding = PaddingValues(16.dp, 6.dp, 16.dp, bottom + 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScriptText(currentName, Modifier.weight(1f), style = MaterialTheme.typography.subtitle1,
                        fontWeight = FontWeight.SemiBold)
                    GlyphButton(Glyph.Plus, stringResource(R.string.theme_preset_save), add, Modifier.testTag("theme-preset-save"))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (mode in ThemePack.entries) {
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .testTag("theme-current-$mode").clickable { open(null, mode) },
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            PageSample(images, current, current.albumCover(mode), mode,
                                Modifier.fillMaxWidth().height(148.dp), small = true)
                            ScriptText(stringResource(mode.label), Modifier.padding(vertical = 6.dp),
                                style = MaterialTheme.typography.body2)
                        }
                    }
                }
                SectionHeader(t("我的预设", "My presets"))
            }
        }
        if (presets.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            ScriptText(stringResource(R.string.theme_preset_empty), color = supportingColor())
        }
        items(presets, key = { it.id }) { preset ->
            var menu by remember { mutableStateOf(false) }
            val mode = when (preset.style.theme) {
                ThemeMode.LIGHT -> ThemePack.LIGHT
                ThemeMode.DARK -> ThemePack.DARK
                ThemeMode.SYSTEM -> if (systemDark) preset.style.nightTheme else preset.style.dayTheme
            }
            val matches = preset.style == current
            val shape = RoundedCornerShape(18.dp)
            Surface(shape = shape, color = frostedSurface(), modifier = Modifier.fillMaxWidth().clip(shape)
                .then(if (matches) Modifier.border(1.5.dp, LocalDecorativeAccent.current, shape) else Modifier)
                .testTag("theme-apply:" + preset.id)
                .clickable(onClickLabel = stringResource(R.string.preview_theme)) { open(preset.id, mode) }) {
                Column(Modifier.padding(6.dp)) {
                    PageSample(images, preset.style, preset.style.albumCover(mode), mode,
                        Modifier.fillMaxWidth().height(148.dp), small = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(start = 6.dp, top = 4.dp)) {
                            ScriptText(preset.name, style = MaterialTheme.typography.subtitle2, maxLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            if (matches) ScriptText(currentName, color = LocalDecorativeAccent.current,
                                style = MaterialTheme.typography.caption)
                        }
                        Box {
                            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true },
                                Modifier.testTag("theme-menu:" + preset.id))
                            GlassMenu(menu, { menu = false }) {
                                DropdownMenuItem({ menu = false; rename(preset.id) }) { ScriptText(stringResource(R.string.theme_preset_rename)) }
                                DropdownMenuItem({ menu = false; update(preset.id) }) { ScriptText(stringResource(R.string.theme_preset_update)) }
                                DropdownMenuItem({ menu = false; remove(preset.id) }) { ScriptText(stringResource(R.string.theme_preset_delete)) }
                            }
                        }
                    }
                }
            }
        }
    }
    if (viewing) {
        val preset = presets.firstOrNull { it.id == chosen }
        if (chosen == null || preset != null) key(chosen) {
            AlbumDetails(images, preset?.style ?: current, preset?.name ?: currentName, pack, { pack = it },
                close = { viewing = false }, action = if (preset == null) null else {
                    { apply(preset.id); viewing = false }
                })
        }
    }
}

private val albumPages = StylePage.entries.filterNot { it == StylePage.GLOBAL } + StylePage.GLOBAL

@Composable
private fun AlbumDetails(images: ThemeImages, style: ThemeAppearance, name: String, pack: ThemePack,
    changePack: (ThemePack) -> Unit, close: () -> Unit, action: (() -> Unit)?) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val grid = rememberLazyGridState()
    var page by rememberSaveable { mutableStateOf(style.albumCover(pack)) }
    val back = { if (expanded) expanded = false else close() }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogDensity {
            // The gallery lives in a different window. Its buttons cannot sample the activity.
            val isolated = remember { GlassLayers(null, null) }
            CompositionLocalProvider(LocalWallpaperLayers provides isolated, LocalPageLayers provides isolated) {
                Surface(color = MaterialTheme.colors.background, modifier = Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().testTag("theme-album")) {
                        TopLine(if (expanded) stringResource(page.label) else name, back)
                        Box(Modifier.widthIn(max = 420.dp).align(Alignment.CenterHorizontally).padding(horizontal = 16.dp)) {
                            ThemePackSelector(pack, changePack)
                        }
                        if (expanded) {
                            AlbumPager(images, style, pack, page) { page = it }
                        } else {
                            AlbumGrid(images, style, pack, page, grid) { page = it; expanded = true }
                            if (action != null) PrimaryAction(stringResource(R.string.theme_preset_apply), true,
                                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("theme-confirm"), onClick = action)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.AlbumPager(images: ThemeImages, style: ThemeAppearance, pack: ThemePack, page: StylePage,
    onPage: (StylePage) -> Unit) {
    val t = labels()
    val pager = rememberPagerState(initialPage = albumPages.indexOf(page)) { albumPages.size }
    LaunchedEffect(pager.currentPage) { onPage(albumPages[pager.currentPage]) }
    HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth().testTag("theme-zoom")) { index ->
        val target = albumPages[index]
        // Only upgrade a settled page. Dragging through the album should never
        // start a movie or require full-size decodes for every neighboring page.
        PageSample(images, style, target, pack,
            Modifier.padding(16.dp).fillMaxSize().testTag("theme-full-$target-$pack"),
            small = false, fullSize = index == pager.settledPage)
    }
    val scope = rememberCoroutineScope()
    val motion = LocalRenderPolicy.current.animations && LocalStyleSettings.current.visual.pageMotion
    fun move(delta: Int) {
        val target = (pager.currentPage + delta).coerceIn(albumPages.indices)
        scope.launch { if (motion) pager.animateScrollToPage(target) else pager.scrollToPage(target) }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        GlyphButton(Glyph.Back, t("上一页", "Previous page"), { move(-1) }, enabled = pager.currentPage > 0)
        ScriptText(pageSourceLabel(style, page, pack) + " · ${pager.currentPage + 1} / ${albumPages.size}",
            Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.body2,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        GlyphButton(Glyph.Forward, t("下一页", "Next page"), { move(1) }, enabled = pager.currentPage < albumPages.lastIndex)
    }
}

@Composable
private fun ColumnScope.AlbumGrid(images: ThemeImages, style: ThemeAppearance, pack: ThemePack,
    page: StylePage, grid: LazyGridState, open: (StylePage) -> Unit) {
    val t = labels()
    LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.weight(1f).fillMaxWidth().testTag("theme-pages"),
        state = grid, contentPadding = PaddingValues(16.dp, 10.dp, 16.dp, 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                PageSample(images, style, page, pack, Modifier.widthIn(max = 260.dp)
                    .fillMaxWidth(.76f).aspectRatio(.74f).clip(RoundedCornerShape(20.dp))
                    .clickable(onClickLabel = stringResource(R.string.preview_theme)) { open(page) }, small = false)
                ScriptText(stringResource(page.label) + " · " + pageSourceLabel(style, page, pack),
                    Modifier.padding(top = 6.dp), style = MaterialTheme.typography.body2, color = supportingColor())
                val material = style.visual.material ?: if (style.glass) SurfaceMaterial.LIQUID else SurfaceMaterial.SOLID
                val label = stringResource(when (material) {
                    SurfaceMaterial.LIQUID -> R.string.material_liquid
                    SurfaceMaterial.FROSTED -> R.string.material_frost
                    SurfaceMaterial.SOLID -> R.string.material_solid
                })
                ScriptText("$label · ${stringResource(R.string.app_font_scale)} ${style.fontPercent}%",
                    color = supportingColor(), style = MaterialTheme.typography.caption)
                SectionHeader(t("全部页面", "All pages"), Modifier.align(Alignment.Start))
            }
        }
        items(albumPages, key = { it.name }) { target ->
            Column(Modifier.clip(RoundedCornerShape(14.dp)).testTag("theme-page-$target").clickable { open(target) },
                horizontalAlignment = Alignment.CenterHorizontally) {
                PageSample(images, style, target, pack, Modifier.fillMaxWidth().height(112.dp), small = true)
                ScriptText(stringResource(target.label), Modifier.padding(top = 4.dp),
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.body2)
                ScriptText(pageSourceLabel(style, target, pack), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.caption, color = supportingColor())
            }
        }
    }
}
