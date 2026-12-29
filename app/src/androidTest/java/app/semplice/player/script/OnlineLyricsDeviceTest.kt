package app.semplice.player.script

import android.app.Application
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.MainViewModel
import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.design.Labels
import app.semplice.player.library.Track
import app.semplice.player.playback.SidecarIssue
import app.semplice.player.playback.LyricBaseline
import app.semplice.player.playback.LyricLine
import app.semplice.player.playback.LyricsChanged
import app.semplice.player.playback.LyricsStore
import app.semplice.player.sempliceGraph
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Only the title and artist are shared with the user's example. Audio and timed rows are QA fixtures. */
@RunWith(AndroidJUnit4::class)
class OnlineLyricsDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val graph get() = app.sempliceGraph
    private val inputs get() = app.cacheDir.resolve("qa-input")
    private val restart get() = inputs.resolve("qa-lyrics-restart")
    private val rows = listOf(LyricLine(200L, "第一个校验点"), LyricLine(2250L, "第二个校验点"))

    private suspend fun clean(id: String) {
        require(id.matches(Regex("qa-lyrics-[0-9a-f-]{36}")))
        graph.lyrics.clear(id)
        val records = graph.db.aiRecords()
        records.allChanges().filter { it.track == id }.forEach { records.delete(it.seq) }
        graph.db.library().deleteTrack(id)
        app.cacheDir.resolve("$id.wav").delete()
    }

    private suspend fun verify(id: String) {
        val track = requireNotNull(graph.library.track(id))
        assertEquals("晴天", track.title)
        val loaded = graph.lyrics.load(id, null)
        assertTrue(loaded.imported)
        assertEquals(rows, loaded.lines)
        assertEquals(-1, loaded.activeAt(199))
        assertEquals(0, loaded.activeAt(2249))
        assertEquals(1, loaded.activeAt(2250))
        assertEquals(loaded, LyricsStore(app).load(id, null))
        val visible = graph.languages.sheet(id, track.title, loaded)
        assertEquals(rows.map { it.text }, visible.lines.map { it.text })
    }

    @Test fun appOnlySaveSurvivesMissingFolderAndStaleBilingualPreview(): Unit = runBlocking(Dispatchers.IO) {
        val id = "qa-lyrics-" + UUID.randomUUID()
        val lyrics = LyricsStore(app)
        try {
            val bilingual = rows.map { it.copy(translation = "QA " + it.timeMs) }
            // The boolean describes the companion file. Verify local persistence independently.
            val attempted = lyrics.saveDraftResult(id, bilingual, localOnly = false)
            assertFalse(attempted.mirrored)
            assertEquals(SidecarIssue.ACCESS, attempted.issue)
            assertFalse(lyrics.saveDraft(id, bilingual, localOnly = false))
            val loaded = LyricsStore(app).load(id, null)
            assertEquals(bilingual, loaded.lines)
            assertTrue(loaded.imported)
            val snapshot = LyricBaseline(loaded.lines, null)
            val changed = rows.map { it.copy(translation = "New " + it.timeMs) }
            lyrics.saveDraft(id, changed, snapshot)
            val revision = lyrics.revision.value
            val failure = runCatching { lyrics.saveDraft(id, rows, snapshot) }.exceptionOrNull()
            assertTrue(failure is LyricsChanged)
            assertEquals(revision, lyrics.revision.value)
            assertEquals(changed, LyricsStore(app).load(id, null).lines)
        } finally { lyrics.clear(id) }
    }

    /** Supply the signed ZIP under cache/qa-input. Never install over an existing user's plugin. */
    @Test fun signedLookupPreviewImportAndReload(): Unit = runBlocking(Dispatchers.IO) {
        val plugin = "online-lyrics"
        val zip = inputs.resolve("$plugin-1.0.3.zip")
        assumeTrue(zip.isFile)
        val host = graph.scripts
        val store = host.store
        store.awaitReady()
        val old = store.installed.value.firstOrNull { it.manifest.id == plugin }
        val bytes = zip.readBytes()
        assumeTrue(old == null || old.digest == bytes.packageDigest() && old.readyToRun &&
            old.permissions.containsAll(listOf("library", "lyrics")))
        val models = ViewModelStore()
        val model = withContext(Dispatchers.Main) {
            ViewModelProvider(models, ViewModelProvider.AndroidViewModelFactory(app))[MainViewModel::class.java]
        }
        fun newTrack(): Track {
            val id = "qa-lyrics-" + UUID.randomUUID()
            val wav = app.cacheDir.resolve("$id.wav")
            instrumentation.context.assets.open("audio/qa.wav").use { input ->
                wav.outputStream().use { output -> input.copyTo(output) }
            }
            return Track(id, Uri.fromFile(wav).toString(), title = "晴天", artist = "周杰伦",
                durationMs = 24000L, size = wav.length())
        }
        val chosen = newTrack()
        val other = newTrack()
        var keep = false
        try {
            if (old == null) {
                val zipPreview = store.preview(bytes)
                assertTrue(zipPreview.signed)
                assertEquals(plugin, zipPreview.manifest.id)
                assertEquals("1.0.3", zipPreview.manifest.version)
                store.install(zipPreview, zipPreview.manifest.permissions.toSet(), host.engine::validate)
            }
            val current = store.installed.value.single { it.manifest.id == plugin }
            assertTrue(current.signed)
            graph.db.library().upsertTracks(listOf(chosen, other))
            val reviews = mutableListOf<String>()
            val callbacks = ScriptCallbacks(current, model, Labels(true), { _, text, _, backup ->
                assertFalse(backup)
                reviews.add(text)
                true
            }, { null }, {}, {}, {})
            val fixture = buildJsonObject {
                put("id", 71); put("trackName", chosen.title); put("artistName", chosen.artist)
                put("duration", 24); put("syncedLyrics", "[00:00.20]第一个校验点\n[00:02.25]第二个校验点")
            }
            // Only provider responses are substituted. The page, isolated JS runtime,
            // edit handles, approval path, history and storage are production code.
            suspend fun page(method: String, data: JsonObject): JsonObject {
                val input = buildJsonObject {
                    put("data", data); put("lang", "zh"); put("track", other.asScriptItem())
                    putJsonObject("features") { put("editPreviews", true); put("lyricReceipts", true) }
                }
                val answer = host.engine.invoke(store.source(plugin), method, input.toString()) { api, raw ->
                    val args = Json.parseToJsonElement(raw).jsonObject
                    when (api) {
                        "storage.get" -> """["LRCLIB"]"""
                        "network.request" -> buildJsonObject {
                            assertFalse(chosen.id in args.str("url"))
                            put("status", 200)
                            put("body", if (args.str("url").contains("/api/get/71")) "$fixture" else "[$fixture]")
                        }.toString()
                        else -> callbacks.call(api, args).toString()
                    }
                }
                return Json.parseToJsonElement(answer).jsonObject
            }
            val search = page("lookup", buildJsonObject { put("track", chosen.asScriptItem()) })
            val match = search.array("rows").single().jsonObject.getValue("data").jsonObject
            val preview = page("preview", match)
            val proposal = preview.array("actions").first().jsonObject.getValue("data").jsonObject
            assertEquals(chosen.id, proposal.str("id"))
            assertTrue(proposal.str("previewId").isNotEmpty())
            assertFalse("writeBack" in proposal)
            assertTrue(reviews.isEmpty())
            val revision = model.lyricRevision.value
            val input = buildJsonObject {
                put("data", proposal); put("lang", "zh"); put("track", other.asScriptItem())
            }
            val result = host.invoke(plugin, "save", input, digest = current.digest, callback = callbacks::call).jsonObject
            assertEquals("true", result.str("saved"))
            assertEquals("歌词已保存在 Semplice 中。", result.str("message"))
            assertTrue(reviews.single().contains("晴天 · 周杰伦"))
            assertTrue(reviews.single().contains(rows[1].text))
            assertTrue(model.lyricRevision.value > revision)
            assertTrue(graph.lyrics.load(other.id, null).lines.isEmpty())
            verify(chosen.id)
            val rejected = runCatching { callbacks.call("lyrics.propose", proposal) }.exceptionOrNull()
            assertEquals(AiIssue.CHANGED, (rejected as? AiFailure)?.issue)
            assertEquals(1, reviews.size)
            if (InstrumentationRegistry.getArguments().getString("lyricRestart") == "save") {
                restart.writeText(chosen.id)
                keep = true
            }
        } finally {
            if (!keep) clean(chosen.id)
            clean(other.id)
            if (old == null && store.allowed(plugin, bytes.packageDigest())) store.remove(plugin, clearData = true)
            withContext(Dispatchers.Main) { models.clear() }
        }
    }

    @Test fun coldStartReadsConfirmedLyricsOffline(): Unit = runBlocking(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("lyricRestart") == "verify")
        val id = restart.readText()
        try { verify(id) } finally { clean(id); restart.delete() }
    }
}
