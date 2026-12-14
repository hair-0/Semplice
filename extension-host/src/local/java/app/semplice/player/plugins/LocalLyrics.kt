package app.semplice.player.plugins

import app.semplice.player.script.*
import app.semplice.player.playback.parseLyrics
import kotlinx.serialization.json.*

internal class DirectLyrics(private val host:ScriptHost) {
    private suspend fun lookup(title:String,artist:String,duration:Long,translated:Boolean):LyricMatch? {
        val found=host.invoke("online-lyrics","process",buildJsonObject {
            put("task",if(translated) "language" else "online-lyrics")
            putJsonObject("track") {put("title",title);put("artist",artist);put("durationMs",duration)}
        }).jsonObject
        if (found.str("verified")!="true") return null
        val src=LyricSource.entries.firstOrNull { it.name.equals(found.str("source"),true) } ?: return null
        val lines=parseLyrics(found.str("text"))
        val second=parseLyrics(found.str("translation"))
        return LyricMatch(found.str("text").hashCode().toString(),title,artist,src,durationMs=duration,
            rows=if(second.isNotEmpty()) attachTranslatedRows(lines,second) else lines)
    }
    suspend fun bestMatch(title: String, artist: String, duration: Long, allowed: List<LyricSource>): MatchedLyricVersions? =
        lookup(title,artist,duration,false)?.takeIf { it.source in allowed }?.let { MatchedLyricVersions(read(it),true) }
    suspend fun translated(title: String,artist: String,duration:Long) = lookup(title,artist,duration,true)
    fun read(match: LyricMatch) = LyricVersions(match.plain,match.timed,match.rows)
}
