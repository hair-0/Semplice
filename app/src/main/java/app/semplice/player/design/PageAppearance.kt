package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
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
    SelectionFold(stringResource(R.string.delta_page), StylePage.entries, selected, { stringResource(it.label) }, change)
}

@Composable
internal fun <T> SelectionFold(title: String, options: List<T>, current: T, label: @Composable (T) -> String, choose: (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        FoldPill(title + "  ·  " + label(current), open, { open = !open }, Modifier.fillMaxWidth())
        if (open) FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { choice -> ChoicePill(label(choice), current == choice, { open = false; choose(choice) }) }
        }
    }
}

@Composable
internal fun TextOverrides(model: MainViewModel, settings: AppSettings, page: StylePage) {
    var role by rememberSaveable(page) { mutableStateOf(TextRole.ALL) }
    val key = "$page/$role"
    val own = settings.visual.typeOverrides[key]
    fun adjust(change: (TextTuning) -> TextTuning) {
        model.editVisual { style -> style.copy(typeOverrides = style.typeOverrides +
            (key to change(style.typeOverrides[key] ?: TextTuning()))) }
    }
    Column {
        AppearanceHeading(stringResource(R.string.font_settings))
        val t = labels()
        val options = when (page) {
            StylePage.GLOBAL -> TextRole.entries
            StylePage.LYRICS -> listOf(TextRole.ALL, TextRole.LYRICS, TextRole.TRANSLATION, TextRole.PRONUNCIATION)
            else -> listOf(TextRole.ALL, TextRole.TITLE, TextRole.BODY, TextRole.CONTROLS)
        }
        SelectionFold(stringResource(R.string.delta_role), options, role, {
            when (it) {
                TextRole.ALL -> stringResource(R.string.scope_all)
                TextRole.TITLE -> stringResource(R.string.scope_title)
                TextRole.BODY -> stringResource(R.string.scope_body)
                TextRole.CONTROLS -> stringResource(R.string.scope_controls)
                TextRole.LYRICS -> t("原文歌词", "Lead lyrics")
                TextRole.TRANSLATION -> t("译文歌词", "Translated lyrics")
                TextRole.PRONUNCIATION -> t("假名与罗马音", "Kana and romanization")
            }
        }) { role = it }
        SwitchRow(stringResource(R.string.use_global), null, own == null, true, "font-inherit") { inherit ->
            if (inherit) model.editVisual { it.copy(typeOverrides = it.typeOverrides - key) } else adjust { it }
        }
        if (own != null) {
            for (latin in listOf(true, false)) {
                Text(stringResource(if (latin) R.string.english_font else R.string.chinese_font))
                val options = if (latin) listOf("system" to "System", "inter" to "Inter", "crimson" to "Crimson Text", "script" to "Dancing Script")
                    else listOf("system" to "System", "lxgw" to "霞鹜文楷")
                val configured = if (latin) settings.visual.english else settings.visual.chinese
                val choices = if (configured.endsWith(".font")) options + (configured to stringResource(R.string.local_font)) else options
                val selected = (if (latin) own.english else own.chinese) ?: configured
                var expanded by rememberSaveable(key, latin) { mutableStateOf(false) }
                FoldPill(choices.find { it.first == selected }?.second ?: catalogFonts.find { it.digest + ".font" == selected }?.label
                    ?: stringResource(R.string.font_system), expanded, { expanded = !expanded })
                if (expanded) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { choices.indices.forEach { i ->
                    val (name, label) = choices[i]
                    ChoicePill(label, name == (if (latin) own.english else own.chinese), {
                        adjust { if (latin) it.copy(english = name) else it.copy(chinese = name) }
                    })
                }
                    app.semplice.player.data.catalogFonts.filter { (it.slot == FontSlot.ENGLISH) == latin }.forEach { font ->
                        CatalogFontChoice(model, font, if (latin) own.english else own.chinese) { style, name ->
                            val tuning = style.typeOverrides[key] ?: TextTuning()
                            style.copy(typeOverrides = style.typeOverrides + (key to if (latin) tuning.copy(english = name) else tuning.copy(chinese = name)))
                        }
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
    Column {
        AppearanceHeading(stringResource(R.string.wallpaper_title))
        GlobalWallpaperSwitch(model, settings)
        if (!settings.visual.globalWallpaper || page == StylePage.GLOBAL)
            WallpaperEditor(model, settings, page, !MaterialTheme.colors.isLight)
    }
}
