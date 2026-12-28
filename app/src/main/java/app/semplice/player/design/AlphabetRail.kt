package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.semplice.player.R
import kotlin.math.abs
import kotlin.math.roundToInt

private val alphabetLabels = listOf("0") + ('A'..'Z').map(Char::toString) + "#"

// Keep one ordered set for display and hit testing. Replacing a sampled slot
// with the active letter without first checking membership could show A twice.
internal fun railSections(slots: Int, highlight: String?): List<Int> {
    val count = slots.coerceIn(2, alphabetLabels.size)
    if (count == alphabetLabels.size) return alphabetLabels.indices.toList()
    val last = alphabetLabels.lastIndex
    val sections = MutableList(count) { (it * last.toFloat() / (count - 1)).roundToInt() }
    if (count >= 4) {
        sections[1] = 1
        sections[count - 2] = last - 1
    }
    val current = alphabetLabels.indexOf(highlight)
    if (count >= 3 && current >= 0 && current !in sections) {
        val edge = if (count >= 5) 2 else 1
        val nearest = (edge until count - edge).minBy { abs(sections[it] - current) }
        sections[nearest] = current
    }
    return sections
}

internal fun railSectionAt(sections: List<Int>, fraction: Float, dragging: Boolean): Int {
    val slot = fraction.coerceIn(0f, 1f) * sections.size
    if (!dragging) return sections[slot.toInt().coerceIn(sections.indices)]
    // Interpolate between the visible centers, so a drag can reach omitted letters.
    val at = (slot - .5f).coerceIn(0f, sections.lastIndex.toFloat())
    val lower = at.toInt()
    val start = sections[lower]
    val end = sections.getOrNull(lower + 1) ?: start
    return start + ((at - lower) * (end - start)).roundToInt()
}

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
            .semantics { contentDescription = description; customActions = actions }) {
            val height = with(LocalDensity.current) { 12.sp.toDp().coerceAtLeast(12.dp) }
            val slots = (maxHeight / height).toInt()
            val highlight = active ?: current
            val sections = remember(slots, highlight) { railSections(slots, highlight) }
            val visible by rememberUpdatedState(sections)
            Column(Modifier.fillMaxHeight().fillMaxWidth().pointerInput(Unit) {
                awaitEachGesture {
                    val touched = visible
                    fun locate(y: Float, dragging: Boolean) {
                        if (size.height == 0) return
                        val section = railSectionAt(touched, y / size.height, dragging)
                        val label = alphabetLabels[section]
                        if (label == active) return
                        active = label
                        val target = index[label]
                            ?: alphabetLabels.drop(section + 1).firstNotNullOfOrNull { index[it] }
                            ?: index.values.lastOrNull()
                        target?.let(onJump)
                    }
                    val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var tracking = false
                    try {
                        while (true) {
                            val point = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == first.id } ?: break
                            if (!point.pressed) {
                                if (!tracking && !point.isConsumed) {
                                    locate(first.position.y, false)
                                    point.consume()
                                }
                                break
                            }
                            if (!tracking) {
                                val delta = point.position - first.position
                                val horizontal = abs(delta.x)
                                val vertical = abs(delta.y)
                                if (maxOf(horizontal, vertical) < viewConfiguration.touchSlop) continue
                                if (horizontal > vertical || point.isConsumed) break
                                tracking = true
                            }
                            locate(point.position.y, true)
                            point.consume()
                        }
                    } finally {
                        active = null
                    }
                }
            }) {
                for (section in sections) {
                    val label = alphabetLabels[section]
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(label, Modifier.wrapContentHeight(unbounded = true).testTag("alphabet-letter-$label"),
                            fontWeight = if (label == highlight) androidx.compose.ui.text.font.FontWeight.Bold else null,
                            fontSize = if (label == highlight) 13.sp else 10.sp,
                            lineHeight = if (label == highlight) 14.sp else 11.sp, maxLines = 1,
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
}
