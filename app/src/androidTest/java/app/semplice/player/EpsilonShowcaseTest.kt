package app.semplice.player

import android.content.ComponentName
import android.content.ContentValues
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import java.util.concurrent.CountDownLatch
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.room.withTransaction
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import app.semplice.player.library.*
import app.semplice.player.playback.*
import app.semplice.player.script.BUNDLED_PLUGIN_IDS
import app.semplice.player.script.InstalledPlugin
import app.semplice.player.script.packageDigest
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeTrue
import org.junit.Rule
import androidx.test.espresso.IdlingPolicies
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in on an empty disposable emulator only. The fixture recordings and art never enter release builds. */
@RunWith(AndroidJUnit4::class)
class EpsilonShowcaseTest {
    // Keep Espresso's own deadlines above the Compose first-frame timeout on software emulators.
    @org.junit.Before fun softwareEmulatorTimeouts() {
        if ("Emulator" in android.os.Build.MODEL || "sdk" in android.os.Build.PRODUCT) {
            IdlingPolicies.setMasterPolicyTimeout(240, java.util.concurrent.TimeUnit.SECONDS)
            IdlingPolicies.setIdlingResourceTimeout(180, java.util.concurrent.TimeUnit.SECONDS)
        }
    }
    @get:Rule val ui = createAndroidComposeRule<PlayerActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val graph get() = context.sempliceGraph
    private val titles = listOf("Afterglow", "Blue Hours", "Emotional Piano", "Lunar Tide",
        "Orchid", "Somewhere in June", "Still Water", "The Long Way Home", "West Wind")
    private val artists = listOf("Semplice Studio","Atelier 04","triangelx","Nova Lane",
        "Semplice Studio","Été","Orion Park","After Hours","Atelier 04")

    private fun cover(n: Int): ByteArray {
        val image = Bitmap.createBitmap(720,720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val colors = listOf(
            intArrayOf(0xff151643.toInt(),0xff985fb6.toInt(),0xffffa587.toInt()),
            intArrayOf(0xff152556.toInt(),0xff337ab4.toInt(),0xffacccec.toInt()),
            intArrayOf(0xff81442e.toInt(),0xffbf7553.toInt(),0xffffe2b0.toInt()),
            intArrayOf(0xff093844.toInt(),0xff189084.toInt(),0xffc9dc8b.toInt()),
            intArrayOf(0xff361047.toInt(),0xff98349b.toInt(),0xfffc94c3.toInt())
        )[n%5]
        paint.shader=LinearGradient(0f,0f,110f,570f,colors,null,Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader=null
        val random=java.util.Random(623L+n)
        repeat(220) {
            paint.color=Color.argb(random.nextInt(155)+60,255,255,244)
            canvas.drawCircle(random.nextFloat()*720,random.nextFloat()*420,random.nextFloat()*1.9f,paint)
        }
        val x = 480f - (n%4)*80
        val y = 278f - n%3*47
        paint.color=0xffffddaa.toInt()
        canvas.drawCircle(x,y,108f,paint)
        paint.color=0x33ffdbab
        paint.style=Paint.Style.STROKE
        paint.strokeWidth=2f
        for (r in 128..238 step 34) canvas.drawCircle(x,y,r.toFloat(),paint)
        paint.style=Paint.Style.FILL
        for (i in 0..4) {
            val path=Path()
            path.moveTo(0f,720f)
            var z=0.0
            for (px in 0..720 step 3) {
                z=z*.94 + random.nextGaussian()*2.3
                val level=382+i*57+46*sin(px/97.0+n+i*5)+22*cos(px/47.0+i+n)+z
                path.lineTo(px.toFloat(),level.toFloat())
            }
            path.lineTo(720f,720f)
            paint.color=colors[0]
            paint.alpha=100+i*35
            canvas.drawPath(path,paint)
        }
        paint.color=Color.WHITE
        paint.textSize=44f
        paint.typeface=context.resources.getFont(R.font.crimsontext)
        // Keep the first sleeve's type inside the circular record label.
        if (n == 0) paint.textAlign = Paint.Align.CENTER
        val labelLeft = if (n == 0) 360f else 54f
        val baseline = if (n == 0) 554f else 610f
        canvas.drawText(titles[n],labelLeft,baseline,paint)
        paint.textSize=19f
        paint.letterSpacing=.17f
        canvas.drawText(artists[n].uppercase(),labelLeft,baseline + 45f,paint)
        return ByteArrayOutputStream().use { stream ->
            image.compress(Bitmap.CompressFormat.JPEG,96,stream)
            image.recycle()
            stream.toByteArray()
        }
    }

    // A small original arpeggio for the documentation player. No commercial recordings.
    private fun arpeggio(n: Int): ByteArray {
        val rate = 16000
        val samples = rate * (60+n*2)
        val data = ByteBuffer.allocate(44 + samples*2).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36+samples*2).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate*2)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(samples*2)
        val tones = listOf(0,7,14,12,3,10,15,19,5,12,19,17,7,10,14,22).map { 220*2.0.pow((it+n)/12.0) }
        repeat(samples) { i ->
            val t=(i%8000)/16000.0
            val wave=sin(2*PI*tones[i/8000%tones.size]*t)*exp(-7*t)*min(1.0,t*80)
            data.putShort((wave*4600).toInt().toShort())
        }
        return data.array()
    }

    private fun visible(tag: String) = ui.onAllNodesWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    private fun ready(tag: String) = ui.waitUntil(100_000) { visible(tag) }
    private fun click(tag: String) { ready(tag); ui.onNodeWithTag(tag).performClick() }
    private fun navigateBack() {
        val activity = ui.activity
        ui.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        ui.waitForIdle()
    }
    private fun capture(name: String) {
        ui.waitForIdle()
        Thread.sleep(2500)
        val window = ui.activity.window
        val view = window.decorView
        val screenshot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        // Copy only Semplice's window. Notifications and other apps never enter a screenshot.
        var copied = false
        repeat(4) {
            if (!copied) {
                val done = CountDownLatch(1)
                var status = PixelCopy.ERROR_UNKNOWN
                PixelCopy.request(window,screenshot, { result ->
                    status = result
                    done.countDown()
                },Handler(Looper.getMainLooper()))
                check(done.await(60,TimeUnit.SECONDS)) { "No frame for $name" }
                val center = screenshot.getPixel(view.width/2,view.height/2)
                copied = status == PixelCopy.SUCCESS && (2..8).any { index ->
                    screenshot.getPixel(view.width/4,view.height*index/10) != center
                }
                if (!copied) Thread.sleep(1200)
            }
        }
        check(copied) { "Empty window for $name" }
        File(context.filesDir,"epsilon-"+name+".png").outputStream().use {
            check(screenshot.compress(Bitmap.CompressFormat.PNG,100,it))
        }
        screenshot.recycle()
        android.util.Log.i("SempliceShowcase","Saved $name")
    }

    private fun reviewBundled(plugin: InstalledPlugin) {
        val id = plugin.manifest.id
        ready("plugin-review-$id")
        ui.onNodeWithTag("plugin-confirm").assertIsNotEnabled()
        if (id == "ai-library") {
            // A partial grant is not enough to read the library or show the home page.
            ui.onNodeWithTag("plugin-grant-storage").performScrollTo().performClick()
            click("plugin-confirm")
            ready("plugin-review-access")
            check(graph.scripts.store.granted(id) == setOf("storage"))
            check(!visible("plugin-ready-$id"))
            click("plugin-review-access")
        }
        for (permission in plugin.manifest.permissions) {
            val toggle = ui.onNodeWithTag("plugin-grant-$permission").performScrollTo()
            if (permission in graph.scripts.store.granted(id)) toggle.assertIsOn()
            else toggle.assertIsOff().performClick()
        }
        click("plugin-confirm")
        ui.waitUntil(30_000) { graph.scripts.store.allowed(id, plugin.digest) &&
            graph.scripts.store.granted(id) == plugin.manifest.permissions.toSet() }
    }

    private fun checkLibraryPicker() {
        val pick = hasText("选择歌曲") or hasText("Choose a track")
        val find = hasText("查找版本") or hasText("Find editions")
        ui.onNodeWithTag("plugin-search").assertDoesNotExist()
        ui.onNodeWithText(titles[0]).assertDoesNotExist()
        ui.onNode(pick).assertIsDisplayed().performClick()
        ready("plugin-search")
        ui.onNodeWithText(titles[1]).assertIsDisplayed()
        capture("plugin-track-picker")
        val search = ui.onNodeWithTag("plugin-search")
        search.performTextReplacement("glow")
        click("plugin-submit")
        ready("plugin-ready-ai-library")
        ui.onNodeWithText(titles[1]).assertDoesNotExist()
        ui.onNodeWithText(titles[0]).assertIsDisplayed().performClick()
        ready("plugin-ready-ai-library")
        ui.onNodeWithTag("plugin-search").assertDoesNotExist()
        ui.onNodeWithText(titles[1]).assertDoesNotExist()
        ui.onNode(find).performScrollTo().assertIsDisplayed()
        capture("plugin-selected-track")
        navigateBack()
        ready("plugin-search")
        search.assertTextContains("glow")
        ui.onNodeWithText(titles[0]).assertIsDisplayed()
        navigateBack()
        ui.onNodeWithText(titles[1]).assertIsDisplayed()
        navigateBack()
        ui.onNodeWithTag("plugin-search").assertDoesNotExist()
        ui.onNode(pick).assertIsDisplayed()
    }

    /** Use a temporary library and both dashboards without audio, API keys or network calls. */
    private suspend fun sampleHistory(prefix: String) {
        val db = graph.db
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        db.withTransaction {
            require(db.library().indexRows().isEmpty() &&
                db.listening().byTrackDay(0).isEmpty() && db.aiRecords().page(0).isEmpty())
            db.library().upsertTracks(titles.mapIndexed { i, title ->
                Track(id = "$prefix-$i", uri = "content://app.semplice.player.test.demo/$prefix/$i",
                    title = title, artist = artists[i], album = "Dawn", albumKey = prefix,
                    durationMs = 134000L + i * 12000L)
            })
            for (i in 0 until 365) {
                val date = today.minusDays(i.toLong())
                val plays = (i * 13 + i * i * 5 + 8) % 23
                if (i < 7 || i % 5 != 3) {
                    for (n in 0..2) {
                        val count = (plays + n * 3) % (10 + n)
                        if (count == 0) continue
                        val index = (i + n) % titles.size
                        db.listening().save(ListeningDay("$prefix-$i-$n", date.toEpochDay(), "$prefix-$index",
                            titles[index], artists[index], "Dawn", count * (134000L + index * 12000L), count))
                    }
                }
                if (i % 6 == 1) continue
                val noon = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
                repeat(plays % 7 + 1) { n ->
                    val model = listOf("Echo", "Orchid", "Nova")[n % 3]
                    db.aiRecords().log(AiUsage("$prefix-$i-$n", noon + n, if (n == 1) "cover" else "metadata",
                        "Demo", model, 400L + plays * 20, if ((i + n) % 13 == 0) "failed" else null,
                        284, 84, null, 0, .0003))
                }
            }
        }
        for (i in titles.indices) graph.covers.setOverride("$prefix-$i", cover(i))
    }

    /** Only a disposable test device may stage signed packages and the permissionless SDK example. */
    private fun recordPlugins(ids: Set<String>) {
        val host = graph.scripts
        val store = host.store
        val bundled = store.installed.value.associateBy { it.manifest.id }
        val testDir = context.filesDir.resolve("test-plugins")
        val fixtures = testDir.listFiles().orEmpty().filter { it.isFile &&
            (it.extension == "zip" || it.name in setOf("example.js", "hello-semplice.js")) }
            .sortedBy { it.name }
        val installed = linkedSetOf<String>()
        val samples = if (InstrumentationRegistry.getArguments().getString("chartDemo") == "true")
            "showcase-" + UUID.randomUUID() else null
        try {
            if (samples != null) runBlocking(Dispatchers.IO) { sampleHistory(samples) }
            for (file in fixtures) {
                runBlocking(Dispatchers.IO) {
                    require(file.length() in 1..8L * 1024 * 1024)
                    val bytes = file.readBytes()
                    val digest = bytes.packageDigest()
                    if (bundled.values.any { it.digest == digest }) return@runBlocking
                    val preview = store.preview(bytes)
                    val m = preview.manifest
                    require(m.id !in bundled) { "Do not replace bundled plugins with staged fixtures" }
                    require(preview.signed || m.id == "example.hello-semplice" && m.permissions.isEmpty())
                    android.util.Log.i("SempliceShowcase","Validating ${m.id}")
                    store.install(preview, m.permissions.toSet(), host.engine::validate)
                    installed += m.id
                }
            }
            val available = BUNDLED_PLUGIN_IDS + installed
            require(available.containsAll(ids)) { "Missing requested demo packages: ${ids - available}" }
            val selected = ids.ifEmpty { available }
            ready("discover-list")
            ready("discover-import")
            if (ids.isEmpty()) capture("plugin-list")
            for (id in selected) {
                android.util.Log.i("SempliceShowcase","Opening $id")
                ready("discover-list")
                val tag = "discover-$id"
                ui.onNodeWithTag("discover-list").performScrollToNode(hasTestTag(tag))
                click(tag)
                bundled[id]?.let { reviewBundled(it) }
                val loading = "plugin-page-$id"
                val done = "plugin-ready-$id"
                ui.waitUntil(100_000) { visible(loading) || visible(done) }
                ui.waitUntil(100_000) { visible(done) && !visible(loading) || visible("plugin-message") }
                check(visible(done) && !visible(loading)) { "Plugin $id failed to render" }
                if (id == "batch-workspace" && store.installed.value.any { it.manifest.id == "ai-library" && it.pendingReview }) {
                    ready("batch-review-ai")
                }
                val viewport = ui.onNodeWithTag(done).fetchSemanticsNode().boundsInRoot
                val strip = ui.onNodeWithTag("bottom-tab-strip").fetchSemanticsNode().boundsInRoot
                check(viewport.bottom <= strip.top + 1f) { "Plugin $id overlaps the bottom bar" }
                capture("plugin-$id")
                if (samples != null && id == "ai-library") checkLibraryPicker()
                if (samples != null && id in setOf("listening-statistics", "ai-statistics")) {
                    click("report-dates")
                    ready("report-period")
                    ui.onNodeWithText(ui.activity.getString(R.string.cancel)).performClick()
                    click("report-share")
                    ready("report-preview")
                    ui.onNodeWithTag("report-preview").assertIsDisplayed()
                    ui.onNodeWithText(ui.activity.getString(R.string.cancel)).performClick()
                    val page = ui.onNodeWithTag(done)
                    val trend = if (id == "ai-statistics") "line" else "bar"
                    for (kind in listOf(trend, "ring", "calendar")) {
                        page.performScrollToNode(hasTestTag("plugin-chart-$kind"))
                        ready("plugin-chart-$kind")
                        ui.onNodeWithTag("plugin-chart-$kind").performScrollTo().assertIsDisplayed()
                        capture("plugin-$id-$kind")
                    }
                }
                navigateBack()
                ready("discover-plugins")
            }
        } finally {
            runBlocking(Dispatchers.IO) {
                if (samples != null) graph.db.withTransaction {
                    val sql = graph.db.openHelper.writableDatabase
                    sql.execSQL("DELETE FROM listening_days WHERE roundId LIKE ?", arrayOf("$samples-%"))
                    sql.execSQL("DELETE FROM ai_usage WHERE id LIKE ?", arrayOf("$samples-%"))
                    sql.execSQL("DELETE FROM tracks WHERE id LIKE ?", arrayOf("$samples-%"))
                }
                if (samples != null) for (i in titles.indices) graph.covers.clearOverride("$samples-$i")
                installed.toList().asReversed().forEach { store.remove(it, clearData = true) }
                store.installed.value.filter { it.manifest.id in bundled && !it.pendingReview }.forEach {
                    store.permissions(it.manifest.id, emptySet(), it.digest)
                }
            }
        }
    }

    private fun recordDefaultHost() {
        ready("discover-import")
        ready("discover-ai-library")
        capture("explore")
        click("tab-Settings")
        ready("settings-root")
        capture("settings")
        ui.onNodeWithTag("settings-root").performScrollToNode(hasTestTag("settings-open-PLUGINS"))
        click("settings-open-PLUGINS")
        ready("settings-PLUGINS")
        ready("plugin-import")
        capture("plugin-manager")
    }

    /** Record actual composited pixels on the device, including spill outside the tab strip. */
    private fun recordNavigationPill() {
        val strip = ui.onNodeWithTag("bottom-tab-strip")
        val current = ui.onNodeWithTag("tab-Search")
        current.assertIsSelected()
        strip.performTouchInput {
            down(androidx.compose.ui.geometry.Offset(width * .625f, height / 2f))
            advanceEventTime(600)
        }
        try {
            capture("nav-held")
            strip.performTouchInput {
                moveTo(androidx.compose.ui.geometry.Offset(width * .375f, height / 2f))
            }
            capture("nav-drag")
            current.assertIsSelected()
        } finally {
            strip.performTouchInput { cancel() }
        }
        current.assertIsSelected()
        capture("nav-rest")
    }

    @Test fun recordScreens() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("showcase")=="true")
        args.getString("showcaseLanguage")?.let { lang ->
            require(lang in setOf("zh-CN", "en") && ("sdk" in android.os.Build.PRODUCT || "Emulator" in android.os.Build.MODEL))
            ui.runOnUiThread {
                androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
                    androidx.core.os.LocaleListCompat.forLanguageTags(lang))
            }
            ui.waitUntil(60_000) {
                ui.activity.resources.configuration.locales[0].language == lang.substringBefore('-')
            }
        }
        val demoIds = args.getString("pluginIds").orEmpty().split(',').map { it.trim() }
            .filter { it.isNotEmpty() }.toSet()
        val pluginsOnly = args.getString("pluginsOnly") == "true" || demoIds.isNotEmpty()
        val withPlugins = pluginsOnly || args.getString("pluginShowcase") == "true"
        if (withPlugins) {
            require("Emulator" in android.os.Build.MODEL || "sdk" in android.os.Build.PRODUCT) {
                "Stage showcase packages only on a disposable Android emulator"
            }
        }
        runBlocking(Dispatchers.IO) {
            graph.scripts.store.awaitReady()
            val plugins = graph.scripts.store.installed.value
            require(plugins.map { it.manifest.id }.toSet() == BUNDLED_PLUGIN_IDS &&
                plugins.all { it.signed && it.enabled && it.pendingReview && it.permissions.isEmpty() }) {
                "Use a clean demo AVD with only the five unreviewed default plugins"
            }
            require(graph.db.library().indexRows().all { it.title in titles }) { "Use a clean demo AVD" }
        }
        // Keep the original argument for taking screenshots without audio fixtures.
        if (args.getString("emptyHost") == "true") {
            ready("song-list")
            click("tab-Search")
            recordDefaultHost()
            return
        }
        if (pluginsOnly) {
            ready("song-list")
            click("tab-Search")
            ready("discover-import")
            recordPlugins(demoIds)
            if (args.getString("pillDemo") == "true") recordNavigationPill()
            return
        }
        // Focused navigation regression also works on renderers with unreliable
        // PixelCopy. Only request a screenshot after the assertions have passed.
        val libraryOnly = args.getString("libraryOnly") == "true"
        ready("song-list")
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = ui.runOnIdle { MediaController.Builder(context,token).buildAsync() }
        try {
            val controller = future.get(90, TimeUnit.SECONDS)
            val rows = runBlocking(Dispatchers.IO) {
                val resolver = context.contentResolver
                val existing = graph.db.library().indexRows()
                val tracks = titles.mapIndexed { i,title ->
                    existing.firstOrNull { it.title==title } ?: run {
                        val audio = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        val uri = checkNotNull(resolver.insert(audio,ContentValues().apply {
                            put(MediaStore.Audio.Media.DISPLAY_NAME,title+".wav")
                            put(MediaStore.Audio.Media.RELATIVE_PATH,"Music/SempliceDemo/")
                            put(MediaStore.Audio.Media.MIME_TYPE,"audio/wav")
                            put(MediaStore.Audio.Media.IS_PENDING,1)
                        }))
                        checkNotNull(resolver.openOutputStream(uri)).use { out ->
                            if (i==2) instrumentation.context.assets.open("audio/cc0-emotional-piano.wav").use { it.copyTo(out) }
                            else out.write(arpeggio(i))
                        }
                        resolver.update(uri,ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING,0) },null,null)
                        graph.library.indexPublished(uri)
                        val key = "media:"+MediaStore.getVolumeName(uri)+":"+uri.lastPathSegment
                        graph.covers.setOverride(key,cover(i))
                        checkNotNull(graph.library.saveMetadata(key,TrackTags(title,artists[i],title)))
                    }
                }
                val song = tracks.first()
                val jp = listOf("青い窓に映る","街は星の海","夜風を追いかけて","光の向こうへ","今日の最後の色","また朝に会おう")
                val cn = listOf("映在蓝色窗上的","是城市的星海","追着夜风奔跑","去往光的彼方","今天最后的色彩","我们清晨再见")
                val latin = listOf("Aoi mado ni utsuru","Machi wa hoshi no umi","Yokaze o oikakete","Hikari no mukō e","Kyō no saigo no iro","Mata asa ni aō")
                graph.lyrics.saveDraft(song.id,jp.mapIndexed { i,text ->
                    LyricLine(i*9000L,text,cn[i],vocals=Vocals(roman=VocalLayer(latin[i])))
                })
                graph.languages.choose(song.id,SongTextMode(bilingual=true))
                LyricLayers(roman=true).save(context.lyricLayerPreferences())
                graph.settings.setLibraryOrder(LibraryCategory.entries,default=LibraryCategory.ALBUMS)
                graph.settings.editVisual { it.copy(coverPresentation=CoverPresentation.VINYL,gridLibrary=setOf("ALBUMS")) }
                if (!graph.db.library().isFavorite(song.id)) graph.library.toggleFavorite(song.id)
                tracks
            }
            ui.runOnIdle {
                controller.setMediaItems(rows.map { it.asMediaItem() },0,29000L)
                controller.prepare()
                controller.pause()
            }
            ready("open-full-player")
            ui.waitUntil(90000) {
                ui.runOnUiThread {
                    check(controller.playerError == null) { "Cannot play the demo recording: ${controller.playerError}" }
                    controller.playbackState == androidx.media3.common.Player.STATE_READY
                }
            }
            ui.waitUntil(90000) {
                ui.onAllNodesWithText("triangelx",substring=true,useUnmergedTree=true)
                    .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            if (!libraryOnly) capture("songs")
            click("open-full-player")
            ready("player-cover")
            if (!libraryOnly) capture("player")
            click("player-tab-lyrics")
            ready("player-lyrics-lines")
            if (!libraryOnly) capture("lyrics")
            click("close-full-player")
            ready("song-list")
            ui.waitForIdle()
            // Image decoding and Room collection may still be pending when the navigation is idle.
            runBlocking(Dispatchers.IO) {
                rows.take(6).forEach { checkNotNull(graph.covers.load(it, 448)) }
            }
            click("tab-Library")
            ready("library-edit-tabs")
            ui.waitUntil(90_000) {
                ui.onAllNodesWithTag("album-cover", useUnmergedTree = true)
                    .fetchSemanticsNodes(atLeastOneRootRequired = false).size >= 4
            }
            ui.waitUntil(90_000) {
                ui.onAllNodesWithText("triangelx", substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            ui.onAllNodesWithTag("album-cover", useUnmergedTree = true)[0].assertIsDisplayed()
            if (libraryOnly) android.util.Log.i("SempliceShowcase", "Album grid displayed after closing lyrics")
            capture("library")
            click("tab-Search")
            ready("discover-plugins")
            if (!libraryOnly) {
                recordDefaultHost()
                if (withPlugins) {
                    navigateBack()
                    ready("settings-root")
                    click("tab-Search")
                    ready("discover-import")
                    recordPlugins(emptySet())
                }
            }
        } finally {
            ui.runOnIdle { MediaController.releaseFuture(future) }
        }
    }
}
