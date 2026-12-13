package app.semplice.player.design

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.Checkbox
import androidx.compose.material.Divider
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.AiChange
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.ai.AiProfileInfo
import app.semplice.player.ai.AiVendor
import app.semplice.player.MetadataResult
import kotlinx.coroutines.CompletableDeferred
import app.semplice.player.ai.AiTask
import app.semplice.player.ai.MusicCandidate
import app.semplice.player.library.Track
import app.semplice.player.playback.parseLyrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock

@Composable
internal fun AiSettingsScene(model: MainViewModel, bottom: Dp) {
    val tools = model.aiTools
    val scope = rememberCoroutineScope()
    var vendor by rememberSaveable { mutableStateOf(AiVendor.OPENAI) }
    var base by rememberSaveable { mutableStateOf(vendor.endpoint) }
    var modelName by rememberSaveable { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<AiProfileInfo?>(null) }
    val aiEnabled by model.aiEnabled.collectAsStateWithLifecycle()
    var working by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) { vendor = tools.profiles.activeInfo().vendor }
    LaunchedEffect(vendor) {
        val previous = tools.profiles.info(vendor)
        info = previous
        base = previous.base
        modelName = previous.model
        secret = ""
    }
    fun action(test: Boolean) {
        working = true
        status = null
        scope.launch {
            try {
                val profile = tools.profiles.draft(vendor, base, modelName, secret)
                if (test) {
                    tools.test(profile)
                    status = R.string.ai_connected
                } else {
                    tools.profiles.save(profile)
                    info = tools.profiles.info(vendor)
                    secret = ""
                    status = R.string.ai_saved
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = e.aiMessage
            } finally { working = false }
        }
    }
    TrackedColumn(Modifier.fillMaxWidth().testTag("ai-settings"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom + 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        item {
            SwitchRow(stringResource(R.string.ai_enabled), stringResource(R.string.ai_settings_hint),
                aiEnabled, !working, "ai-enabled", model::setAiEnabled)
        }
        item {
            TextButton({ menu = true }, enabled = !working) { Text(vendor.label) }
            GlassMenu(menu, { menu = false }) {
                AiVendor.entries.forEach { value ->
                    DropdownMenuItem({ vendor = value; status = null; menu = false }) { Text(value.label) }
                }
            }
        }
        item {
            OutlinedTextField(base, { base = it.take(512) }, Modifier.fillMaxWidth().testTag("ai-base"),
                label = { Text(stringResource(R.string.ai_base)) }, singleLine = true, enabled = !working,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), visualTransformation = scriptInput())
        }
        item {
            OutlinedTextField(modelName, { modelName = it.take(200) }, Modifier.fillMaxWidth().testTag("ai-model"),
                label = { Text(stringResource(R.string.ai_model)) }, singleLine = true, enabled = !working, visualTransformation = scriptInput())
        }
        item {
            OutlinedTextField(secret, { secret = it.take(4096) }, Modifier.fillMaxWidth().testTag("ai-key"),
                label = { Text(stringResource(if (info?.configured == true) R.string.ai_key_keep else R.string.ai_key)) },
                singleLine = true, enabled = !working, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ action(true) }, enabled = !working && aiEnabled, modifier = Modifier.testTag("ai-test")) {
                    Text(stringResource(R.string.ai_test))
                }
                TextButton({ action(false) }, enabled = !working, modifier = Modifier.testTag("ai-save")) {
                    Text(stringResource(R.string.ai_save_use))
                }
            }
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
            status?.let { Text(stringResource(it), Modifier.padding(bottom = 8.dp), color = supportingColor()) }
        }
        item { AiAssignments(model, info) }
        item { PromptSettings(tools.profiles.prompts) }
        item { SpeechOptions(model) }
        if (info?.configured == true) item {
            TextButton(onClick = {
                scope.launch {
                    try {
                        tools.profiles.clear(vendor)
                        info = tools.profiles.info(vendor)
                        secret = ""
                        status = null
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { status = e.aiMessage }
                }
            }, enabled = !working) { Text(stringResource(R.string.ai_clear)) }
        }
    }
}

private data class AiRow(val candidate: MusicCandidate? = null, val message: Int? = null, val applied: Boolean = false,
    val alternatives: List<MusicCandidate> = emptyList(), val replacement: MainViewModel.CoverTarget? = null)

/** Reuse exactly the selected image. Long reviews may evict bytes, so compare the original digest on a refetch. */
internal class CoverPreviews(private val fetch: suspend (String) -> ByteArray) {
    private val cache = object : android.util.LruCache<String, ByteArray>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    private val stamps = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val locks = Array(4) { kotlinx.coroutines.sync.Mutex() }

    suspend fun bytes(release: String, preview: Boolean): ByteArray =
        locks[release.hashCode() and 3].withLock {
            cache.get(release)?.let { return@withLock it }
            val image = fetch(release)
            val stamp = withContext(Dispatchers.Default) {
                java.security.MessageDigest.getInstance("SHA-256").digest(image).toHexString()
            }
            if (preview) stamps[release] = stamp
            else if (stamps[release]?.let { it != stamp } == true) throw AiFailure(AiIssue.CHANGED)
            cache.put(release, image)
            image
        }
}

@Composable
internal fun AiBatchDialog(model: MainViewModel, ids: Set<String>, initialTask: AiTask = AiTask.METADATA, fixedTask: Boolean = false,
    onClose: () -> Unit) {
    val tools = model.aiTools
    val scope = rememberCoroutineScope()
    var task by rememberSaveable { mutableStateOf(initialTask) }
    var menu by remember { mutableStateOf(false) }
    val settings by produceState<AiProfileInfo?>(null) { value = tools.profiles.activeInfo() }
    val tracks by produceState(emptyList<Track>(), ids) {
        value = model.library.availableByIds(ids.toList()).values.sortedWith(compareBy<Track> { it.titleSort }.thenBy { it.id })
    }
    var outcomes by remember { mutableStateOf(emptyMap<String, AiRow>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var running by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var generalError by remember { mutableStateOf<Int?>(null) }
    val appSettings by model.settings.collectAsStateWithLifecycle()
    val enabled by model.aiEnabled.collectAsStateWithLifecycle()
    var writeOffer by remember { mutableStateOf(false) }
    val covers = remember(task, ids) { CoverPreviews(tools::cover) }
    val authorize = rememberAiWriteAuthorization()
    LaunchedEffect(enabled) { if (!enabled) { job?.cancel(); onClose() } }

    fun execute(targets: List<Track>, applying: Boolean, write: Boolean = false) {
        if (running || targets.isEmpty()) return
        running = true
        generalError = null
        job = scope.launch(tools.profiles.prompts.snapshot() + app.semplice.player.ai.EditBatch()) {
            try {
                val profile = if (applying) null else tools.profiles.active()
                for (track in targets) {
                    val outcome = try {
                        if (applying) {
                            val candidate = requireNotNull(outcomes[track.id]?.candidate)
                            val result = model.applyAiChange(track, candidate, write, authorize, coverBytes = { covers.bytes(it, false) },
                                replacement = outcomes[track.id]?.replacement)
                            selected = selected - track.id
                            val message = when (result) {
                                MainViewModel.AiApplied.LOCAL -> R.string.ai_applied
                                MainViewModel.AiApplied.FILE -> R.string.ai_file_applied
                                MainViewModel.AiApplied.LOCAL_ONLY -> R.string.ai_local_fallback
                            }
                            AiRow(candidate, message, applied = true)
                        } else {
                            val replacement = if (task == AiTask.COVER) model.coverTarget(track.id) else null
                            val choices = tools.choices(track, task, profile)
                            val exact = app.semplice.player.ai.reliableMatch(track, choices)
                            AiRow(exact ?: choices.firstOrNull(), if (choices.isEmpty()) R.string.ai_no_match else null,
                                alternatives = choices, replacement = replacement)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (applying && e.aiMessage != R.string.ai_changed)
                            outcomes.getValue(track.id).copy(message = e.aiMessage)
                        else AiRow(message = e.aiMessage)
                    }
                    outcomes = outcomes + (track.id to outcome)
                    if (!applying && outcome.message == R.string.ai_rate_limit) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                generalError = e.aiMessage
            } finally { running = false }
        }
    }

    val canApply = selected.any { outcomes[it]?.candidate != null && outcomes[it]?.applied != true }
    val pending = tracks.filter { it.id in selected && outcomes[it.id]?.applied != true }
    if (writeOffer && task == AiTask.COVER) {
        var toFile by remember { mutableStateOf(appSettings.writeFileTags) }
        GlassAlert(onDismissRequest = { writeOffer = false },
            title = { Text(stringResource(R.string.cover_replace_confirm)) },
            text = { Column {
                Text(stringResource(R.string.cover_replace_note))
                CoverDestination(toFile) { toFile = it }
            } },
            confirmButton = { MatchAction({ writeOffer = false; execute(pending, true, toFile) }) {
                Text(stringResource(if (toFile) R.string.metadata_save_file else R.string.metadata_save_local))
            } },
            dismissButton = { PillAction({ writeOffer = false }) { Text(stringResource(R.string.cancel)) } })
    } else if (writeOffer) GlassAlert(onDismissRequest = { writeOffer = false },
        title = { Text(stringResource(R.string.ai_write_confirm)) },
        text = { Text(stringResource(R.string.ai_write_scope)) },
        confirmButton = { MatchAction({ writeOffer = false; execute(pending, true, true) }) { Text(stringResource(R.string.metadata_save_file)) } },
        dismissButton = { PillAction({ writeOffer = false; execute(pending, true) }) { Text(stringResource(R.string.metadata_save_local)) } })
    GlassAlert(onDismissRequest = { job?.cancel(); onClose() }, title = { Text(stringResource(R.string.ai_tools)) },
        text = {
            Column {
                Text(stringResource(R.string.ai_batch_privacy), style = MaterialTheme.typography.body2)
                if (settings?.configured == false) Text(stringResource(R.string.catalog_fallback_hint), color = supportingColor())
                Column(Modifier.fillMaxWidth()) {
                    if (fixedTask) ToolGroupHeading(stringResource(task.label))
                    else PillAction({ menu = true }, enabled = !running) { Text(stringResource(task.label)) }
                    GlassMenu(menu, { menu = false }) {
                        AiTask.entries.forEach { kind ->
                            DropdownMenuItem({
                                menu = false
                                if (task != kind) { outcomes = emptyMap(); selected = emptySet(); task = kind }
                            }) { Text(stringResource(kind.label)) }
                        }
                    }
                    MatchAction({ execute(tracks.filter { it.id !in outcomes }.ifEmpty { tracks }, false) },
                        enabled = tracks.isNotEmpty() && !running,
                        modifier = Modifier.fillMaxWidth().testTag("ai-run-batch")) { Text(stringResource(R.string.ai_find)) }
                }
                if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (outcomes.isNotEmpty()) Text(stringResource(R.string.ai_progress, outcomes.size, tracks.size),
                    color = supportingColor(), style = MaterialTheme.typography.caption)
                generalError?.let { Text(stringResource(it), color = MaterialTheme.colors.error) }
                TrackedColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp).testTag("ai-batch-results")) {
                    items(tracks, key = { it.id }) { track ->
                        val row = outcomes[track.id]
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (row?.candidate != null) Checkbox(track.id in selected || row.applied, { checked ->
                                    selected = if (checked) selected + track.id else selected - track.id
                                }, enabled = !running && !row.applied, modifier = Modifier.testTag("ai-select:" + track.id))
                                Text(track.title, Modifier.weight(1f), style = MaterialTheme.typography.subtitle1)
                            }
                            if (row != null && row.alternatives.size > 1 && !row.applied) {
                                var choosing by remember { mutableStateOf(false) }
                                MatchAction({ choosing = true }, enabled = !running) { Text(stringResource(R.string.choose_recording)) }
                                GlassMenu(choosing, { choosing = false }) {
                                    row.alternatives.forEach { candidate -> DropdownMenuItem({
                                        outcomes = outcomes + (track.id to row.copy(candidate = candidate))
                                        selected = selected + track.id
                                        choosing = false
                                    }) { Text(display(candidate.tags.title, candidate.tags.artist, candidate.tags.album)) } }
                                }
                            }
                            row?.candidate?.let { AiPreview(model, track, it, covers) }
                            row?.message?.let { message ->
                                Text(stringResource(message), color = supportingColor(), style = MaterialTheme.typography.caption)
                                if (row.candidate == null && !running) PillAction({ execute(listOf(track), false) }) {
                                    Text(stringResource(R.string.retry))
                                }
                            }
                            Divider()
                        }
                    }
                }
            }
        },
        confirmButton = { MatchAction({
            if (task == AiTask.COVER || task == AiTask.METADATA && appSettings.writeFileTags)
                writeOffer = true else execute(pending, true)
        },
            enabled = !running && canApply, modifier = Modifier.testTag("ai-apply-selected")) {
            Text(stringResource(R.string.ai_apply_selected))
        } },
        dismissButton = { PillAction({ if (running) job?.cancel() else onClose() }) {
            Text(stringResource(if (running) R.string.cancel else R.string.done))
        } })
}

@Composable
private fun MatchAction(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    androidx.compose.material.Button(onClick, modifier.heightIn(min = 48.dp), enabled,
        shape = androidx.compose.foundation.shape.CircleShape, elevation = null, content = content)
}

@Composable
internal fun AiPreview(model: MainViewModel, track: Track, candidate: MusicCandidate, previews: CoverPreviews? = null) {
    val handler = LocalUriHandler.current
    when (val change = candidate.change) {
        is AiChange.Metadata -> {
            Text(stringResource(R.string.ai_old_value, display(track.title, track.artist, track.album)), color = supportingColor(),
                style = MaterialTheme.typography.caption)
            Text(stringResource(R.string.ai_new_value, display(change.tags.title, change.tags.artist, change.tags.album)),
                style = MaterialTheme.typography.body2)
            change.releaseYear?.let { Text(stringResource(R.string.ai_release_year, it), style = MaterialTheme.typography.caption) }
            change.trackNumber?.let { Text(stringResource(R.string.ai_track_number, it), style = MaterialTheme.typography.caption) }
        }
        is AiChange.Lyrics -> Text(remember(change.text) { parseLyrics(change.text).take(3).joinToString("\n") { it.text } },
            style = MaterialTheme.typography.body2)
        is AiChange.Cover -> {
            val preview by produceState<Bitmap?>(null, change.release, previews) {
                value = null
                value = try {
                    val bytes = previews?.bytes(change.release, true) ?: model.aiTools.cover(change.release)
                    withContext(Dispatchers.Default) {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        val size = maxOf(bounds.outWidth, bounds.outHeight)
                        if (size !in 1..8192) null else {
                            bounds.inJustDecodeBounds = false
                            bounds.inSampleSize = (size / 200).coerceAtLeast(1)
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(track, model.covers, 52.dp)
                Text(" → ", color = supportingColor())
                preview?.let { Image(it.asImageBitmap(), null, Modifier.size(52.dp), contentScale = ContentScale.Crop) }
                Text(candidate.tags.album, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.caption)
            }
        }
    }
    Text(candidate.source, Modifier.clickable { runCatching { handler.openUri(candidate.source) } }.padding(vertical = 4.dp),
        color = MaterialTheme.colors.primary, style = MaterialTheme.typography.caption)
}

private fun display(vararg fields: String) = fields.filter(String::isNotBlank).joinToString(" · ")
private val AiTask.label get() = when (this) {
    AiTask.LYRICS -> R.string.ai_find_lyrics
    AiTask.COVER -> R.string.ai_find_covers
    AiTask.METADATA -> R.string.ai_fix_metadata
}
internal val Exception.aiMessage get() = when ((this as? AiFailure)?.issue) {
    AiIssue.CONFIGURATION -> R.string.ai_configure_first
    AiIssue.AUTHENTICATION -> R.string.ai_auth_error
    AiIssue.RATE_LIMIT -> R.string.ai_rate_limit
    AiIssue.PROTOCOL -> R.string.ai_protocol_error
    AiIssue.CHANGED -> R.string.ai_changed
    AiIssue.DISABLED -> R.string.ai_disabled
    AiIssue.AUDIO -> R.string.ai_audio_unavailable
    AiIssue.AUDIO_CONFIGURATION -> R.string.ai_audio_configure
    AiIssue.SOURCE -> R.string.ai_source_error
    else -> R.string.ai_network_error
}
