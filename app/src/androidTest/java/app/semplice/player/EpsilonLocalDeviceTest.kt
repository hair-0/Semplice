package app.semplice.player

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.design.readPersonalIcon
import app.semplice.player.playback.LyricLayers
import app.semplice.player.playback.removeRetiredLyricIndex
import app.semplice.player.playback.storedLyricExtras
import app.semplice.player.playback.saveLyricExtras
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.ExoPlayer
import app.semplice.player.playback.MixProcessor
import app.semplice.player.playback.SpectrumRenderers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class EpsilonLocalDeviceTest {
    @Test fun mixerDrainsWithoutOverwritingOutputAndAppliesBalance() {
        val processor = MixProcessor()
        processor.configure(AudioProcessor.AudioFormat(44100,2,C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertEquals(0,processor.output.remaining())
        val data = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        data.putShort(1000).putShort(-500).flip()
        processor.queueInput(data)
        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        val first = processor.output
        assertEquals(1000,first.short.toInt())
        assertEquals(-500,first.short.toInt())
        processor.balance = -100
        processor.gain = 2f
        data.rewind()
        processor.queueInput(data)
        val second = processor.output
        assertEquals(2000,second.short.toInt())
        assertEquals(0,second.short.toInt())
        processor.queueEndOfStream()
        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertTrue(processor.isEnded)
        processor.reset()
    }

    @Test fun playsAndSeeksRealAudioThroughTheProductionMixer() = runBlocking(Dispatchers.Main) {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val local = File.createTempFile("cc0-", ".wav",context.cacheDir)
        val mixer = MixProcessor()
        val player = ExoPlayer.Builder(context,SpectrumRenderers(context,mixer)).build()
        try {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                assets.open("audio/cc0-emotional-piano.wav").use { input ->
                    local.outputStream().use { input.copyTo(it) }
                }
            }
            player.volume = 0.05f
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(local)))
            player.prepare()
            player.play()
            suspend fun advances(target: Long) = withTimeout(90000) {
                while (player.currentPosition < target || !player.isPlaying) {
                    player.playerError?.let { throw it }
                    delay(120)
                }
            }
            advances(1200L)
            mixer.balance = 30
            val middle = player.duration / 2
            player.seekTo(middle)
            advances(middle+1200L)
            assertNull(player.playerError)
        } finally {
            player.release()
            local.delete()
        }
    }

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun retiredIndexesAreCleanedWithoutTouchingOriginalsOrSavedLyrics() {
        val dir = File.createTempFile("lyric-", ".test", context.cacheDir)
        check(dir.delete() && dir.mkdir())
        val sandbox = object : ContextWrapper(context) {
            override fun getNoBackupFilesDir() = dir
        }
        val prefs = context.getSharedPreferences(dir.name, 0)
        try {
            val source = File(dir, "original.tsv").apply { writeText("example") }
            listOf("study.sqlite", "study.tmp").forEach { File(dir, it).writeText("test") }
            prefs.edit().putString("lines:a", """{"0":{"source":"朝","kana":"あさ","starred":true}}""")
                .putBoolean("kana", true).apply()
            repeat(2) { removeRetiredLyricIndex(sandbox) }
            assertEquals(listOf(source), dir.listFiles()?.toList())
            val extras = storedLyricExtras(prefs, "a")
            assertTrue(LyricLayers.load(prefs).kana)
            assertEquals("あさ", extras.getValue(0).kana)
            assertTrue(saveLyricExtras(prefs, "a", extras))
            assertFalse(prefs.getString("lines:a", null)!!.contains("starred"))
        } finally {
            context.deleteSharedPreferences(dir.name)
            dir.deleteRecursively()
        }
    }

    @Test fun pinnedIconHonorsInputFormatAndMinimumEdge() {
        val file = File.createTempFile("epsilon", ".png",context.cacheDir)
        fun icon(width: Int) {
            val bitmap = Bitmap.createBitmap(width,256,Bitmap.Config.ARGB_8888)
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            bitmap.recycle()
        }
        try {
            icon(192)
            val decoded = readPersonalIcon(context,Uri.fromFile(file))
            assertEquals(192,decoded.width)
            decoded.recycle()
            icon(191)
            assertTrue(runCatching { readPersonalIcon(context,Uri.fromFile(file)) }.isFailure)
            file.writeText("bad image")
            assertTrue(runCatching { readPersonalIcon(context,Uri.fromFile(file)) }.isFailure)
        } finally { file.delete() }
    }

    @Test fun systemWidgetCanInflateTheRemoteHierarchy() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val root = RemoteViews(context.packageName,R.layout.player_widget).apply(context,null)
            assertNotNull(root.findViewById<android.view.View>(R.id.widget_toggle))
            assertNotNull(root.findViewById<android.view.View>(R.id.widget_record))
            assertNotNull(root.findViewById<android.view.View>(R.id.widget_settings))
        }
    }
}
