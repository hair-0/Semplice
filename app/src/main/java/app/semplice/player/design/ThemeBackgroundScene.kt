package app.semplice.player.design

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.AppSettings
import app.semplice.player.data.ThemeBackground
import app.semplice.player.data.ThemeImages
import app.semplice.player.data.StylePage
import app.semplice.player.data.ThemePack
import app.semplice.player.data.WallpaperImage
import kotlin.math.roundToInt

@Composable
internal fun Wallpaper(store: ThemeImages, prefs: ThemeBackground?, dark: Boolean, modifier: Modifier = Modifier) {
    val palette = themePalette(dark)
    Box(modifier.background(palette.background)) {
        if (prefs != null) key(prefs.file, if (Build.VERSION.SDK_INT < 31) prefs.blur else 0) {
            val image by produceState<WallpaperImage?>(null) { value = store.load(prefs) }
            image?.let { art ->
                val veilAlpha = readableWallpaperAlpha(art, palette.background, palette.onBackground, dark, prefs.visibility / 100f)
                val blur = if (Build.VERSION.SDK_INT >= 31) Modifier.blur(prefs.blur.dp) else Modifier
                Image(art.bitmap.asImageBitmap(), null, Modifier.matchParentSize().graphicsLayer {
                    alpha = veilAlpha
                    scaleX = if (prefs.blur > 0) 1.10f else 1f
                    scaleY = scaleX
                    clip = true
                }.then(blur), contentScale = ContentScale.Crop)
            }
        }
    }
}

/** Limit an extreme image, not the foreground ink, if the wallpaper would erase text contrast. */
private fun readableWallpaperAlpha(art: WallpaperImage, base: Color, ink: Color, dark: Boolean, wanted: Float): Float {
    val extreme = Color(if (dark) art.lightest else art.darkest)
    fun readable(alpha: Float): Boolean {
        val fill = extreme.copy(alpha = extreme.alpha * alpha).compositeOver(base).luminance()
        val text = ink.luminance()
        return (maxOf(text, fill) + .05f) / (minOf(text, fill) + .05f) >= 4.5f
    }
    if (readable(wanted)) return wanted
    var low = 0f
    var high = wanted
    repeat(8) {
        val mid = (low + high) / 2
        if (readable(mid)) low = mid else high = mid
    }
    return low
}

@Composable
internal fun ThemeBackgroundScene(model: MainViewModel, settings: AppSettings, bottom: Dp) {
    val dark = !MaterialTheme.colors.isLight
    var pack by rememberSaveable { mutableStateOf(if (dark) ThemePack.DARK else ThemePack.LIGHT) }
    var page by rememberSaveable { mutableStateOf(StylePage.GLOBAL) }
    var pickingPage by rememberSaveable { mutableStateOf(StylePage.GLOBAL) }
    var picking by rememberSaveable { mutableStateOf<ThemePack?>(null) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = picking
        picking = null
        if (uri != null && target != null) model.replaceWallpaper(target, uri, pickingPage)
    }
    val saved = settings.background(pack, page)
    var visibility by remember(saved) { mutableFloatStateOf((saved?.visibility ?: 45).toFloat()) }
    var surface by remember(saved) { mutableFloatStateOf((saved?.surfaceOpacity ?: 80).toFloat()) }
    val palette = themePalette(pack == ThemePack.DARK)
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom + 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.testTag("theme-background-editor")) {
        item { PageChoices(page) { page = it } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemePack.entries.forEach { value ->
                    ChoicePill(stringResource(value.label), pack == value, { pack = value },
                        Modifier.testTag("background-pack-" + value.name))
                }
            }
        }
        item {
            Box(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(10.dp))) {
                Wallpaper(model.themeImages, saved?.copy(visibility = visibility.roundToInt()), pack == ThemePack.DARK,
                    Modifier.matchParentSize())
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.wallpaper_preview), color = palette.onBackground, style = MaterialTheme.typography.h6)
                    Text(stringResource(R.string.local_library), modifier = Modifier.padding(top = 18.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.surface.copy(alpha = if (saved == null) 1f else surface / 100f))
                        .padding(horizontal = 16.dp, vertical = 12.dp), color = palette.onSurface)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { picking = pack; pickingPage = page; choose.launch(arrayOf("image/*")) },
                    modifier = Modifier.testTag("wallpaper-choose")) {
                    Text(stringResource(if (saved == null) R.string.wallpaper_choose else R.string.wallpaper_replace))
                }
                if (saved != null && (page == StylePage.GLOBAL || "$page/$pack" in settings.visual.wallpapers)) TextButton(onClick = { model.removeWallpaper(pack, page) }, modifier = Modifier.testTag("wallpaper-remove")) {
                    Text(stringResource(R.string.remove))
                }
            }
        }
        if (saved != null && (page == StylePage.GLOBAL || "$page/$pack" in settings.visual.wallpapers)) {
            item {
                var blur by remember(saved) { mutableFloatStateOf(saved.blur.toFloat()) }
                WallpaperSlider(R.string.wallpaper_blur, "wallpaper-blur", blur, 60, false, { blur = it }) {
                    model.tuneWallpaper(pack, saved.file, page = page, blur = blur.roundToInt())
                }
            }
            item {
                WallpaperSlider(R.string.wallpaper_visibility, "wallpaper-visibility", visibility, 100, true, { visibility = it }) {
                    model.tuneWallpaper(pack, saved.file, page = page, visibility = visibility.roundToInt())
                }
            }
            item {
                WallpaperSlider(R.string.wallpaper_surface, "wallpaper-opacity", surface, 100, true, { surface = it }) {
                    model.tuneWallpaper(pack, saved.file, page = page, opacity = surface.roundToInt())
                }
            }
            item { Text(stringResource(R.string.wallpaper_contrast), style = MaterialTheme.typography.caption, color = supportingColor()) }
        }
    }
}

@Composable
private fun WallpaperSlider(label: Int, tag: String, value: Float, max: Int, percent: Boolean,
    change: (Float) -> Unit, commit: () -> Unit) {
    val text = stringResource(label)
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text)
            Text(value.roundToInt().toString() + if (percent) "%" else "")
        }
        Slider(value, change, Modifier.testTag(tag).semantics { contentDescription = text },
            valueRange = 0f..max.toFloat(), onValueChangeFinished = commit,
            colors = SliderDefaults.colors(thumbColor = LocalDecorativeAccent.current, activeTrackColor = LocalDecorativeAccent.current))
    }
}
