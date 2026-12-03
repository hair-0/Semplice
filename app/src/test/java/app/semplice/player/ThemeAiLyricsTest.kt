package app.semplice.player

import app.semplice.player.ai.AiChange
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.ai.AiTask
import app.semplice.player.ai.MetadataLookupSkill
import app.semplice.player.ai.MusicCandidate
import app.semplice.player.ai.MusicLookup
import app.semplice.player.ai.formattedLyrics
import app.semplice.player.ai.transcriptionAudioExtension
import app.semplice.player.ai.transcriptionLyrics
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricSheet
import app.semplice.player.playback.decodeLyricDraft
import app.semplice.player.playback.encodeLyricDraft
import app.semplice.player.playback.validLyricDraft
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.NeteaseProvider
import app.semplice.player.plugins.PreviewClip
import app.semplice.player.plugins.neteaseAudio
import app.semplice.player.plugins.neteaseMedia
import app.semplice.player.plugins.neteaseResult
import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeAiLyricsTest {
    @Test fun manualDraftRoundTripsTimedAndUntimedLinesAndFindsLastCue() {
        val lines = listOf(LyricLine(null, "未标记"), LyricLine(120, "First"), LyricLine(null, ""),
            LyricLine(1_540, "Last"), LyricLine(1_540, "重复"))
        val encoded = encodeLyricDraft(lines)
        assertEquals(lines, decodeLyricDraft(encoded.decodeToString()))
        val sheet = LyricSheet(lines)
        assertEquals(-1, sheet.activeAt(0))
        assertEquals(1, sheet.activeAt(1_500))
        assertEquals(4, sheet.activeAt(1_540))
        assertEquals(1, sheet.activeAt(200))
        assertFalse(validLyricDraft(lines.reversed()))
        assertThrows(IOException::class.java) { encodeLyricDraft(lines.reversed()) }
    }

    @Test fun lyricFormattingNeverReplacesContentOrInventsTimeCues() {
        val timed = listOf(LyricLine(320, "la  la!"), LyricLine(null, "我 们"))
        assertEquals(listOf(LyricLine(320, "la la!"), LyricLine(null, "我们")),
            formattedLyrics(timed, """["la la!", "我们"]"""))
        assertEquals(AiIssue.PROTOCOL, assertThrows(AiFailure::class.java) {
            formattedLyrics(timed, """["la la! 我们"]""")
        }.issue)
        assertThrows(AiFailure::class.java) { formattedLyrics(timed, """["la la.","我们"]""") }
        val plain = listOf(LyricLine(null, "One two."))
        assertEquals(listOf(LyricLine(null, "One"), LyricLine(null, "two.")),
            formattedLyrics(plain, """["One","two."]"""))
        assertThrows(AiFailure::class.java) { formattedLyrics(plain, """["two.","One"]""") }
    }

    @Test fun nativeTranscriptionResponseIsEditableAndNeverParsedAsLrc() {
        assertEquals("mp3", transcriptionAudioExtension("audio/mpeg", null))
        assertEquals("m4a", transcriptionAudioExtension(null, "Song.M4A"))
        assertEquals("flac", transcriptionAudioExtension("audio/flac", "file.flac"))
        assertNull(transcriptionAudioExtension("audio/x-ms-wma", "file.wma"))
        assertEquals(listOf(LyricLine(null, "[00:13]first"), LyricLine(null, "又一句")),
            transcriptionLyrics("""{"text":"[00:13]first\n又一句"}"""))
        assertThrows(AiFailure::class.java) { transcriptionLyrics("""{"text":" "}""") }
        assertThrows(AiFailure::class.java) { transcriptionLyrics("""{"text":42}""") }
    }

    @Test fun neteaseOnlyAcceptsPublicOrExplicitlyBoundedPlayback() {
        fun row(raw: String) = Json.parseToJsonElement(raw).jsonObject
        val media = "http://m801.music.126.net/song.mp3"
        val full = neteaseAudio(row("""{"code":200,"fee":0,"url":"$media","type":"mp3","freeTrialInfo":null}"""), "12")
        assertEquals("https://m801.music.126.net/song.mp3", full.urls.single().toString())
        assertNull(full.preview)
        val clip = neteaseAudio(row("""{"code":200,"fee":1,"url":"$media","type":"mp3",
            "freeTrialInfo":{"start":5.40,"end":30.75}}"""), "12")
        assertEquals(PreviewClip(5_400L, 30_750L), clip.preview)
        fun restricted(json: String) {
            assertEquals(PluginIssue.RESTRICTED, assertThrows(PluginFailure::class.java) { neteaseAudio(row(json), "12") }.issue)
        }
        restricted("""{"code":200,"fee":1,"url":"$media","type":"mp3","freeTrialInfo":null}""")
        restricted("""{"code":200,"fee":0,"url":"$media","type":"mp3","freeTrialPrivilege":{"cannotListenReason":1}}""")
        restricted("""{"code":200,"fee":0,"url":"$media","type":"mp3","freeTrialInfo":{"start":2,"end":1}}""")
        restricted("""{"code":200,"fee":0,"url":"https://evil-music.126.net.example/song.mp3","type":"mp3"}""")
        assertNull(neteaseMedia("https://user:pw@m801.music.126.net/file"))
        val result = neteaseResult(row("""{"id":12,"name":"Title","dt":123000,"no":4,
            "ar":[{"name":"Artist"}],"al":{"name":"Album","publishTime":978307200000}}"""))!!
        assertEquals("Artist", result.artist)
        assertEquals("Album", result.album)
        assertEquals(4, result.trackNumber)
        assertEquals(2001, result.releaseYear)
        assertEquals(123_000L, result.durationMs)
    }

    @Test fun neteaseSearchAndPlaybackUseSeparateRequestsAndStopWhenDisabled() = runTest {
        var enabled = true
        val seen = java.util.concurrent.CopyOnWriteArrayList<okhttp3.HttpUrl>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            seen += request.url
            val body = when (request.url.encodedPath) {
                "/api/cloudsearch/pc" -> """{"code":200,"result":{"songCount":60,
                    "songs":[{"id":21,"name":"Song","ar":[{"name":"Artist"}],"dt":23456}]}}"""
                "/api/song/detail/" -> """{"code":200,"songs":[{"id":21,"name":"Song","artists":[{"name":"Artist"}]}]}"""
                "/api/song/enhance/player/url" -> """{"code":200,"data":[{"id":21,"code":200,"fee":0,
                    "type":"mp3","url":"https://m2.music.126.net/sample.mp3"}]}"""
                else -> error("Unexpected endpoint")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val source = NeteaseProvider(client, isEnabled = { enabled })
        val second = source.search("  测试歌  ", 2)
        assertEquals("Song", second.results.single().title)
        assertEquals("测试歌", seen.single().queryParameter("s"))
        assertEquals("20", seen.single().queryParameter("offset"))
        assertEquals(3, second.nextPage)
        val item = source.tracks("21").single()
        assertEquals("Artist", item.artist)
        assertEquals("m2.music.126.net", source.resolveAudio(item.id).urls.single().host)
        assertEquals(3, seen.size)
        enabled = false
        assertEquals(PluginIssue.DISABLED, (runCatching { source.resolveAudio(item.id) }.exceptionOrNull() as PluginFailure).issue)
        assertEquals(3, seen.size)
    }

    @Test fun metadataSkillChoosesKnownEvidenceAndRetainsFieldsTheCatalogDidNotFind() = runTest {
        val track = Track("private-id", "content://local/private", title = "name", artist = "Existing",
            album = "Local album", durationMs = 80_000L)
        val tags = TrackTags("Title", "", "")
        val candidate = MusicCandidate(tags, 80_000, "https://musicbrainz.org/recording/verified",
            AiChange.Metadata(tags, 2001, 7), version = "studio")
        val lookup = object : MusicLookup {
            override suspend fun candidates(track: Track, task: AiTask): List<MusicCandidate> {
                assertEquals(AiTask.METADATA, task)
                return listOf(candidate)
            }
            override suspend fun cover(release: String) = error("No cover expected")
        }
        val result = MetadataLookupSkill.run(track, lookup) { system, prompt ->
            assertTrue(system.contains("exact recording"))
            assertTrue(prompt.contains("studio"))
            assertFalse(prompt.contains(track.uri) || prompt.contains(track.id) || prompt.contains(candidate.source))
            "C1"
        }
        assertEquals(AiChange.Metadata(TrackTags("Title", "Existing", "Local album"), 2001, 7), result?.change)
        assertNull(MetadataLookupSkill.run(track, lookup) { _, _ -> "NONE" })
        assertEquals(AiIssue.PROTOCOL, (runCatching {
            MetadataLookupSkill.run(track, lookup) { _, _ -> "C2" }
        }.exceptionOrNull() as AiFailure).issue)
    }
}
