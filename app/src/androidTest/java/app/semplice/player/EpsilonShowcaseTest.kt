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
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import app.semplice.player.library.*
import app.semplice.player.playback.*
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
        canvas.drawText(titles[n],54f,610f,paint)
        paint.textSize=19f
        paint.letterSpacing=.17f
        canvas.drawText(artists[n].uppercase(),56f,655f,paint)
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

    private fun ready(tag: String) = ui.waitUntil(90000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
    private fun click(tag: String) { ready(tag); ui.onNodeWithTag(tag).performClick() }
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
    }

    @Test fun recordScreens() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("showcase")=="true")
        ready("song-list")
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = ui.runOnIdle { MediaController.Builder(context,token).buildAsync() }
        val controller = future.get(90, TimeUnit.SECONDS)
        val rows = runBlocking(Dispatchers.IO) {
            val resolver = context.contentResolver
            val existing = graph.db.library().indexRows()
            require(existing.all { it.title in titles }) { "Use a clean demo AVD" }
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
            StudyDisplay(roman=true).save(context.getSharedPreferences("lyric-study",0))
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
        capture("songs")
        click("open-full-player")
        ready("player-cover")
        capture("player")
        click("player-tab-lyrics")
        ready("player-lyrics-lines")
        capture("lyrics")
        click("close-full-player")
        click("tab-Library")
        ready("library-edit-tabs")
        capture("library")
        click("tab-Search")
        ready("discover-plugins")
        capture("explore")
        ui.runOnIdle { MediaController.releaseFuture(future) }
    }
}
