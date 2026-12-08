package app.semplice.player.ai

import app.semplice.player.playback.LyricLine
import java.text.Normalizer
import java.util.Locale

/** Match forward through real audio cues. Unmatched lines retain their original timing. */
internal fun alignToRecording(original: List<LyricLine>, transcript: List<LyricLine>): List<LyricLine> {
    fun normalize(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
    fun tokens(text: String) = text.windowed(2).toSet()
    val cues = transcript.mapNotNull { line -> line.timeMs?.let { it to normalize(line.text) } }
        .filter { it.second.isNotEmpty() }.sortedBy { it.first }
    var cursor = 0
    return original.map { line ->
        val goal = normalize(line.text)
        val target = tokens(goal)
        val existing = line.timeMs
        if (existing != null) {
            while (cursor < cues.size && cues[cursor].first <= existing) cursor++
            line
        } else {
            val best = (cursor until minOf(cursor + 24, cues.size)).map { i ->
                val phrase = cues[i].second
                val tokens = tokens(phrase)
                val score = if (phrase == goal) 1.0 else if (target.isEmpty()) 0.0
                    else 2.0 * target.intersect(tokens).size / (target.size + tokens.size)
                i to score
            }.maxByOrNull { it.second }
            if (best == null || best.second < .68) line else {
                cursor = best.first + 1
                line.copy(timeMs = cues[best.first].first)
            }
        }
    }
}
