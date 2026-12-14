package app.semplice.player.plugins

import app.semplice.player.playback.LyricLine
import java.io.IOException

internal enum class LyricSource(val label: String) { LRCLIB("LRCLIB"), KUGOU("KuGou"), QQ("QQ Music"), AMLL("AMLL") }

internal data class LyricMatch(val id: String, val title: String, val artist: String, val source: LyricSource,
    val key: String = "", val plain: String = "", val timed: String = "", val durationMs: Long = 0,
    val rows: List<LyricLine>? = null)
internal data class LyricVersions(val plain: String, val timed: String, val rows: List<LyricLine>? = null)
internal data class MatchedLyricVersions(val versions: LyricVersions, val verified: Boolean)
internal class LyricsRateLimit : IOException()
