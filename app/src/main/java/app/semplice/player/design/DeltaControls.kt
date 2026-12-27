package app.semplice.player.design

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.ai.PromptKind
import app.semplice.player.ai.PromptStore

@Composable
internal fun PrimaryAction(label: String, enabled: Boolean, modifier: Modifier = Modifier, busy: Boolean = false,
    icon: Glyph? = null, onClick: () -> Unit) {
    val accent = LocalDecorativeAccent.current
    Button(onClick, modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled && !busy,
        elevation = null, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(
            backgroundColor = accent, contentColor = if (accent.luminance() > .18f) Color.Black else Color.White)) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        else icon?.let { GlyphIcon(it, size = 20.dp) }
        if (icon != null || busy) Spacer(Modifier.width(8.dp))
        ScriptText(label, style = MaterialTheme.typography.button)
    }
}

@Composable
internal fun PromptSettings(store: PromptStore) {
    var open by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<PromptKind?>(null) }
    FoldPill(stringResource(R.string.prompt_settings), open, { open = !open }, Modifier.fillMaxWidth().testTag("ai-prompts"))
    if (!open) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ScriptText(stringResource(R.string.prompt_help), style = MaterialTheme.typography.caption, color = supportingColor())
        PromptKind.entries.forEach { kind ->
            key(kind) {
                val expanded = selected == kind
                FoldPill(stringResource(kind.label), expanded, { selected = if (expanded) null else kind },
                    Modifier.fillMaxWidth().testTag("prompt-" + kind.name))
                if (expanded) {
                    var draft by rememberSaveable { mutableStateOf(store.snapshot().values[kind.name] ?: kind.initial) }
                    OutlinedTextField(draft, { draft = it.take(4096).replace("\u0000", "") }, Modifier.fillMaxWidth()
                        .testTag("prompt-editor"), label = { ScriptText(stringResource(R.string.prompt_instructions)) }, minLines = 2, maxLines = 7)
                    if (kind == PromptKind.SPEECH) ScriptText(stringResource(R.string.prompt_asr_help), style = MaterialTheme.typography.body2)
                    if (kind.contract.isNotBlank()) {
                        ScriptText(stringResource(R.string.prompt_constraints), style = MaterialTheme.typography.subtitle2)
                        ScriptText(kind.contract, style = MaterialTheme.typography.body2, color = supportingColor())
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        SmallAction({ store.set(kind, ""); draft = kind.initial }) { ScriptText(stringResource(R.string.prompt_restore)) }
                        PillAction({ store.set(kind, draft); selected = null }, enabled = draft.isNotBlank() || kind == PromptKind.SPEECH) {
                            ScriptText(stringResource(R.string.save))
                        }
                    }
                }
            }
        }
    }
}
