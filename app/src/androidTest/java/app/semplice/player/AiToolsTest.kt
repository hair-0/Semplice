package app.semplice.player

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.ai.AiChange
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.ai.AiLibraryTools
import app.semplice.player.ai.AiProfile
import app.semplice.player.ai.AiProfiles
import app.semplice.player.ai.AiProtocol
import app.semplice.player.ai.AiTask
import app.semplice.player.ai.ModelClient
import app.semplice.player.ai.MusicCandidate
import app.semplice.player.ai.MusicLookup
import app.semplice.player.library.Track
import app.semplice.player.library.TrackTags
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiToolsTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun savedKeyIsEncryptedAndIsNotReusedForAnotherEndpoint() = runBlocking(Dispatchers.IO) {
        val name = "qa-ai-${UUID.randomUUID()}"
        val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val isolated = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String?, mode: Int) = prefs
        }
        val profiles = AiProfiles(isolated)
        val key = "local-test-api-key"
        try {
            val saved = profiles.draft(AiProtocol.OPENAI, "https://example.invalid/v1", "fixture-model", key)
            profiles.save(saved)
            assertTrue(profiles.activeInfo().configured)
            assertEquals(key, profiles.active()?.key)
            assertFalse(prefs.all.toString().contains(key))
            assertFalse(prefs.all.toString().contains("fixture-model"))
            val refused = runCatching {
                profiles.draft(AiProtocol.OPENAI, "https://other.invalid/v1", "fixture-model", "")
            }.exceptionOrNull() as AiFailure
            assertEquals(AiIssue.CONFIGURATION, refused.issue)
            profiles.clear(AiProtocol.OPENAI)
            assertNull(profiles.active())
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    @Test fun bothProtocolsUseRealHttpResponsesAndCancelWithoutApplyingSuggestions() = runBlocking(Dispatchers.IO) {
        val cert = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1").build()
        val serverCert = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(serverCert.sslSocketFactory())
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val transport = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
            val tags = TrackTags("Official title", "Official artist", "Album")
            val candidate = MusicCandidate(tags, 10_000, "https://musicbrainz.org/recording/fixture",
                AiChange.Metadata(tags))
            val lookup = object : MusicLookup {
                override suspend fun candidates(track: Track, task: AiTask) = listOf(candidate)
                override suspend fun cover(release: String): ByteArray = error("No cover requested")
            }
            val tools = AiLibraryTools(AiProfiles(context), lookup, ModelClient(transport))
            val a = AiProfile(AiProtocol.OPENAI, server.url("/v1/").toString(), "fixture-model", "test-only")
            val b = a.copy(protocol = AiProtocol.ANTHROPIC)
            val track = Track("private-id", "content://private/path", title = "Fixture", artist = "QA", durationMs = 10_000)
            server.enqueue(MockResponse.Builder().body("""{"choices":[{"message":{"content":"C1"}}]}""").build())
            assertEquals(candidate, tools.suggest(track, AiTask.METADATA, a))
            val first = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/v1/chat/completions", first.url.encodedPath)
            assertEquals("Bearer test-only", first.headers["Authorization"])
            val body = first.body!!.utf8()
            assertFalse(body.contains("content://"))
            assertFalse(body.contains(track.id))
            assertFalse(body.contains("test-only"))
            assertFalse(body.contains(candidate.source))
            assertTrue(body.contains("duration_ms"))

            server.enqueue(MockResponse.Builder().body("""{"content":[{"type":"text","text":"NONE"}]}""").build())
            assertNull(tools.suggest(track, AiTask.METADATA, b))
            val second = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/v1/messages", second.url.encodedPath)
            assertEquals("test-only", second.headers["x-api-key"])
            assertEquals("2023-06-01", second.headers["anthropic-version"])

            for ((code, issue) in listOf(401 to AiIssue.AUTHENTICATION, 429 to AiIssue.RATE_LIMIT)) {
                server.enqueue(MockResponse.Builder().code(code).build())
                val failure = runCatching { tools.test(b) }.exceptionOrNull() as AiFailure
                assertEquals(issue, failure.issue)
                assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            }
            server.enqueue(MockResponse.Builder().body("""{"choices":[{"message":{"content":"C1"}}]}""")
                .headersDelay(3, TimeUnit.SECONDS).build())
            val pending = async { tools.suggest(track, AiTask.METADATA, a) }
            assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            pending.cancelAndJoin()
            assertTrue(pending.isCancelled)
            assertNull(context.sempliceGraph.library.track(track.id))
        }
    }
}
