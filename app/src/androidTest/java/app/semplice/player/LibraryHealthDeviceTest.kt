package app.semplice.player

import android.net.Uri
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.RecordingDetails
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.library.*
import app.semplice.player.playback.LyricsStore
import app.semplice.player.script.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class LibraryHealthDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private inner class Fixture {
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "health-qa-").toFile()
        val db = Room.inMemoryDatabaseBuilder(context, SempliceDatabase::class.java).build()
        val packages = PackageStore(File(root, "packages"), PLUGIN_PUBLIC_KEY,
            context.contentResolver, context.assets::open)
        val id = "library-health"
        val granted = setOf("library", "lyrics")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val plugin get() = packages.installed.value.single { it.manifest.id == id }
        var beforeLyrics: suspend (String) -> Unit = {}
        val files = mutableMapOf<String, File>()
        val failures = mutableListOf<Unit>()
        private val inspector = HealthInspector(context, CoverCache(context),
            LyricsStore(context, audioFor = { key -> files[key]?.let(Uri::fromFile) })) { key ->
            beforeLyrics(key)
            null
        }
        val health = LibraryHealth(db, packages, inspector, scope, context) { failures.add(Unit) }

        fun audio(key: String, asset: String, title: String, duration: Long = 8000): Track {
            val file = File(root, key + "." + asset.substringAfterLast('.'))
            files[key] = file
            instrumentation.context.assets.open("audio/" + asset).use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            return Track(key, Uri.fromFile(file).toString(), title = title, artist = "Example",
                album = "Album", size = file.length(), durationMs = duration)
        }

        suspend fun query(operation: String = "read", category: String = ""): JsonObject =
            health.invoke(buildJsonObject { put("operation", operation); put("category", category) }, plugin)

        suspend fun completed(operation: String): JsonObject {
            query(operation)
            val final = withTimeout(90_000) { health.state.first { it != null && it.status != "running" } }
            assertEquals("done", final?.status)
            assertTrue(failures.isEmpty())
            return query()
        }
    }

    private fun exercise(block: suspend Fixture.() -> Unit): Unit = runBlocking(Dispatchers.IO) {
        val fixture = Fixture()
        try {
            fixture.packages.awaitReady()
            fixture.packages.permissions(fixture.id, fixture.granted)
            fixture.block()
        } finally {
            fixture.scope.coroutineContext.job.cancelAndJoin()
            fixture.db.close()
            fixture.root.deleteRecursively()
        }
    }

    @Test fun realFilesAreReadOnlyAndDeletingOneCopyRetiresTheDuplicateWarning() = exercise {
        val a = audio("a", "qa.mp3", "First")
        val b = audio("b", "qa.mp3", "First")
        val c = audio("c", "qa.flac", "Second")
        val d = audio("d", "qa.m4a", "Second", 10_500)
        val missing = Uri.fromFile(File(root, "not-there")).toString()
        db.library().upsertTracks(listOf(a, b, c, d,
            c.copy(id = "missing", uri = missing),
            c.copy(id = "denied", documentUri = missing),
            c.copy(id = "offline", volume = "disconnected-test-card"),
            c.copy(id = "plugin:remote")))
        db.organizing().saveRecordingDetails(RecordingDetails(c.id, 2024, 4, "test"))
        val bytes = files.mapValues { it.value.readBytes() }
        val page = completed("full")
        assertEquals(7L, page.num("done"))
        val flags = page.getValue("counts").jsonObject
        assertEquals(2L, flags.num("same"))
        assertEquals(2L, flags.num("similar"))
        for (category in listOf("access", "lost", "offline")) assertEquals(1L, flags.num(category))
        val copies = query(category = "same")
        assertEquals(setOf("a", "b"), copies.array("items").map { it.jsonObject.str("id") }.toSet())
        assertFalse(copies.toString().contains(root.path))
        val label = android.text.format.Formatter.formatShortFileSize(context, a.size)
        for (item in copies.array("items")) assertEquals(label, item.jsonObject.str("sizeLabel"))
        val cached = db.features().cached(listOf("c")).single()
        assertFalse(cached.flags.contains("|year|") || cached.flags.contains("|number|"))
        assertEquals(2L, completed("start").getValue("counts").jsonObject.num("same"))
        db.library().deleteTrack("b")
        val remaining = query(category = "same")
        assertEquals(6L, remaining.num("done"))
        assertEquals(0L, remaining.getValue("counts").jsonObject.num("same"))
        assertTrue(remaining.array("items").isEmpty())
        for ((key, file) in files) assertArrayEquals(bytes[key], file.readBytes())
        files.getValue("a").writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(1L, completed("start").getValue("counts").jsonObject.num("unindexed"))
        query("cancel")
        assertNull(db.features().scan())
        assertTrue(db.features().cached(listOf("a", "b", "c", "d")).isEmpty())
    }

    @Test fun readOnlyComparisonPagesAreScopedToOneScanAndOneMatchGroup() = exercise {
        val copies = (0..6).map { n -> audio("copy$n", "qa.mp3", "Copies") }
        val version = audio("other", "qa.flac", "Copies", 10_500)
        val far = audio("different", "qa.m4a", "Copies", 10_501)
        val noDuration = audio("unknown", "qa.wav", "Short", 0)
        val short = audio("short", "qa.m4a", "Short", 950)
        db.library().upsertTracks(copies + listOf(version, far, noDuration, short))
        val summary = completed("full")
        val token = summary.str("report").toLong()
        val original = copies.first()
        val same = HealthComparison(token, "same", original.id)
        assertTrue(summary.num("flagged") in 1..summary.num("done"))
        val first = requireNotNull(health.compare(same, 0, plugin))
        assertEquals(original, first.anchor.track)
        assertTrue(first.more)
        assertEquals(copies.drop(1).take(5), first.matches.map { it.track })
        val last = requireNotNull(health.compare(same, 5, plugin))
        assertFalse(last.more)
        assertEquals(listOf(copies.last()), last.matches.map { it.track })
        assertNull(health.compare(same, 1, plugin))
        assertNull(health.compare(same.copy(category = "lyrics"), 0, plugin))
        val editions = requireNotNull(health.compare(same.copy(category = "similar"), 0, plugin))
        assertEquals(listOf(version), editions.matches.map { it.track })
        assertNull(health.compare(same.copy(category = "similar", id = short.id), 0, plugin))
        val response = query(category = "same").toString()
        assertFalse(response.contains(root.path))
        assertFalse(response.contains("file://"))
        assertFalse(response.contains(db.features().cached(listOf(original.id)).single().digest))
        db.library().upsertTracks(listOf(original.copy(searchKey = "rebuilt", titleSort = "new sort")))
        assertNotNull(health.compare(same, 0, plugin))
        db.library().upsertTracks(listOf(original.copy(title = "Edited since scan")))
        assertNull(health.compare(same, 0, plugin))
        db.library().upsertTracks(listOf(original))
        packages.permissions(id, setOf("library"))
        assertNull(health.compare(same, 0, plugin))
        packages.permissions(id, granted)
        completed("start")
        assertNull(health.compare(same, 0, plugin))
    }

    @Test fun pauseAndPermissionLossNeverCommitAnIncompletePage() = exercise {
        db.library().upsertTracks(listOf(audio("one", "qa.wav", "Paused")))
        val paused = CompletableDeferred<Unit>()
        beforeLyrics = { paused.complete(Unit); awaitCancellation() }
        query("start")
        withTimeout(30_000) { paused.await() }
        assertEquals("paused", withTimeout(15_000) { query("pause") }.str("status"))
        assertEquals(0, db.features().scan()?.done)

        val reached = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        beforeLyrics = { reached.complete(Unit); resume.await() }
        query("resume")
        withTimeout(30_000) { reached.await() }
        packages.permissions(id, setOf("library"))
        resume.complete(Unit)
        withTimeout(30_000) { health.state.first { it?.status == "access" } }
        assertTrue(db.features().cached(listOf("one")).isEmpty())
        assertTrue(runCatching { query() }.exceptionOrNull() is MissingPluginAccess)

        packages.permissions(id, granted)
        beforeLyrics = {}
        assertEquals(1L, completed("resume").num("done"))
        health.clear()
        assertEquals("idle", query().str("status"))
    }
}
