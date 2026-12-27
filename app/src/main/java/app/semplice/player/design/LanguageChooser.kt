package app.semplice.player.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.R
import app.semplice.player.sempliceGraph
import java.util.Locale

private val commonLanguages = listOf("zh-Hans", "zh-Hant", "ja", "en", "ko", "de", "es", "fr", "it", "pt", "ru", "th", "vi")
@Composable internal fun languageLabel(value: String): String = when (value) {
    "off" -> stringResource(R.string.language_off)
    "none" -> stringResource(R.string.language_none)
    "und" -> stringResource(R.string.language_unknown)
    "original" -> stringResource(R.string.original_text)
    "zh-Hans" -> stringResource(R.string.simplified_text)
    "zh-Hant" -> stringResource(R.string.traditional_text)
    else -> Locale.forLanguageTag(value).getDisplayLanguage(LocalConfiguration.current.locales[0])
}

@Composable
internal fun LanguageField(label: Int, values: List<String>, special: List<String>, test: String, multiple: Boolean = false,
    enabled: Boolean = true, change: (List<String>) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val caption = stringResource(label)
    val summary = values.take(3).map { languageLabel(it) }.joinToString(" · ").ifEmpty { stringResource(R.string.language_any) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(test).clickable(enabled, role = Role.Button) { expanded = true },
        verticalAlignment = Alignment.CenterVertically) {
        ScriptText(caption, Modifier.weight(1f), style = MaterialTheme.typography.body2)
        ScriptText(if (values.size > 3) "$summary +${values.size - 3}" else summary,
            Modifier.weight(1f, fill = false), color = MaterialTheme.colors.primary, style = MaterialTheme.typography.subtitle2)
        GlyphIcon(Glyph.Down, size = 18.dp, tint = supportingColor())
    }
    if (expanded) {
        val locale = LocalConfiguration.current.locales[0]
        var query by remember { mutableStateOf("") }
        var chosen by remember { mutableStateOf(values) }
        val fixed = (special + listOf("zh-Hans", "zh-Hant")).associateWith { languageLabel(it) }
        val names = remember(locale, fixed) {
            val localized = Locale.getISOLanguages().filter { it != "zh" }.associateWith {
                Locale.forLanguageTag(it).getDisplayLanguage(locale)
            }
            (fixed.keys + commonLanguages + localized.keys.sortedBy { localized.getValue(it) })
                .associateWith { fixed[it] ?: localized.getValue(it) }
        }
        val search = remember(names) { names.mapValues { (code, label) ->
            "$label $code " + Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
        } }
        val filtered = remember(query, search) { search.filterValues { it.contains(query.trim(), true) }.keys.toList() }
        GlassAlert({ expanded = false }, title = { ScriptText(caption) }, text = {
            Column {
                OutlinedTextField(query, { query = it.take(48) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { ScriptText(stringResource(R.string.language_find)) })
                LazyColumn(Modifier.heightIn(max = 316.dp).fillMaxWidth()) {
                    items(filtered, key = { it }) { item ->
                        val on = item in chosen
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("language-$item").clickable {
                            if (multiple) chosen = if (on) chosen - item else chosen + item
                            else { change(listOf(item)); expanded = false }
                        }, verticalAlignment = Alignment.CenterVertically) {
                            ScriptText(names.getValue(item), Modifier.weight(1f))
                            if (on) GlyphIcon(Glyph.Check, tint = MaterialTheme.colors.primary)
                        }
                    }
                }
            }
        }, confirmButton = {
            if (multiple) PillAction({ change(chosen); expanded = false }, Modifier.testTag("language-selection-done")) { ScriptText(stringResource(R.string.done)) }
            else SmallAction({ expanded = false }) { ScriptText(stringResource(R.string.cancel)) }
        }, dismissButton = if (multiple) ({ SmallAction({ chosen = emptyList() }) { ScriptText(stringResource(R.string.language_clear)) } }) else null)
    }
}

@Composable internal fun LanguageFilterButton(title: List<String>, main: List<String>, sub: List<String>,
    apply: (List<String>, List<String>, List<String>) -> Unit) {
    var opened by remember { mutableStateOf(false) }
    val reindexing by LocalContext.current.sempliceGraph.languageIndex.updating.collectAsStateWithLifecycle()
    val filtered = title.isNotEmpty() || main.isNotEmpty() || sub.isNotEmpty()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("songs-languages-filter")
        .clickable { opened = true }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(Glyph.Translate, tint = if (filtered) MaterialTheme.colors.primary else supportingColor(), size = 20.dp)
        Spacer(Modifier.width(8.dp))
        ScriptText(stringResource(R.string.language_filter), Modifier.weight(1f))
        if (reindexing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        if (filtered) ScriptText((title.size + main.size + sub.size).toString(), color = MaterialTheme.colors.primary)
        GlyphIcon(Glyph.Down, size = 18.dp)
    }
    if (opened) {
        var titles by remember { mutableStateOf(title) }
        var mains by remember { mutableStateOf(main) }
        var subs by remember { mutableStateOf(sub) }
        GlassAlert({ opened = false }, title = { ScriptText(stringResource(R.string.language_filter)) }, text = {
            Column {
                if (reindexing) ScriptText(stringResource(R.string.language_indexing))
                LanguageField(R.string.metadata_track_title, titles, listOf("und"), "filter-title", true) { titles = it }
                LanguageField(R.string.language_lyrics_1, mains, listOf("none", "und"), "filter-main", true) { mains = it }
                LanguageField(R.string.language_lyrics_2, subs, listOf("off", "und"), "filter-sub", true) { subs = it }
                ScriptText(stringResource(R.string.language_detect_hint), color = supportingColor(), style = MaterialTheme.typography.caption)
            }
        }, confirmButton = { PillAction({ apply(titles, mains, subs); opened = false }, Modifier.testTag("language-filter-done")) { ScriptText(stringResource(R.string.done)) } },
            dismissButton = { SmallAction({ titles = emptyList(); mains = emptyList(); subs = emptyList() }) {
                ScriptText(stringResource(R.string.language_clear))
            } })
    }
}
