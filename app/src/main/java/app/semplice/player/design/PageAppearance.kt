package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.*

internal val LocalStylePage = staticCompositionLocalOf { StylePage.GLOBAL }
private val StylePage.label get() = when (this) {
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

@Composable
internal fun PageChoices(selected: StylePage, change: (StylePage) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(StylePage.entries.size) { i -> val page = StylePage.entries[i]
            ChoicePill(stringResource(page.label), page == selected, { change(page) })
        }
    }
}

@Composable
internal fun TextOverrides(model: MainViewModel, settings: AppSettings, page: StylePage) {
    var role by rememberSaveable { mutableStateOf(TextRole.ALL) }
    val key = "$page/$role"
    val own = settings.visual.typeOverrides[key]
    fun adjust(change: (TextTuning) -> TextTuning) {
        model.editVisual { style -> style.copy(typeOverrides = style.typeOverrides +
            (key to change(style.typeOverrides[key] ?: TextTuning()))) }
    }
    Column {
        AppearanceHeading(stringResource(R.string.font_settings))
        LazyRow { items(TextRole.entries.size) { i ->
            val label = listOf(R.string.scope_all, R.string.scope_title, R.string.scope_body, R.string.scope_controls, R.string.player_lyrics)[i]
            ChoicePill(stringResource(label), role == TextRole.entries[i], { role = TextRole.entries[i] })
        } }
        SwitchRow(stringResource(R.string.use_global), null, own == null, true, "font-inherit") { inherit ->
            if (inherit) model.editVisual { it.copy(typeOverrides = it.typeOverrides - key) } else adjust { it }
        }
        if (own != null) {
            for (latin in listOf(true, false)) {
                Text(stringResource(if (latin) R.string.english_font else R.string.chinese_font))
                val options = if (latin) listOf("system" to "System", "inter" to "Inter", "crimson" to "Crimson Text", "script" to "Dancing Script")
                    else listOf("system" to "System", "notoSans" to "Noto Sans SC", "notoSerif" to "Noto Serif SC")
                val configured = if (latin) settings.visual.english else settings.visual.chinese
                val choices = if (configured.endsWith(".font")) options + (configured to stringResource(R.string.local_font)) else options
                val selected = (if (latin) own.english else own.chinese) ?: configured
                var expanded by rememberSaveable(key, latin) { mutableStateOf(false) }
                FoldPill(choices.find { it.first == selected }?.second ?: catalogFonts.find { it.digest + ".font" == selected }?.label
                    ?: stringResource(R.string.font_system), expanded, { expanded = !expanded })
                if (expanded) LazyRow { items(choices.size) { i ->
                    val (name, label) = choices[i]
                    ChoicePill(label, name == (if (latin) own.english else own.chinese), {
                        adjust { if (latin) it.copy(english = name) else it.copy(chinese = name) }
                    })
                }
                    app.semplice.player.data.catalogFonts.filter { (it.slot == FontSlot.ENGLISH) == latin }.forEach { font ->
                        item { CatalogFontChoice(model, font, if (latin) own.english else own.chinese) { style, name ->
                            val tuning = style.typeOverrides[key] ?: TextTuning()
                            style.copy(typeOverrides = style.typeOverrides + (key to if (latin) tuning.copy(english = name) else tuning.copy(chinese = name)))
                        } }
                    }
                }
            }
            ValueSlider(stringResource(R.string.english_size), own.englishSize, 70..175, "%", { n -> adjust { it.copy(englishSize = n) } }, "latin-scale")
            ValueSlider(stringResource(R.string.chinese_size), own.chineseSize, 70..175, "%", { n -> adjust { it.copy(chineseSize = n) } }, "han-scale")
            ValueSlider(stringResource(R.string.font_weight), own.weight ?: 400, 100..900, "", { n -> adjust { it.copy(weight = n) } }, "font-weight")
        }
    }
}

@Composable internal fun PageWallpaper(model: MainViewModel, settings: AppSettings, page: StylePage) {
    var pack by rememberSaveable { mutableStateOf(ThemePack.LIGHT) }
    var pending by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    val choose = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        val target = pending; pending = null
        if (uri != null && target != null) model.replaceWallpaper(ThemePack.valueOf(target.first), uri, StylePage.valueOf(target.second))
    }
    val own = if (page == StylePage.GLOBAL) settings.background(pack) else settings.visual.wallpapers["$page/$pack"]
    Column {
        AppearanceHeading(stringResource(R.string.wallpaper_title))
        Row { for (value in ThemePack.entries) ChoicePill(stringResource(value.label), value == pack, { pack = value }) }
        if (page != StylePage.GLOBAL && own == null) ScriptText(stringResource(R.string.use_global))
        Row {
            PillAction({ pending = pack.name to page.name; choose.launch(arrayOf("image/*")) }) { ScriptText(stringResource(R.string.wallpaper_title)) }
            if (page != StylePage.GLOBAL && own != null) PillAction({ model.removeWallpaper(pack, page) }) { ScriptText(stringResource(R.string.use_global)) }
        }
    }
}
