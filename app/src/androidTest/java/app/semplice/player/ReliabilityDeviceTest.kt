package app.semplice.player

import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.DiscoverModule
import app.semplice.player.data.ListeningDay
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.design.bundledChineseFont
import app.semplice.player.downloads.DownloadError
import app.semplice.player.downloads.DownloadStage
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.plugins.PublicSabr
import app.semplice.player.plugins.PluginFailure
import app.semplice.player.plugins.PluginIssue
import app.semplice.player.plugins.YouTubeProvider
import app.semplice.player.plugins.youtubeTrackId
import app.semplice.player.playback.EffectSettings
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReliabilityDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val graph get() = context.sempliceGraph

    @Test fun savedConfigurationRoundTripsExploreAndRejectsAnInvalidArchiveWithoutChanges() = runBlocking(Dispatchers.IO) {
        val prefs = graph.settings
        val files = List(3) { File.createTempFile("qa-archive-", ".zip", context.cacheDir) }
        val original = prefs.exportValues()
        graph.archive.export(Uri.fromFile(files[0]))
        try {
            prefs.setFontPercent(130)
            prefs.setModules(DiscoverModule.entries.reversed(), setOf(DiscoverModule.YOUTUBE))
            prefs.setYoutubeEnabled(true)
            val curve = EffectSettings(enabled = true, levels = mapOf(60_000 to 350))
            graph.effects.restoreSettings(curve)
            val expected = prefs.exportValues()
            graph.archive.export(Uri.fromFile(files[1]))
            prefs.setFontPercent(95)
            prefs.setYoutubeEnabled(false)
            graph.effects.restoreSettings(EffectSettings())
            val changed = prefs.exportValues()
            ZipOutputStream(files[2].outputStream()).use {
                it.putNextEntry(ZipEntry("../manifest.json")); it.write("{}".toByteArray()); it.closeEntry()
            }
            assertTrue(runCatching { graph.archive.restore(Uri.fromFile(files[2])) }.isFailure)
            assertEquals(changed, prefs.exportValues())
            // The manifest and its local ZIP entry are intact, but the copy lost its directory footer.
            files[1].copyTo(files[2], overwrite = true)
            java.io.RandomAccessFile(files[2], "rw").use { it.setLength(it.length() - 22) }
            assertTrue(runCatching { graph.archive.restore(Uri.fromFile(files[2])) }.isFailure)
            assertEquals(changed, prefs.exportValues())
            graph.archive.restore(Uri.fromFile(files[1]))
            assertEquals(expected, prefs.exportValues())
            assertEquals(curve, graph.effects.snapshot())
            assertNull(prefs.pendingProfiles())
            // v1 did not carry equalizer settings. Importing it must retain this device's current curve.
            ZipFile(files[1]).use { source ->
                ZipOutputStream(files[2].outputStream()).use { dest ->
                    for (entry in source.entries()) {
                        dest.putNextEntry(ZipEntry(entry.name))
                        source.getInputStream(entry).use { input ->
                            if (entry.name == "manifest.json") {
                                val manifest = org.json.JSONObject(input.bufferedReader().readText())
                                manifest.put("version", 1)
                                manifest.remove("effects")
                                dest.write(manifest.toString().toByteArray())
                            } else input.copyTo(dest)
                        }
                        dest.closeEntry()
                    }
                }
            }
            graph.effects.restoreSettings(EffectSettings(bass = 150))
            graph.archive.restore(Uri.fromFile(files[2]))
            assertEquals(EffectSettings(bass = 150), graph.effects.snapshot())
        } finally {
            try { graph.archive.restore(Uri.fromFile(files[0])); assertEquals(original, prefs.exportValues()) }
            finally { files.forEach(File::delete) }
        }
    }

    @Test fun replayedListeningCheckpointsDoNotInflateTotalsAndDateRangesAreInclusive() = runBlocking(Dispatchers.IO) {
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        try {
            val dao = db.listening()
            val one = ListeningDay("round1", 100, "track1", "Song", "Artist", "Album", 21000, 0)
            dao.save(one)
            repeat(2) { dao.save(one.copy(elapsed = 33000, plays = 1)) }
            dao.save(one.copy(day = 101, elapsed = 12000))
            dao.save(one.copy(roundId = "round2", day = 102, mediaId = "track2", title = "Another", elapsed = 18000, plays = 1))
            val total = dao.totals(100, "artist").first().single()
            assertEquals(63000L, total.elapsed)
            assertEquals(2, total.plays)
            assertEquals(2, dao.totals(101, "day").first().size)
            assertEquals(2, dao.totals(100, "track").first().size)
        } finally { db.close() }
    }

    @Test fun hidingSurvivesRefreshAndApprovedDeletionOnlyRemovesTheSelectedFile() = runBlocking(Dispatchers.IO) {
        val collection = android.provider.MediaStore.Audio.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val resolver = context.contentResolver
        val uris = mutableListOf<Uri>()
        val token = java.util.UUID.randomUUID().toString()
        try {
            val tracks = (1..2).map { n ->
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, "Semplice recovery ${java.util.UUID.randomUUID()}-$n.m4a")
                    put(android.provider.MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, "Music/Semplice-QA/")
                    put(android.provider.MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val uri = requireNotNull(resolver.insert(collection, values)); uris.add(uri)
                requireNotNull(resolver.openOutputStream(uri)).use { out ->
                    instrumentation.context.assets.open("audio/qa.m4a").use { it.copyTo(out) }
                }
                values.clear(); values.put(android.provider.MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                graph.library.indexPublished(uri)
            }
            val (one, two) = tracks
            val download = DownloadTask("plugin:youtube", token, one.title, "", "", "audio/mp4", token,
                stage = DownloadStage.COMPLETE.name, trackKey = one.id, pendingUri = uris.first().toString(), updatedAt = 0)
            val dao = graph.db.downloads()
            dao.save(download)
            graph.library.hideTrack(one)
            graph.library.refreshNow()
            assertFalse(requireNotNull(graph.library.track(one.id)).available)
            assertEquals(DownloadStage.COMPLETE, dao.get(download.sourceId, token)?.state)
            requireNotNull(resolver.openFileDescriptor(uris.first(), "r")).use { assertTrue(it.statSize > 0) }
            graph.library.restoreHidden(graph.library.hiddenSongs.first().single { it.id == one.id })
            assertTrue(requireNotNull(graph.library.track(one.id)).available)
            assertNull(app.semplice.player.library.SongFiles(context, graph.library).delete(one))
            uris.removeAt(0)
            assertNull(graph.library.track(one.id))
            assertEquals(DownloadError.FILE_REMOVED.name, dao.get(download.sourceId, token)?.error)
            // Simulate the stale completed record left behind by older builds.
            dao.save(download)
            graph.downloads.reconcilePluginDownloads()
            val removed = requireNotNull(dao.get(download.sourceId, token))
            assertEquals(DownloadError.FILE_REMOVED.name, removed.error)
            assertNull(removed.pendingUri)
            assertNull(removed.trackKey)
            assertTrue(requireNotNull(graph.library.track(two.id)).available)
            requireNotNull(resolver.openFileDescriptor(uris.last(), "r")).use { assertTrue(it.statSize > 0) }
        } finally {
            graph.db.downloads().deleteRecord(token)
            for (uri in uris) resolver.delete(uri, null, null)
        }
    }

    @Test fun sleepTimerUsesElapsedTimeAndRestoresItsDeadlineForTheSameBoot() {
        val timer = app.semplice.player.playback.SleepTimer(context)
        try {
            val before = android.os.SystemClock.elapsedRealtime()
            timer.set(15)
            val after = android.os.SystemClock.elapsedRealtime()
            assertTrue(timer.deadline.value in before + 900000..after + 900000)
            assertEquals(timer.deadline.value, app.semplice.player.playback.SleepTimer(context).deadline.value)
            timer.set(-1)
            assertEquals(-1L, timer.deadline.value)
        } finally { timer.set(0) }
    }

    @Test fun bothCompressedChineseFontsLoadFromApkWithoutANetworkConnection() {
        for (key in listOf("notoSans", "notoSerif")) {
            val face = bundledChineseFont(context, key)
            assertSame(face, bundledChineseFont(context, key))
        }
    }

    @Test fun publicSabrResponseProducesTheOriginalOfflineAudioOnAndroid() = runBlocking(Dispatchers.IO) {
        val id = "QaAudio0001"
        val payload = instrumentation.context.assets.open("audio/qa-audio.ump").use { it.readBytes() }
        val file = File(context.cacheDir, "youtube-audio/$id-140.m4a")
        file.delete()
        var requests = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.method == "POST" && request.body!!.contentLength() > 0)
            val reply = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            when (++requests) {
                1 -> {
                    check(request.url.host == "fixture.googlevideo.com")
                    reply.code(307).message("Temporary Redirect").header("Location", "https://relay.googlevideo.com/stream")
                        .body("".toResponseBody()).build()
                }
                2 -> {
                    check(request.url.host == "relay.googlevideo.com")
                    reply.code(200).message("OK").header("Content-Type", "application/vnd.yt-ump")
                        .body(payload.toResponseBody("application/vnd.yt-ump".toMediaType())).build()
                }
                else -> error("Unexpected request after cache handoff")
            }
        }.build()
        val player = Json.parseToJsonElement("""{"streamingData":{"serverAbrStreamingUrl":"https://fixture.googlevideo.com/videoplayback",
            "adaptiveFormats":[{"itag":140,"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":128000,"audioQuality":"AUDIO_QUALITY_MEDIUM","lastModified":"1","audioSampleRate":"44100","audioChannels":2,"approxDurationMs":"7000"}]},
            "playerConfig":{"mediaCommonConfig":{"mediaUstreamerRequestConfig":{"videoPlaybackUstreamerConfig":"AA=="}}}}""").jsonObject
        try {
            val source = PublicSabr(context, graph.diagnostics, http)
            // Software-only emulators can spend over 30 s starting Chromium on a cold system.
            val timeoutMs = InstrumentationRegistry.getArguments().getString("sabrTestTimeoutMs")
                ?.toLongOrNull()?.coerceIn(30_000L, 180_000L) ?: 30_000L
            val received = withTimeout(timeoutMs) { source.audio(id, player, "1.0") }
            assertEquals(2, requests)
            val expected = instrumentation.context.assets.open("audio/qa.m4a").use { it.readBytes() }
            assertArrayEquals(expected, requireNotNull(received.localAudio).readBytes())
            assertEquals(file, source.audio(id, player, "1.0").localAudio)
            assertEquals(2, requests)
            val pluginId = requireNotNull(youtubeTrackId(id, id))
            val offline = OkHttpClient.Builder().addInterceptor { error("Watch page requested for cached media") }.build()
            assertEquals(file, YouTubeProvider({ true }, offline, source).resolveAudio(pluginId).localAudio)
            val disabled = runCatching { YouTubeProvider({ false }, offline, source).resolveAudio(pluginId) }.exceptionOrNull()
            assertEquals(PluginIssue.DISABLED, (disabled as PluginFailure).issue)
            file.writeText("interrupted payload")
            assertNull(source.cachedAudio(id))
            for ((code, location, expectedIssue) in listOf(
                Triple(308, "https://example.org/stream", PluginIssue.PROTOCOL),
                Triple(403, "https://relay.googlevideo.com/stream", PluginIssue.RESTRICTED)
            )) {
                var attempts = 0
                val reject = OkHttpClient.Builder().addInterceptor { chain ->
                    val request = chain.request()
                    check(++attempts == 1 && request.url.host == "fixture.googlevideo.com")
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Rejected")
                        .header("Location", location).body("".toResponseBody()).build()
                }.build()
                val error = runCatching {
                    withTimeout(timeoutMs) { PublicSabr(context, graph.diagnostics, reject).audio(id, player, "1.0") }
                }.exceptionOrNull()
                assertEquals(expectedIssue, (error as PluginFailure).issue)
                assertEquals(1, attempts)
                assertFalse(file.exists())
            }
        } finally { file.delete() }
    }
}
