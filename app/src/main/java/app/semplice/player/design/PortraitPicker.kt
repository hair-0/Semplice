package app.semplice.player.design

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.*
import app.semplice.player.info.*
import app.semplice.player.library.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json

private data class PortraitPreview(val group: LibraryGroup, val photo: PortraitBytes, val target: MainViewModel.CoverTarget)

@Composable private fun InfoConsent(model: MainViewModel): Boolean {
    val config = LocalStyleSettings.current
    if (!config.infoEnabled) {
        TextButton({ model.setInfoEnabled(true) }) { ScriptText(stringResource(R.string.enable_module)) }
        return false
    }
    if (config.infoNetwork != "ALLOW") {
        ScriptText(stringResource(R.string.info_consent))
        TextButton({ model.allowInfoNetwork(true) }) { ScriptText(stringResource(R.string.info_allow)) }
        return false
    }
    return true
}

@Composable private fun PreviewPortrait(photo: PortraitBytes, action: () -> Unit) {
    val uri = LocalUriHandler.current
    val thumb by produceState<android.graphics.Bitmap?>(null, photo) {
        value = withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(photo.data, 0, photo.data.size, bounds)
            if (maxOf(bounds.outWidth, bounds.outHeight) !in 1..8192) return@withContext null
            bounds.inJustDecodeBounds = false
            bounds.inSampleSize = (maxOf(bounds.outWidth, bounds.outHeight) / 240).coerceAtLeast(1)
            BitmapFactory.decodeByteArray(photo.data, 0, photo.data.size, bounds)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        thumb?.let { CoverImage(it, Modifier.size(82.dp).clickable { action() }) }
        TextButton({ runCatching { uri.openUri(photo.credit.source) } }) {
            ScriptText(photo.credit.author + " · " + photo.credit.license, style = MaterialTheme.typography.caption)
        }
    }
}

@Composable internal fun PortraitDialog(model: MainViewModel, group: LibraryGroup, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ai by model.aiEnabled.collectAsStateWithLifecycle()
    var name by remember { mutableStateOf(group.name) }
    var rank by remember { mutableStateOf(false) }
    var candidates by remember { mutableStateOf(emptyList<InfoEntry>()) }
    var pictures by remember { mutableStateOf(emptyList<PortraitBytes>()) }
    var selected by remember { mutableStateOf<InfoEntry?>(null) }
    var crop by remember { mutableStateOf<PortraitBytes?>(null) }
    var target by remember { mutableStateOf<MainViewModel.CoverTarget?>(null) }
    var busy by remember { mutableStateOf(false) }
    var empty by remember { mutableStateOf(false) }
    fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        empty = false
        scope.launch {
            try { block() } catch (c: CancellationException) { throw c }
            catch (_: Exception) { empty = true }
            finally { busy = false }
        }
    }
    val photo = crop
    val edit = target
    if (photo != null && edit != null) {
        CropDialog(model, edit, Uri.EMPTY, photo, group.name, close)
        return
    }
    GlassAlert(close, title = { ScriptText(group.name) }, confirmButton = {
        TextButton(close) { ScriptText(stringResource(R.string.cancel)) }
    }, text = {
        TrackedColumn(Modifier.heightIn(max = 478.dp)) {
            item {
                if (InfoConsent(model)) {
                    OutlinedTextField(name, { name = it.take(150); candidates = emptyList(); pictures = emptyList() },
                        label = { ScriptText(stringResource(R.string.epsilon_artist_query)) }, singleLine = true, enabled = !busy)
                    if (ai) SwitchRow(stringResource(R.string.epsilon_artist_rank), stringResource(R.string.epsilon_artist_rank_hint),
                        rank, !busy, "portrait-assist") { rank = it }
                    PrimaryAction(stringResource(R.string.epsilon_artist_contact), name.isNotBlank(), busy = busy) {
                        work {
                            selected = null
                            pictures = emptyList()
                            candidates = emptyList()
                            val results = model.musicInfo.load("portrait:$name", false, true) {
                                search(ARTIST, name, "")
                            }.page?.rows.orEmpty().filter { it.mb }.take(10)
                            candidates = results
                            empty = results.isEmpty()
                            if (rank && ai && results.size > 1) {
                                val list = results.mapIndexed { i, entry -> listOf("C${i + 1}", entry.name) + entry.aliases.take(8) }
                                val kind = PromptKind.ARTIST
                                val reply = model.aiTools.assist(kind.name, kind.render(null), Json.encodeToString(listOf(listOf(name)) + list))
                                candidateIndex(reply, results.size)?.let { index ->
                                    candidates = results.sortedByDescending { it == results[index] }
                                }
                            }
                        }
                    }
                }
                if (empty) ScriptText(stringResource(R.string.ai_no_match))
            }
            if (pictures.isNotEmpty()) item { ScriptText(stringResource(R.string.epsilon_artist_pick) + " · " + selected?.name) }
            items(pictures) { pic -> PreviewPortrait(pic) { crop = pic } }
            items(candidates) { artist ->
                TextButton({
                    work {
                        selected = artist
                        pictures = emptyList()
                        target = model.coverTarget("artist-cover:" + group.id)
                        pictures = model.musicInfo.portraitCandidates(artist.uid)
                        empty = pictures.isEmpty()
                    }
                }, enabled = !busy && LocalStyleSettings.current.infoNetwork == "ALLOW") {
                    ScriptText(listOf(artist.name, artist.context, artist.type, artist.id.take(8)).filter(String::isNotBlank).joinToString(" · "))
                }
            }
        }
    })
}

@Composable internal fun PortraitPicker(model: MainViewModel, bottom: Dp, back: () -> Unit) {
    BackHandler(onBack = back)
    TopLine(stringResource(R.string.epsilon_artist_bulk), back)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val artists by model.groups(TrackFilter.ARTIST).collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    val missing by produceState(listOf<LibraryGroup>(), artists, refresh) {
        value = withContext(Dispatchers.IO) {
            artists.filter { it.name.isNotBlank() && !model.covers.hasOverride("artist-cover:" + it.id) }
        }
    }
    var start by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var artist by remember { mutableStateOf<LibraryGroup?>(null) }
    val selections = remember { mutableStateListOf<String>() }
    val list = remember { mutableStateListOf<PortraitPreview>() }
    val verified = remember(missing) { missing.filter { it.id.startsWith("artist:mb:") } }
    fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch(EditBatch()) {
            try { block() } catch (c: CancellationException) { throw c }
            catch (_: Exception) { model.showMessage(R.string.action_failed) }
            finally { busy = false }
        }
    }
    TrackedColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom + 12.dp)) {
        item {
            ScriptText(stringResource(R.string.epsilon_artist_note))
            if (InfoConsent(model)) {
                PrimaryAction(stringResource(R.string.epsilon_artist_review), verified.isNotEmpty(), busy = busy) {
                    work {
                        selections.clear()
                        list.clear()
                        val batch = verified.drop(if (start >= verified.size) 0 else start).take(5)
                        start = if (start >= verified.size) batch.size else start + batch.size
                        for (g in batch) {
                            val target = model.coverTarget("artist-cover:" + g.id)
                            if (model.covers.hasOverride(target.id)) continue
                            model.musicInfo.portraitCandidates(g.id).firstOrNull()?.let { list.add(PortraitPreview(g, it, target)) }
                        }
                        if (list.isEmpty()) model.showMessage(R.string.ai_no_match)
                    }
                }
            }
        }
        items(list) { entry ->
            val id = entry.group.id
            fun toggle() { if (!selections.remove(id)) selections.add(id) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(id in selections, { toggle() }, enabled = !busy)
                ScriptText(entry.group.name)
            }
            PreviewPortrait(entry.photo) { if (!busy) toggle() }
        }
        if (list.isNotEmpty()) item {
            PrimaryAction(stringResource(R.string.epsilon_artist_accept), selections.isNotEmpty(), busy = busy) {
                work {
                    for ((group, photo, target) in list.filter { it.group.id in selections }) {
                        if (!model.covers.hasOverride(target.id)) {
                            model.changeJournal.record(target.id, group.name, "ARTIST", photo.credit.source) {
                                model.savePickedCover(target, photo.data, false, { null })
                                context.getSharedPreferences("artist-credits", 0).edit().putString(target.id, Json.encodeToString(photo.credit)).apply()
                                model.covers.invalidate(target.id)
                            }
                        }
                    }
                    list.clear()
                    selections.clear()
                    refresh++
                    start = 0
                }
            }
        }
        item { ScriptText(stringResource(R.string.epsilon_artist_total, missing.size)) }
        items(missing, key = { it.id }) { group ->
            TextButton({ artist = group }, enabled = !busy) { ScriptText(group.name) }
        }
    }
    artist?.let { group -> PortraitDialog(model, group) { artist = null; refresh++ } }
}
