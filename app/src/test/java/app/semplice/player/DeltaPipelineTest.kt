package app.semplice.player

import app.semplice.player.ai.*
import app.semplice.player.design.zoomStep
import app.semplice.player.downloads.*
import app.semplice.player.plugins.*
import app.semplice.player.playback.needsUserRetry
import kotlinx.serialization.json.*
import app.semplice.player.updates.*
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeltaPipelineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val request = Request.Builder().url("https://media.example.com/audio?itag=140").build()

    @Test fun deltaPreviewUpgradesToTheNumberedRelease() {
        val preview = requireNotNull(InstalledVersion.parse("0.1.7-delta"))
        assertTrue(preview.precedes(StableVersion(0, 1, 7)))
        assertFalse(preview.precedes(StableVersion(0, 1, 6)))
        assertNull(InstalledVersion.parse("0.1.7-gamma-delta"))
        assertNull(StableVersion.parse("0.1.7-delta"))
    }

    @Test fun sectionsUseFiveStableZoomStops() {
        assertEquals(0, zoomStep(2, .4f))
        assertEquals(2, zoomStep(2, 1.05f))
        assertEquals(3, zoomStep(2, 1.2f))
        assertEquals(4, zoomStep(3, 2f))
        assertEquals(-1, zoomStep(0, .4f, explore = true))
        assertEquals(5, zoomStep(2, 2f, explore = true))
        assertEquals(2, zoomStep(2, Float.NaN, explore = true))
        assertEquals(.75f, app.semplice.player.design.sectionFactor(-1), 0f)
        assertEquals(1.35f, app.semplice.player.design.sectionFactor(5), 0f)
    }

    @Test fun promptsKeepRequiredContractsAndSeparateTitleFromLyrics() {
        val prompts = PromptSnapshot(mapOf("TITLE" to "Use original names", "COVER" to "Check the year"))
        assertTrue(prompts.text(PromptKind.TITLE, "ja").contains("Use original names"))
        assertTrue(prompts.text(PromptKind.TITLE, "ja").contains("into ja"))
        assertTrue(prompts.text(PromptKind.COVER).contains("candidate ID"))
        assertFalse(prompts.text(PromptKind.TRANSLATE).contains("Use original names"))
        assertFalse(validPrompts(mapOf("UNKNOWN" to "bad")))
        assertFalse(validPrompts(mapOf("COVER" to "x".repeat(4097))))
        assertTrue(validPrompts(prompts.values))
    }

    @Test fun formattingUsesTheVisibleTimingRulesEvenWhenCustomized() {
        val prompt = PromptSnapshot(mapOf("FORMAT" to "Use natural breaks"))
        for (timed in listOf(true, false)) {
            val text = prompt.format(timed)
            assertTrue(text.startsWith("Use natural breaks"))
            assertEquals(timed, text.contains("inside each element"))
            assertEquals(!timed, text.contains("split or combine"))
            assertTrue(PromptKind.FORMAT.contract.contains(text.substringAfter('\n').substringAfter('\n')))
        }
    }

    @Test fun playerHonorsTheProviderStopDecisionEvenWhenMedia3WrapsTheError() {
        for (issue in listOf(PluginIssue.RESTRICTED, PluginIssue.UNAVAILABLE, PluginIssue.DISABLED, PluginIssue.LIMIT))
            assertTrue(needsUserRetry(IOException(PluginFailure(issue))))
        assertTrue(needsUserRetry(PluginFailure(PluginIssue.PROTOCOL, IOException("renderer_gone"))))
        assertFalse(needsUserRetry(PluginFailure(PluginIssue.NETWORK)))
        assertFalse(needsUserRetry(java.net.SocketTimeoutException()))
    }

    @Test fun rangeValidationRejectsOverlapsAndWeakValidators() {
        assertNull(audioRange("bytes 10-20/20", 11))
        assertNull(audioRange("bytes 10-12/20", 2))
        assertEquals(AudioRange(10, 19, 20), audioRange("bytes 10-19/20", 10))
        assertNull(strongAudioTag("W/\"partial\""))
        assertNull(strongAudioTag("\"a\"\n\"b\""))
    }

    private fun Request.audio(bytes: String, range: String?, tag: String = "\"v1\""): Response {
        return Response.Builder().request(this).protocol(Protocol.HTTP_1_1).message("fixture")
            .code(if (range == null) 200 else 206).header("ETag", tag).header("Content-Type", "audio/mp4")
            .apply { if (range != null) header("Content-Range", "bytes $range") }
            .body(bytes.toResponseBody()).build()
    }

    @Test fun workerRestartsFromValidatedOffsetAndNeverPersistsTheUrl() = runBlocking {
        val dir = tmp.newFolder()
        var i = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when (++i) {
                1 -> req.audio("abc", "0-2/6")
                2 -> throw IOException("interrupted")
                else -> {
                    assertEquals("bytes=3-", req.header("Range"))
                    assertEquals("\"v1\"", req.header("If-Range"))
                    req.audio("def", "3-5/6")
                }
            }
        }.build()
        val failed = runCatching { ResumableAudio(dir, "token") { 1L }.fetch(client, request) { _, _ -> } }
        assertTrue(failed.exceptionOrNull() is IOException)
        assertFalse(dir.listFiles()!!.any { it.readText().contains("https://") })
        ResumableAudio(dir, "token") { 1L }.fetch(client, request) { _, _ -> }.use { assertEquals("abcdef", it.body.string()) }
        ResumableAudio.clean(dir, setOf("token"))
        assertTrue(dir.listFiles()!!.isNotEmpty())
        ResumableAudio.clean(dir, emptySet())
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun changedEntityRestartsWithoutConcatenatingDifferentRecordings() = runBlocking {
        var attempt = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when (++attempt) {
                1 -> req.audio("old", "0-2/6")
                2 -> req.audio("end", "3-5/6", "\"new\"")
                else -> {
                    assertNull(req.header("Range"))
                    req.audio("new recording", null)
                }
            }
        }.build()
        ResumableAudio(tmp.newFolder(), "t") { 3L }.fetch(client, request) { _, _ -> }.use {
            assertEquals("new recording", it.body.string())
        }
    }

    @Test fun biliResumeKeepsContentValidationAcrossARefreshedUrl() = runBlocking {
        val dir = tmp.newFolder()
        var attempt = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            when (++attempt) {
                1 -> req.audio("start", "0-4/8")
                2 -> throw IOException("connection interrupted")
                else -> {
                    assertEquals("bytes=5-", req.header("Range"))
                    assertEquals("\"v1\"", req.header("If-Range"))
                    req.audio("end", "5-7/8")
                }
            }
        }.build()
        fun address(host: String) = Request.Builder().url("https://$host.bilivideo.cn/audio.m4s?token=secret").build()
        val part = ResumableAudio(dir, "bili") { 1L }
        assertTrue(runCatching { part.fetch(client, address("a")) { _, _ -> } }.isFailure)
        assertFalse(dir.listFiles()!!.any { "secret" in it.readText() })
        part.fetch(client, address("b")) { _, _ -> }.use { assertEquals("startend", it.body.string()) }
    }

    @Test fun verificationResponseNeverTriggersAnotherRangeRequest() = runBlocking {
        var count = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            count++
            chain.request().audio("", null).newBuilder().code(412).build()
        }.build()
        val error = runCatching { ResumableAudio(tmp.newFolder(), "verify").fetch(client, request) { _, _ -> } }.exceptionOrNull()
        assertEquals(412, (error as AudioHttpError).status)
        assertEquals(1, count)
    }

    @Test fun genericCdnMimeRequiresARecognizedAudioContainer() {
        val file = tmp.newFile()
        file.writeBytes(byteArrayOf(0, 0, 0, 16) + "ftyp".encodeToByteArray())
        assertEquals("audio/mp4", containerMime(file))
        file.writeBytes(byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte(), 0, 0, 0, 0))
        assertEquals("audio/webm", containerMime(file))
        file.writeText("<html>verification</html>")
        assertEquals(DownloadError.INVALID_AUDIO, assertThrows(DownloadFailure::class.java) { containerMime(file) }.kind)
    }

    @Test fun rateLimitExposesRetryAfterWithoutRetryLoop() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            chain.request().audio("", null).newBuilder().code(429).header("Retry-After", "60").build()
        }.build()
        val e = runCatching { ResumableAudio(tmp.newFolder(), "t").fetch(client, request) { _, _ -> } }.exceptionOrNull()
        assertEquals(60000L, (e as AudioHttpError).waitMillis)
    }
}
