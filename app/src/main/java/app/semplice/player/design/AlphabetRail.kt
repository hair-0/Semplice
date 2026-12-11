package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.MaterialTheme
import app.semplice.player.design.ScriptText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.semplice.player.R

private val alphabetLabels = listOf("0") + ('A'..'Z').map(Char::toString) + "#"

@Composable
internal fun AlphabetRail(positions: Map<String, Int>, jump: (Int) -> Unit, modifier: Modifier = Modifier, current: String? = null) {
    var active by remember { mutableStateOf<String?>(null) }
    val index by rememberUpdatedState(positions)
    val onJump by rememberUpdatedState(jump)
    val accent = LocalDecorativeAccent.current
    val actions = positions.map { (label, position) ->
        CustomAccessibilityAction(stringResource(R.string.alphabet_jump, label)) { jump(position); true }
    }
    val description = stringResource(R.string.alphabet_title)
    Box(modifier, contentAlignment = Alignment.CenterEnd) {
        active?.let {
            Text(it, Modifier.align(Alignment.CenterEnd).padding(end = 40.dp)
                .background(MaterialTheme.colors.surface, RoundedCornerShape(12.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.h5, color = accent)
        }
        BoxWithConstraints(Modifier.width(30.dp).fillMaxHeight().testTag("alphabet-index")
            .semantics { contentDescription = description; customActions = actions }
            .pointerInput(Unit) {
                fun locate(y: Float) {
                    if (size.height == 0) return
                    val section = (y / size.height * alphabetLabels.size).toInt().coerceIn(alphabetLabels.indices)
                    val label = alphabetLabels[section]
                    if (label == active) return
                    active = label
                    val target = index[label]
                        ?: alphabetLabels.drop(section + 1).firstNotNullOfOrNull { index[it] }
                        ?: index.values.lastOrNull()
                    target?.let(onJump)
                }
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var tracking = false
                    try {
                        while (true) {
                            val point = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == first.id } ?: break
                            if (!point.pressed) {
                                if (!tracking && !point.isConsumed) {
                                    locate(first.position.y)
                                    point.consume()
                                }
                                break
                            }
                            if (!tracking) {
                                val delta = point.position - first.position
                                val horizontal = kotlin.math.abs(delta.x)
                                val vertical = kotlin.math.abs(delta.y)
                                if (maxOf(horizontal, vertical) < viewConfiguration.touchSlop) continue
                                if (horizontal > vertical || point.isConsumed) break
                                tracking = true
                            }
                            locate(point.position.y)
                            point.consume()
                        }
                    } finally {
                        active = null
                    }
                }
            }) {
            val slots = (maxHeight.value / 12f).toInt().coerceIn(2, alphabetLabels.size)
            Column(Modifier.fillMaxHeight().fillMaxWidth(), verticalArrangement = Arrangement.SpaceAround,
                horizontalAlignment = Alignment.CenterHorizontally) {
                repeat(slots) { slot ->
                    val section = ((slot + .5f) / slots * alphabetLabels.size).toInt().coerceIn(alphabetLabels.indices)
                    val highlight = active ?: current
                    val activeSection = alphabetLabels.indexOf(highlight)
                    val activeSlot = if (activeSection < 0) -1 else (activeSection * slots / alphabetLabels.size).coerceIn(0, slots - 1)
                    val label = when (slot) {
                        activeSlot -> highlight ?: alphabetLabels[section]
                        0 -> "0"
                        slots - 1 -> "#"
                        else -> alphabetLabels[section]
                    }
                    Text(label, Modifier.testTag("alphabet-letter-$label"), fontWeight = if (label == highlight) androidx.compose.ui.text.font.FontWeight.Bold else null,
                        fontSize = if (label == highlight) 14.sp else 10.sp, lineHeight = if (label == highlight) 15.sp else 11.sp, maxLines = 1,
                        color = when {
                            label == highlight -> accent
                            label in positions -> MaterialTheme.colors.onSurface
                            else -> MaterialTheme.colors.onSurface.copy(alpha = .44f)
                        })
                }
            }
        }
    }
}
