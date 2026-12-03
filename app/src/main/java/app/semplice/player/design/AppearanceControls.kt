package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.data.AccentMode
import app.semplice.player.data.AppSettings
import app.semplice.player.data.ThemeMode
import app.semplice.player.data.ThemePack

internal val ThemePack.label: Int get() = if (this == ThemePack.DARK) R.string.theme_dark else R.string.theme_light
internal val AccentMode.label: Int get() = when (this) {
    AccentMode.BLUE -> R.string.accent_blue
    AccentMode.PURPLE -> R.string.accent_purple
    AccentMode.TEAL -> R.string.accent_teal
    AccentMode.WALLPAPER -> R.string.accent_wallpaper
}

@Composable
internal fun AppearanceHeading(text: String) {
    Text(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
        style = MaterialTheme.typography.subtitle2, color = supportingColor())
}

@Composable
internal fun ThemeCards(settings: AppSettings, onChoose: (ThemePack, Boolean) -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val follow = settings.theme == ThemeMode.SYSTEM
    AppearanceHeading(stringResource(R.string.theme_cards))
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (pack in ThemePack.entries) {
            val dark = pack == ThemePack.DARK
            val fixed = !follow && settings.effectiveTheme(systemDark) == pack
            val day = follow && settings.dayTheme == pack
            val night = follow && settings.nightTheme == pack
            val selected = fixed || day || night
            val state = stringResource(when {
                fixed -> R.string.theme_bound_fixed
                day && night -> R.string.theme_bound_both
                day -> R.string.theme_day
                night -> R.string.theme_night
                else -> R.string.theme_not_selected
            })
            val edge = if (selected) LocalDecorativeAccent.current else MaterialTheme.colors.onSurface.copy(alpha = .18f)
            val fill = if (dark) Color(0xFF191B20) else Color(0xFFFAFAF8)
            val chip = if (dark) Color(0xFF31343E) else Color.White
            val ink = if (dark) Color.White else Color.Black
            val shape = RoundedCornerShape(12.dp)
            Column(
                Modifier.weight(1f).clip(shape).border(if (selected) 2.dp else 1.dp, edge, shape)
                    .selectable(selected, role = Role.RadioButton) { onChoose(pack, systemDark) }
                    .testTag("theme-" + pack.name).semantics { stateDescription = state }
                    .padding(8.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(74.dp).clip(RoundedCornerShape(6.dp)).background(fill)) {
                    Column(Modifier.align(Alignment.CenterStart).padding(start = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.fillMaxWidth(.42f).height(4.dp).background(ink.copy(alpha = .55f)))
                        Box(Modifier.fillMaxWidth(.82f).height(20.dp).clip(RoundedCornerShape(7.dp)).background(chip))
                        Box(Modifier.fillMaxWidth(.66f).height(12.dp).clip(RoundedCornerShape(8.dp))
                            .background(fixedAccent(settings.accent, dark).copy(alpha = .3f)))
                    }
                    if (selected) {
                        Row(Modifier.align(Alignment.TopEnd).padding(4.dp).clip(RoundedCornerShape(12.dp))
                            .background(fill).padding(horizontal = 4.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (fixed) GlyphIcon(Glyph.Check, tint = ink, size = 14.dp)
                            if (day) GlyphIcon(Glyph.Brightness, tint = ink, size = 14.dp)
                            if (night) GlyphIcon(Glyph.Moon, tint = ink, size = 14.dp)
                        }
                    }
                }
                Text(stringResource(pack.label), Modifier.padding(start = 3.dp, top = 7.dp, bottom = 2.dp),
                    style = MaterialTheme.typography.body2)
            }
        }
    }
}
