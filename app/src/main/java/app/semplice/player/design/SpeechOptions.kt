package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun currentSpeech(model: MainViewModel): SpeechConfig? {
    val config by produceState<SpeechConfig?>(null, model) { value = model.aiTools.profiles.audioInfo() }
    return config
}

@Composable internal fun SpeechOptions(model: MainViewModel) {
    val context = LocalContext.current
    val vault = model.aiTools.profiles
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf<SpeechService?>(null) }
    var config by remember { mutableStateOf<SpeechConfig?>(null) }
    var menu by remember { mutableStateOf(false) }
    var secret by remember { mutableStateOf("") }
    var status by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val enabled by model.aiEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(type) { config = vault.audioInfo(type); secret = ""; status = 0 }
    val info = config ?: return
    val service = info.service
    fun perform(action: suspend () -> Int) {
        busy = true; status = 0
        scope.launch {
            try { status = action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.aiMessage }
            finally { busy = false }
        }
    }
    suspend fun draft() = vault.draftAudio(service, info.endpoint, info.model, secret)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Divider()
        AppearanceHeading(stringResource(R.string.speech_settings))
        ScriptText(stringResource(R.string.speech_detail), style = MaterialTheme.typography.caption)
        Box {
            PillAction({ menu = true }, enabled = !busy) {
                ScriptText(service.title)
                GlyphIcon(Glyph.Down)
            }
            GlassMenu(menu, { menu = false }) {
                SpeechService.entries.forEach { value ->
                    DropdownMenuItem({ menu = false; if (value != service) { config = null; type = value } }) { ScriptText(value.title) }
                }
            }
        }
        if (service == SpeechService.CUSTOM) OutlinedTextField(info.endpoint,
            { config = info.copy(endpoint = it.take(512)) }, Modifier.fillMaxWidth(),
            label = { ScriptText(stringResource(R.string.ai_base)) }, singleLine = true, enabled = !busy)
        else ScriptText(info.endpoint, style = MaterialTheme.typography.caption, color = supportingColor())
        if (service.presets.size > 1) LazyRow { items(service.presets) { item ->
            ChoicePill(item, info.model == item, { if (!busy) config = info.copy(model = item) })
        } }
        OutlinedTextField(info.model, { config = info.copy(model = it.take(200)) }, Modifier.fillMaxWidth(),
            label = { ScriptText(stringResource(R.string.ai_model)) }, singleLine = true, enabled = !busy)
        OutlinedTextField(secret, { secret = it.take(4096) }, Modifier.fillMaxWidth(),
            label = { ScriptText(stringResource(if (info.saved) R.string.ai_key_keep else R.string.ai_key)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), visualTransformation = PasswordVisualTransformation(),
            singleLine = true, enabled = !busy)
        Row {
            TextButton({ perform { model.aiTools.testSpeech(context, draft()); R.string.ai_connected } },
                enabled = enabled && !busy) { ScriptText(stringResource(R.string.ai_test)) }
            TextButton({ perform {
                vault.saveAudio(draft()); config = vault.audioInfo(); secret = ""; R.string.ai_saved
            } }, enabled = !busy) { ScriptText(stringResource(R.string.ai_save_use)) }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (info.saved) TextButton({ perform {
            vault.clearAudio(service); config = vault.audioInfo(service); secret = ""; 0
        } }, enabled = !busy) { ScriptText(stringResource(R.string.ai_clear)) }
        if (status != 0) ScriptText(stringResource(status))
    }
}
