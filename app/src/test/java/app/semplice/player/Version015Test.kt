package app.semplice.player

import app.semplice.player.ai.*
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.playback.*
import app.semplice.player.plugins.*
import app.semplice.player.updates.*
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class Version015Test {
    @Test fun officialTagSelectsTheDeviceAbiWhenUniversalIsAbsent() {
        val name = "Semplice-0.1.5-arm64-v8a.apk"
        val document = """{"tag_name":"v0.1.5","draft":false,"prerelease":false,"assets":[{"state":"uploaded","name":"$name","size":100,
            "browser_download_url":"https://github.com/hair-0/Semplice/releases/download/v0.1.5/$name"}]}"""
        val sums = mapOf(name to "af".repeat(32))
        val old = checkNotNull(InstalledVersion.parse("0.1.4"))
        val offer = (readRelease(document, old, abis = listOf("arm64-v8a"), checksums = sums) as ReleaseCheck.Available).offer
        assertEquals(name, offer.download.pathSegments.last())
        assertEquals(ReleaseCheck.Current, readRelease(document, checkNotNull(InstalledVersion.parse("0.1.5"))))
        assertEquals(UpdateIssue.INCOMPATIBLE, assertThrows(UpdateFailure::class.java) {
            readRelease(document, old, abis = listOf("x86"))
        }.issue)
    }

    @Test fun officialWebFallbackAssociatesChecksumWithItsOwnAsset() {
        val hash = "de".repeat(32)
        val repo = "https://github.com/hair-0/Semplice/releases/".toHttpUrl()
        val html = """<li><a href="/hair-0/Semplice/releases/download/v0.1.5/Semplice-0.1.5.apk">pkg</a>
            <span>sha256:$hash</span></li><li><a href="https://example.com/evil.apk">x</a></li>"""
        assertEquals(hash, webAssets(html, repo, "v0.1.5").getValue("Semplice-0.1.5.apk").second)
        assertTrue(webAssets(html, repo, "v0.1.4").isEmpty())
    }

    @Test fun ttmlKeepsWordCuesAsLinesAndDropsBackgroundText() {
        val xml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:m="urn:test"><body><div>
            <p begin="00:01.250"><span>First </span><span>line</span><span m:role="x-translation">译文</span></p>
            <p><span begin="2.75s">Second</span></p></div></body></tt>"""
        assertEquals(listOf(LyricLine(1250, "First line", translation = "译文"), LyricLine(2750, "Second")), parseLyrics(xml))
        assertEquals(listOf(LyricLine(1250, "First line", translation = "译文"), LyricLine(2750, "Second")), parseLyrics(timedText(xml)))
        assertThrows(IllegalArgumentException::class.java) { timedText("<!DOCTYPE tt><tt/>") }
    }

    @Test fun onlyRealRecognizedCuesAreAppliedAndRepeatedLinesRemainOrdered() {
        val heard = transcriptionLyrics("""{"segments":[{"start":1.25,"text":"one line"},{"start":4,"text":"one line"}]}""")
        assertEquals(listOf(1250L, null, 4000L), alignToRecording(listOf("One line!", "Different words", "One line!")
            .map { LyricLine(null, it) }, heard).map { it.timeMs })
        assertThrows(AiFailure::class.java) { formattedLyrics(heard, """{"segments":[{"start":0,"text":"wrong"}]}""") }
    }

    @Test fun publicAudioRequiresARealAudioFormatAndAnAllowedHost() {
        val reply = Json.parseToJsonElement("""{"streamingData":{"adaptiveFormats":[
          {"mimeType":"audio/mp4","url":"https://r1.googlevideo.com/videoplayback","drmFamilies":[]},
          {"mimeType":"audio/mp4","url":"https://r1.googlevideo.com/protected","drmFamilies":["widevine"]},
          {"mimeType":"audio/mp4","url":"https://googlevideo.com.example.org/a"},
          {"mimeType":"video/mp4","url":"https://r1.googlevideo.com/video"}]}}""").jsonObject
        assertEquals(listOf("r1.googlevideo.com"), audioUrls(reply).map { it.host })
        assertEquals(emptyList<Any>(), audioUrls(JsonObject(emptyMap())))
        val parsed = embeddedYoutubeObject("""var ytInitialData = {"title":"braces } inside"};""", "ytInitialData")
        assertEquals("braces } inside", parsed?.get("title")?.jsonPrimitive?.content)
    }

    @Test fun defaultUnprocessedStereoAudioLeadsSurroundDubAndProcessedVariants() {
        val reply = Json.parseToJsonElement("""{"streamingData":{"adaptiveFormats":[
          {"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","audioChannels":6,"bitrate":390000,"url":"https://r1.googlevideo.com/surround"},
          {"mimeType":"audio/mp4","audioChannels":2,"bitrate":192000,"isDrc":true,"url":"https://r1.googlevideo.com/drc"},
          {"mimeType":"audio/mp4","audioChannels":2,"bitrate":128000,"url":"https://r1.googlevideo.com/stereo"},
          {"mimeType":"audio/mp4","audioChannels":2,"bitrate":256000,"audioTrack":{"audioIsDefault":false},"url":"https://r1.googlevideo.com/dub"}
        ]}}""").jsonObject
        assertEquals(listOf("/stereo", "/drc", "/surround", "/dub"), audioUrls(reply).map { it.encodedPath })
    }

    @Test fun ambiguousRecordingsAreNeverAutomaticallyWritten() {
        val track = Track("song", "content://fixture/1", title = "01 Artist - Name.mp3", durationMs = 150000)
        fun item(album: String) = TrackTags("Name", "Artist", album).let { MusicCandidate(it, 150010, "https://example.org", AiChange.Metadata(it)) }
        assertNotNull(reliableMatch(track, listOf(item("Studio"))))
        assertNull(reliableMatch(track, listOf(item("Studio"), item("Compilation"))))
        val unnamed = Track("song", "content://fixture/2", title = "Name", durationMs = 150000)
        val release = item("Studio")
        val sameCatalogue = listOf(release, release.copy(source = "https://example.org/another-track"))
        assertNull(reliableMatch(unnamed, sameCatalogue))
        val independent = sameCatalogue + release.copy(source = "https://second.example/track")
        assertNotNull(reliableMatch(unnamed, independent))
        assertNull(reliableMatch(unnamed.copy(artist = "Different artist"), independent))
    }
}
