package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.semplice.player.R

@Composable
internal fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    ScriptText(text, modifier.semantics { heading() }.padding(top = 16.dp, bottom = 6.dp),
        style = MaterialTheme.typography.subtitle1, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun PanelRow(title: String, detail: String? = null, modifier: Modifier = Modifier,
    glyph: Glyph? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val ink = if (enabled) MaterialTheme.colors.onSurface else MaterialTheme.colors.onSurface.copy(.45f)
        if (glyph != null) GlyphIcon(glyph, size = 21.dp, tint = ink)
        ScriptText(title, Modifier.weight(1f), style = MaterialTheme.typography.body1, color = ink)
        if (!detail.isNullOrBlank()) ScriptText(detail, Modifier.weight(.72f), color = supportingColor(),
            textAlign = TextAlign.End, style = MaterialTheme.typography.body2)
        GlyphIcon(Glyph.Forward, size = 16.dp, tint = supportingColor())
    }
}

internal fun candidateOrdinal(index: Int) = (index + 1).toString().padStart(2, '0')

@Composable
internal fun CandidateNumber(index: Int, count: Int) {
    ScriptText(candidateOrdinal(index), Modifier.width(rankWidth(count.coerceAtLeast(10))),
        style = MaterialTheme.typography.body2.copy(fontFamily = LocalNumberFont.current),
        textAlign = TextAlign.End, color = supportingColor(), maxLines = 1)
}

/** Long result sets use the source ID for identity and the visible order only for numbering. */
@Composable
internal fun <T> CandidateList(
    entries: List<T>, key: (T) -> String, modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(), header: (@Composable () -> Unit)? = null,
    row: @Composable (Int, T) -> Unit,
) {
    TrackedColumn(modifier.fillMaxWidth(), state = state) {
        if (header != null) item { header() }
        itemsIndexed(entries, key = { _, value -> key(value) }) { index, value -> row(index, value) }
    }
}

/** A null selection represents a navigable result rather than a radio choice. */
@Composable
internal fun CandidateRow(
    index: Int, count: Int, title: String, modifier: Modifier = Modifier,
    subtitle: String = "", album: String = "", detail: String = "", selected: Boolean? = null,
    enabled: Boolean = true, artwork: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val ink = MaterialTheme.colors.onSurface
    val accent = MaterialTheme.colors.primary
    val tap = if (selected == null) Modifier.clickable(enabled, role = Role.Button, onClick = onClick)
        else Modifier.selectable(selected, enabled, role = Role.RadioButton, onClick = onClick)
    // Keep one layout node even when the result shares its row with a secondary action.
    Row(modifier.fillMaxWidth().heightIn(min = 80.dp).drawBehind {
        val inset = 6.dp.toPx()
        drawLine(ink.copy(alpha = .10f), Offset(inset, size.height), Offset(size.width - inset, size.height), 1.dp.toPx())
    }.clip(RoundedCornerShape(14.dp))
        .then(if (selected == true) Modifier.background(accent.copy(.11f)) else Modifier)
        .then(tap).padding(vertical = 12.dp, horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        CandidateNumber(index, count)
        if (artwork != null) artwork()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ScriptText(title, color = if (enabled) ink else supportingColor(),
                style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank()) ScriptText(subtitle, style = MaterialTheme.typography.body2)
            if (album.isNotBlank()) ScriptText(album, style = MaterialTheme.typography.body2, color = supportingColor())
            if (detail.isNotBlank()) ScriptText(detail, color = supportingColor(),
                style = MaterialTheme.typography.caption, fontSize = 13.sp)
            if (selected == true) ScriptText(stringResource(R.string.candidate_selected),
                color = accent, style = MaterialTheme.typography.body2, fontWeight = FontWeight.SemiBold)
        }
        when (selected) {
            true -> GlyphIcon(Glyph.Check, tint = accent, size = 18.dp)
            false -> Spacer(Modifier.width(18.dp))
            null -> GlyphIcon(Glyph.Forward, tint = supportingColor(), size = 16.dp)
        }
    }
}

@Composable
internal fun ChangePreview(
    title: String, before: String, after: String, checked: Boolean,
    modifier: Modifier = Modifier, enabled: Boolean = true, change: (Boolean) -> Unit,
) {
    Row(modifier.fillMaxWidth().heightIn(min = 80.dp)
        .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = change)
        .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ScriptText(title, style = MaterialTheme.typography.subtitle1, fontWeight = FontWeight.SemiBold)
            ScriptText(stringResource(R.string.ai_old_value, before.ifBlank { "—" }),
                style = MaterialTheme.typography.body2, color = supportingColor())
            ScriptText(stringResource(R.string.ai_new_value, after.ifBlank { "—" }),
                style = MaterialTheme.typography.body1,
                color = if (checked) MaterialTheme.colors.primary else supportingColor())
        }
        Checkbox(checked, null, modifier = Modifier.padding(start = 12.dp), enabled = enabled)
    }
    Divider(color = MaterialTheme.colors.onSurface.copy(.10f))
}
