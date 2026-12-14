package app.semplice.player.design

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.info.PhotoCredit
import kotlinx.coroutines.CancellationException

private fun artistCoverId(key: String) = "artist-cover:$key"

@Composable
internal fun ArtistPortrait(model: app.semplice.player.ExtensionHost, id: String, label: String, sample: String?, modifier: Modifier,
    pixels: Int, onCredit: (PhotoCredit?) -> Unit = {}) {
    val settings = LocalStyleSettings.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val custom = artistCoverId(id)
    val version by remember(custom) { model.covers.revision(custom) }.collectAsStateWithLifecycle(0L)
    val credit by rememberUpdatedState(onCredit)
    val bitmap by produceState<Bitmap?>(null, custom, version, sample, pixels, settings.infoNetwork, settings.infoEnabled) {
        value = null
        credit(null)
        try {
            val own = model.covers.loadOverride(custom, pixels)
            if (own != null || !settings.infoEnabled) {
                value = own
                if (own != null) context.getSharedPreferences("artist-credits", 0).getString(custom, null)?.let { saved ->
                    credit(runCatching { kotlinx.serialization.json.Json.decodeFromString<PhotoCredit>(saved) }.getOrNull())
                }
            }
            else {
                val portrait = model.musicInfo.portraits.load(id, sample, pixels)
                value = portrait?.bitmap
                credit(portrait?.credit)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { value = null }
    }
    if (bitmap != null) CoverImage(bitmap, modifier)
    else Box(modifier.background(LocalDecorativeAccent.current.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
        val text = label.trim().ifBlank { "?" }
        ScriptText(text.substring(0, text.offsetByCodePoints(0, 1)).uppercase(),
            style = if (pixels >= 256) MaterialTheme.typography.h3 else MaterialTheme.typography.subtitle1,
            color = LocalDecorativeAccent.current)
    }
}

@Composable
internal fun ArtistRow(model: MainViewModel, id: String, name: String, sample: String, count: Int, pinned: Boolean,
    pin: () -> Unit, open: () -> Unit) {
    val custom = artistCoverId(id)
    val choose = coverPicker(model, custom)
    var online by remember(id) { mutableStateOf(false) }
    if (online) extensionPanels.PortraitDialog(model, app.semplice.player.library.LibraryGroup(id, name, count, sample)) { online = false }
    var menu by remember(id) { mutableStateOf(false) }
    var credit by remember(id) { mutableStateOf<PhotoCredit?>(null) }
    val grid = LocalCollectionGrid.current
    val metrics = LocalCollectionMetrics.current
    val uri = LocalUriHandler.current
    val shape = if (grid) RoundedCornerShape(LocalStyleSettings.current.visual.coverRadius.coerceIn(0, 40).dp)
        else artworkShape()
    @Composable fun photo() {
        val size = if (grid) Modifier.fillMaxWidth().aspectRatio(1f) else Modifier.size((metrics.cover + 2f).dp)
        ArtistPortrait(model, id, name, sample, size.clip(shape).testTag("artist-photo"), if (grid) 448 else 144) { credit = it }
    }
    @Composable fun RowScope.info() {
        Column(Modifier.weight(1f).padding(horizontal = if (grid) 4.dp else 12.dp, vertical = 5.dp)) {
            ScriptText(name, style = MaterialTheme.typography.subtitle1, maxLines = 2, overflow = TextOverflow.Ellipsis)
            ScriptText(pluralStringResource(R.plurals.track_count, count, count),
                style = MaterialTheme.typography.caption, color = supportingColor())
        }
        if (pinned) GlyphIcon(Glyph.Pin, tint = LocalDecorativeAccent.current, size = 14.dp)
        Box {
            GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true })
            GlassMenu(menu, { menu = false }) {
                if (LocalStyleSettings.current.infoEnabled) DropdownMenuItem({ menu = false; online = true }) { ScriptText(stringResource(R.string.epsilon_artist_search)) }
                DropdownMenuItem({ menu = false; choose() }) { ScriptText(stringResource(R.string.artist_photo_change)) }
                DropdownMenuItem({ menu = false; model.changeCover(custom, null) }) {
                    ScriptText(stringResource(R.string.artist_photo_reset))
                }
                credit?.let { pic ->
                    DropdownMenuItem({ menu = false; runCatching { uri.openUri(pic.source) } }) {
                        Column {
                            ScriptText(stringResource(R.string.artist_photo_credit))
                            ScriptText(listOf(pic.author, pic.license).filter(String::isNotEmpty).joinToString(" · "),
                                style = MaterialTheme.typography.caption)
                        }
                    }
                }
                PinMenuItem(pinned) { menu = false; pin() }
            }
        }
    }
    val root = Modifier.fillMaxWidth().rowActions(true, menu, open) { menu = true }
    if (grid) Column(root) {
        photo()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { info() }
    } else Row(root.heightIn(min = metrics.height.dp).padding(horizontal = 20.dp, vertical = metrics.inset),
        verticalAlignment = Alignment.CenterVertically) { photo(); info() }
}
