package app.semplice.player.playback

import kotlinx.serialization.Serializable

/** Independent word offsets. A backing singer may start before the lead. */
@Serializable
internal data class VocalLayer(val text: String, val timeMs: Long? = null, val endMs: Long? = null,
    val words: List<LyricWord> = emptyList()) {
    fun shifted(delta: Long) = copy(timeMs = timeMs?.plus(delta), endMs = endMs?.plus(delta),
        words = words.map { it.copy(startMs = it.startMs + delta, endMs = it.endMs?.plus(delta)) })
    fun untimed() = copy(timeMs = null, endMs = null, words = emptyList())
    fun valid(): Boolean {
        var cursor = 0
        var at = timeMs ?: 0L
        return text.length in 1..4000 && '\u0000' !in text && at >= 0L && (endMs == null || endMs >= at) &&
            words.all {
                val ok = it.start >= cursor && it.end > it.start && it.end <= text.length &&
                    it.startMs >= at && (it.endMs == null || it.endMs >= it.startMs)
                cursor = it.end
                at = it.endMs ?: it.startMs
                ok
            }
    }
}

@Serializable
internal data class Vocals(
    val singer: String? = null,
    val roman: VocalLayer? = null,
    val kana: VocalLayer? = null,
    val backing: VocalLayer? = null,
    val backingTranslation: VocalLayer? = null,
    val backingRoman: VocalLayer? = null,
    val translated: VocalLayer? = null
) {
    val layers get() = listOfNotNull(roman, kana, backing, backingTranslation, backingRoman, translated)
    fun adjusted(delta: Long?) : Vocals {
        fun VocalLayer.adjust() = if (delta == null) untimed() else shifted(delta)
        return copy(roman = roman?.adjust(), kana = kana?.adjust(), backing = backing?.adjust(),
            backingTranslation = backingTranslation?.adjust(), backingRoman = backingRoman?.adjust(), translated = translated?.adjust())
    }
}
