package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R

@Composable
internal fun HomeShortcuts(model: MainViewModel, showHistory: Boolean, showDownloads: Boolean,
    onHistory: () -> Unit, onDownloads: () -> Unit) {
    val history by model.history.collectAsStateWithLifecycle()
    val recent = history.firstOrNull()
    val subtitle = recent?.let { listOf(it.title, it.artist).filter(String::isNotBlank).joinToString(" · ") }
        ?: stringResource(R.string.history_empty)
    val margin = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
    if (LocalStyleSettings.current.visual.inlineShortcuts) {
        Row(margin, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showHistory) Box(Modifier.weight(1f)) {
                Shortcut(Glyph.Clock, stringResource(R.string.history_title), stringResource(R.string.shortcut_history),
                    recent?.let { subtitle } ?: stringResource(R.string.shortcut_idle), "songs-history", onHistory)
            }
            if (showDownloads) Box(Modifier.weight(1f)) {
                val records by model.downloadHistoryCount.collectAsStateWithLifecycle(0)
                Shortcut(Glyph.DownloadManager, stringResource(R.string.download_manager), stringResource(R.string.shortcut_downloads),
                    if (records == 0) stringResource(R.string.shortcut_idle) else stringResource(R.string.shortcut_records, records),
                    "songs-downloads", onDownloads)
            }
        }
    } else Column(Modifier.fillMaxWidth()) {
        if (showHistory) SettingRow(stringResource(R.string.history_title), subtitle, Glyph.Clock, "songs-history", onClick = onHistory)
        if (showDownloads) SettingRow(stringResource(R.string.download_manager), null, Glyph.DownloadManager, "songs-downloads", onClick = onDownloads)
    }
}

@Composable
private fun Shortcut(icon: Glyph, title: String, shortTitle: String, subtitle: String, tag: String, open: () -> Unit) {
    val card = if (tag == "songs-history") app.semplice.player.data.HomeCard.HISTORY else app.semplice.player.data.HomeCard.DOWNLOADS
    val accent = LocalDecorativeAccent.current
    BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 64.dp).glassCard(card)
        .clickable(role = Role.Button, onClick = open).testTag(tag), contentAlignment = Alignment.CenterStart) {
        val compact = maxWidth < 230.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale
        Row(Modifier.fillMaxWidth().padding(horizontal = if (compact) 10.dp else 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(if (compact) 32.dp else 36.dp).clip(RoundedCornerShape(9.dp)).background(accent.copy(alpha = .14f)),
                contentAlignment = Alignment.Center) { GlyphIcon(icon, tint = accent, size = 21.dp) }
            Column(Modifier.weight(1f).padding(start = if (compact) 8.dp else 12.dp)) {
                Text(if (compact) shortTitle else title, style = MaterialTheme.typography.subtitle1,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.caption, color = supportingColor(),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!compact) GlyphIcon(Glyph.Forward, tint = supportingColor(), size = 19.dp)
        }
    }
}

@Composable
internal fun HistoryScene(model: MainViewModel, bottom: Dp, onBack: () -> Unit) {
    val history by model.history.collectAsStateWithLifecycle()
    var removingAll by rememberSaveable { mutableStateOf(false) }
    TopLine(stringResource(R.string.history_title), onBack) {
        GlyphButton(Glyph.Trash, stringResource(R.string.history_clear), { removingAll = true },
            enabled = history.isNotEmpty(), modifier = Modifier.testTag("clear-history"))
    }
    TrackedColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp), modifier = Modifier.testTag("playback-history")) {
        if (history.isEmpty()) item { EmptyScene(Glyph.Clock, stringResource(R.string.history_empty)) }
        items(history, key = { it.mediaId }) { entry ->
            Row(Modifier.fillMaxWidth().heightIn(min = 62.dp).clickable { model.playHistory(entry) }
                .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val track by remember(entry.mediaId) { model.library.observeTrack(entry.mediaId) }.collectAsStateWithLifecycle(null)
                Artwork(track, model.covers, 40.dp)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(entry.title.ifBlank { stringResource(R.string.unknown_title) },
                        style = MaterialTheme.typography.subtitle1, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(entry.artist.ifBlank { stringResource(R.string.unknown_artist) },
                        style = MaterialTheme.typography.caption, color = supportingColor(), maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
                GlyphButton(Glyph.Close, stringResource(R.string.history_remove), { model.removeHistory(entry.mediaId) })
            }
            Divider(Modifier.padding(start = 72.dp), color = MaterialTheme.colors.onSurface.copy(alpha = .08f))
        }
    }
    if (removingAll) GlassAlert(onDismissRequest = { removingAll = false },
        title = { Text(stringResource(R.string.history_clear)) },
        text = { Text(stringResource(R.string.history_clear_body)) },
        confirmButton = { TextButton(onClick = { model.clearHistory(); removingAll = false }) {
            Text(stringResource(R.string.history_clear))
        } },
        dismissButton = { TextButton(onClick = { removingAll = false }) { Text(stringResource(R.string.cancel)) } })
}
