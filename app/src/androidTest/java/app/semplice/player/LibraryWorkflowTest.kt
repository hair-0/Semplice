package app.semplice.player

import android.app.Application
import android.content.ContextWrapper
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.ai.*
import app.semplice.player.data.*
import app.semplice.player.library.*
import app.semplice.player.playback.*
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryWorkflowTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as Application
    private val graph get() = app.sempliceGraph
    private val dao get() = graph.db.workflows()
    private val model by lazy { MainViewModel(app) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val fixtures = mutableListOf<Track>()
    private var wasEnabled = false
    private var writeTags = false
    private var owned = false
    private val heard = listOf(LyricLine(500, "first line"), LyricLine(2000, "second line"))
    private var calls = 0
    private var audioCalls = 0
    private val lookup = object : MusicLookup {
        override suspend fun candidates(track: Track, task: AiTask): List<MusicCandidate> {
            calls++
            val tags = TrackTags(track.title, track.artist, "Verified album")
            val change = if (task == AiTask.COVER) AiChange.Cover("test-cover") else AiChange.Metadata(tags, 2001, 2)
            val match = MusicCandidate(tags, track.durationMs, "https://example.invalid/recording", change)
            return if (track.title == "Ambiguous") listOf(match, match.copy(tags = tags.copy(album = "Other album"))) else listOf(match)
        }
        override suspend fun cover(release: String): ByteArray = ByteArrayOutputStream().use { data ->
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, data)
            data.toByteArray()
        }
    }

    @Before fun setup() = runBlocking {
        assumeTrue(dao.current() == null)
        wasEnabled = model.aiEnabled.value
        writeTags = graph.settings.settings.first().writeFileTags
        owned = true
        graph.aiTools.profiles.setEnabled(true)
        graph.settings.setWriteFileTags(false)
    }
    @After fun clean() = runBlocking {
        scope.cancel()
        if (owned) {
            dao.clear()
            fixtures.forEach { track ->
                graph.lyrics.clear(track.id)
                graph.covers.clearOverride(track.id)
                graph.db.openHelper.writableDatabase.execSQL("DELETE FROM tracks WHERE id=?", arrayOf(track.id))
                graph.db.openHelper.writableDatabase.execSQL("DELETE FROM metadata_overrides WHERE trackId=?", arrayOf(track.id))
                graph.db.organizing().deleteRecordingDetails(track.id)
                app.contentResolver.delete(Uri.parse(track.uri), null, null)
            }
            graph.settings.setWriteFileTags(writeTags)
            graph.aiTools.profiles.setEnabled(wasEnabled)
        }
    }

    private suspend fun song(title: String): Track {
        val id = UUID.randomUUID().toString()
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "workflow-$id.mp3")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg")
            put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Semplice-QA/")
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(app.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values))
        app.contentResolver.openOutputStream(uri)!!.use { out -> instrumentation.context.assets.open("audio/qa.mp3").use { it.copyTo(out) } }
        values.clear()
        values.put(MediaStore.Audio.Media.IS_PENDING, 0)
        app.contentResolver.update(uri, values, null, null)
        val track = Track(id, uri.toString(), ownedByApp = true, title = title, artist = "Unit", durationMs = 10_000)
        graph.db.library().upsertTracks(listOf(track))
        fixtures.add(track)
        return track
    }
    private fun digest(track: Track) = app.contentResolver.openInputStream(Uri.parse(track.uri))!!.use {
        MessageDigest.getInstance("SHA-256").digest(it.readBytes()).toHexString()
    }

    private fun runner(search: suspend (Track) -> List<LyricLine>? = { heard }) =
        WorkflowRunner(model, graph.db, graph.settings, scope, AiLibraryTools(graph.aiTools.profiles, lookup),
            searchLyrics = { track -> search(track)?.let { MatchedLyrics(it, true) } },
            transcribe = { audioCalls++; heard }).also { it.visible(true) }

    private suspend fun idle(runner: WorkflowRunner) {
        withTimeout(25_000L) { runner.running.first { !it } }
    }

    @Test fun manualWorkflowPreviewsOncePerSongAndProtectsDependentResultsAndFiles() = runBlocking {
        val first = song("First")
        val second = song("Second")
        graph.settings.setWriteFileTags(true)
        val seenAlbums = mutableListOf<String>()
        val runner = runner { track -> seenAlbums.add(track.album); heard }
        val recipe = WorkflowRecipe("qa", "Lyrics", listOf(WorkflowStep.METADATA, WorkflowStep.SEARCH, WorkflowStep.TRANSCRIBE))
        fun fileTitle() = android.media.MediaMetadataRetriever().use {
            it.setDataSource(app, Uri.parse(first.uri))
            it.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)
        }
        val originalFileTitle = fileTitle()
        val bytes = digest(first)
        runner.start(recipe, listOf(first.id, second.id), true)
        idle(runner)
        assertEquals(listOf("Verified album"), seenAlbums)
        assertEquals("REVIEW", dao.item(first.id)?.stage)
        assertEquals("PENDING", dao.item(second.id)?.stage)
        assertEquals(bytes, digest(first))
        assertEquals("", graph.library.track(first.id)?.album)
        assertTrue(graph.lyrics.load(first.id, null).lines.isEmpty())
        assertEquals(0, audioCalls)
        // Declining the album also excludes lyrics fetched with that album in the draft.
        runner.approve(first.id, setOf(DraftField.LYRICS, DraftField.YEAR))
        idle(runner)
        assertEquals("", graph.library.track(first.id)?.album)
        assertTrue(graph.lyrics.load(first.id, null).lines.isEmpty())
        assertEquals(originalFileTitle, fileTitle())
        assertEquals(2001, graph.db.organizing().recordingDetailsNow(first.id)?.releaseYear)
        assertEquals("REVIEW", dao.item(second.id)?.stage)
        graph.library.saveMetadata(second.id, second.tags().copy(artist = "My edit"))
        runner.approve(second.id, requireNotNull(dao.draft(second.id)).fields())
        idle(runner)
        assertEquals("CHANGED", dao.item(second.id)?.message)
        assertEquals("My edit", graph.library.track(second.id)?.artist)
        assertTrue(graph.lyrics.load(second.id, null).lines.isEmpty())
    }

    @Test fun automaticModeLeavesAmbiguousMatchesForReviewAndHonorsExistingTagsAndLyrics() = runBlocking {
        val ambiguous = song("Ambiguous")
        val protected = song("Hand edited")
        graph.library.saveMetadata(protected.id, protected.tags().copy(artist = "My artist"))
        graph.lyrics.saveDraft(protected.id, heard)
        val clean = song("Reliable")
        val runner = runner()
        val recipe = WorkflowRecipe("qa", "Automatic", listOf(WorkflowStep.METADATA, WorkflowStep.SEARCH), manual = false)
        runner.start(recipe, listOf(ambiguous.id, protected.id, clean.id), false)
        idle(runner)
        assertEquals("REVIEW", dao.item(ambiguous.id)?.stage)
        assertEquals("REVIEW", dao.item(protected.id)?.stage)
        assertEquals("My artist", graph.library.track(protected.id)?.artist)
        assertEquals(heard, graph.lyrics.load(protected.id, null).lines)
        assertEquals("DONE", dao.item(clean.id)?.stage)
        assertEquals("Verified album", graph.library.track(clean.id)?.album)
        assertEquals(heard, graph.lyrics.load(clean.id, null).lines)
    }

    @Test fun formatAlignTranslateAndArtworkUseTheStagedLyricsAndPreserveOriginalUntilApproval() = runBlocking {
        val track = song("Orbit")
        val prefName = "test-workflow-" + UUID.randomUUID()
        val context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String?, mode: Int) = app.getSharedPreferences(prefName, mode)
        }
        val profiles = AiProfiles(context)
        try {
            profiles.setEnabled(true)
            profiles.save(profiles.draft(AiProtocol.OPENAI, "https://example.invalid/v1", "fixture", "fixture-only"))
            profiles.prompts.set(PromptKind.TITLE, "QA title instructions")
            profiles.prompts.set(PromptKind.TRANSLATE, "QA lyric instructions")
            val payloads = mutableListOf<String>()
            var requests = 0
            val transport = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                val buffer = okio.Buffer()
                requireNotNull(chain.request().body).writeTo(buffer)
                payloads += buffer.readUtf8()
                val result = if (requests++ == 0) Json.encodeToString(listOf("first line", "second line"))
                    else if (requests == 2) """[{"id":-1,"text":"軌道"}]"""
                    else """[{"id":1,"text":"次"},{"id":0,"text":"最初"}]"""
                val body = org.json.JSONObject().put("choices", org.json.JSONArray().put(org.json.JSONObject()
                    .put("message", org.json.JSONObject().put("content", result))))
                okhttp3.Response.Builder().request(chain.request()).code(200).message("OK").protocol(okhttp3.Protocol.HTTP_1_1)
                    .body(body.toString().toResponseBody("application/json".toMediaType())).build()
            }.build()
            val tools = AiLibraryTools(profiles, lookup, ModelClient(transport))
            val runner = WorkflowRunner(model, graph.db, graph.settings, scope, tools,
                searchLyrics = { MatchedLyrics(listOf(LyricLine(null, "first line second line")), true) },
                transcribe = { audioCalls++; heard })
            runner.visible(true)
            val steps = listOf(WorkflowStep.SEARCH, WorkflowStep.FORMAT, WorkflowStep.ALIGN, WorkflowStep.LANGUAGE, WorkflowStep.COVER)
            val destination = profiles.activeInfo().translationDestination
            model.languages.rememberConsent(destination)
            runner.start(WorkflowRecipe("qa", "Aligned translation", steps, language = WorkflowLanguage.JAPANESE,
                translationDestination = destination), listOf(track.id), true)
            idle(runner)
            // Even a legacy grant and an old saved endpoint cannot authorize this song.
            assertEquals("PROBLEM", dao.item(track.id)?.stage)
            assertEquals("CONFIGURATION", dao.item(track.id)?.message)
            assertEquals(1, requests)
            profiles.prompts.set(PromptKind.TITLE, "Modified after start")
            runner.retry(track.id, destination)
            idle(runner)
            val draft = requireNotNull(dao.draft(track.id))
            assertEquals("REVIEW", dao.item(track.id)?.stage)
            assertEquals(heard, draft.lines)
            assertEquals(listOf("軌道", "最初", "次"), draft.translated)
            assertNotNull(draft.cover)
            assertFalse(graph.covers.hasOverride(track.id))
            assertNull(graph.languages.own(track.id))
            assertEquals(3, requests)
            assertTrue(payloads[1].contains("QA title instructions"))
            assertFalse(payloads[1].contains("QA lyric instructions"))
            assertTrue(payloads[2].contains("QA lyric instructions"))
            assertFalse(payloads[2].contains("QA title instructions"))
            assertEquals(1, audioCalls)
            runner.approve(track.id, draft.fields())
            idle(runner)
            assertEquals("DONE", dao.item(track.id)?.stage)
            assertTrue(graph.covers.hasOverride(track.id))
            assertEquals("軌道", graph.languages.title(track.id, track.title))
            assertEquals(heard, graph.lyrics.load(track.id, null).lines)
            assertEquals(listOf("最初", "次"), graph.languages.sheet(track.id, track.title, graph.lyrics.load(track.id, null)).lines.map { it.text })
            profiles.save(profiles.draft(AiProtocol.OPENAI, "https://other.invalid/v1", "fixture", "other-key"))
            // Cached and aligned text stays available offline, even when the service is different.
            assertEquals(draft.translated, tools.translateForBatch(model.languages, track.id, track.title,
                heard, TextLanguage.JAPANESE, null))
            assertEquals(listOf("空の色", "あおい"), tools.translateForBatch(model.languages, "local-native", "空の色",
                listOf(LyricLine(0, "あおい")), TextLanguage.JAPANESE, null))
            val changed = runCatching {
                tools.translateForBatch(model.languages, track.id, track.title, heard + LyricLine(3100, "new"),
                    TextLanguage.JAPANESE, destination)
            }.exceptionOrNull()
            assertEquals(AiIssue.CONFIGURATION, (changed as? AiFailure)?.issue)
            assertEquals(3, requests)
        } finally {
            graph.languages.choose(track.id, null)
            app.deleteSharedPreferences(prefName)
        }
    }

    @Test fun backgroundAndProcessRestartResumeAtTheNextStepWithoutRequestingLyricsAgain() = runBlocking {
        val track = song("Resume")
        val started = CompletableDeferred<Unit>()
        val returned = CompletableDeferred<Unit>()
        val first = runner { started.complete(Unit); returned.await(); heard }
        val recipe = WorkflowRecipe("qa", "Resume", listOf(WorkflowStep.SEARCH, WorkflowStep.METADATA), manual = false)
        first.start(recipe, listOf(track.id), false)
        withTimeout(20_000) { started.await() }
        first.visible(false)
        returned.complete(Unit)
        idle(first)
        assertEquals(1, dao.item(track.id)?.step)
        assertEquals(0, calls)
        assertTrue(graph.lyrics.load(track.id, null).lines.isEmpty())
        val recreated = runner { error("Completed search must not repeat") }
        recreated.resume()
        idle(recreated)
        assertEquals(1, calls)
        assertEquals("DONE", dao.item(track.id)?.stage)
        assertEquals(heard, graph.lyrics.load(track.id, null).lines)
    }

    @Test fun uncertainTranscriptionRequiresExplicitRetryAndRateLimitKeepsCompletedSteps() = runBlocking {
        val track = song("Interrupted")
        val recipe = WorkflowRecipe("test", "Transcribe", listOf(WorkflowStep.TRANSCRIBE))
        dao.start(WorkflowBatch(recipe = Json.encodeToString(recipe), audioConsent = true),
            listOf(WorkflowItem(track.id, 0, track.title, inFlight = "TRANSCRIBE")))
        val runner = runner()
        runner.resume()
        idle(runner)
        assertEquals("PROBLEM", dao.item(track.id)?.stage)
        assertEquals(0, audioCalls)
        runner.retry(track.id)
        idle(runner)
        assertEquals(1, audioCalls)
        assertEquals("REVIEW", dao.item(track.id)?.stage)
        runner.skip(track.id)
        idle(runner)
        runner.discard()
        idle(runner)
        var attempts = 0
        val limited = runner { if (++attempts == 1) throw AiFailure(AiIssue.RATE_LIMIT) else heard }
        limited.start(recipe.copy(steps = listOf(WorkflowStep.METADATA, WorkflowStep.SEARCH)), listOf(track.id), false)
        idle(limited)
        assertEquals("RATE_LIMIT", dao.item(track.id)?.message)
        limited.retry(track.id)
        idle(limited)
        assertEquals(1, calls)
        assertEquals(2, attempts)
        assertEquals("REVIEW", dao.item(track.id)?.stage)
    }
}
