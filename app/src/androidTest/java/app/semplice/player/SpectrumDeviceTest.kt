package app.semplice.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.playback.SpectrumAnalyzer
import app.semplice.player.playback.SpectrumAudio
import app.semplice.player.playback.SpectrumRenderers
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SpectrumDeviceTest {
    @Test fun actualExoPlayerProvidesPcmOnlyWhileSubscribed(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("frequency", ".wav", context.cacheDir)
        try {
            file.outputStream().use { out ->
                instrumentation.context.assets.open("audio/qa.wav").use { it.copyTo(out) }
            }
            withContext(Dispatchers.Main) {
                val player = ExoPlayer.Builder(context, SpectrumRenderers(context)).build()
                val subscription = SpectrumAudio.open()
                try {
                    player.volume = 0f
                    player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                    player.prepare()
                    player.play()
                    val analyzer = SpectrumAnalyzer()
                    withTimeout(10_000) {
                        while (true) {
                            player.playerError?.let { throw it }
                            val levels = subscription.capture.poll(analyzer)
                            if (levels != null && levels.any { it > .01f }) {
                                assertEquals(32, levels.size)
                                break
                            }
                            delay(24)
                        }
                    }
                    subscription.close()
                    assertNull(SpectrumAudio.capture())
                } finally {
                    subscription.close()
                    player.release()
                }
            }
        } finally { file.delete() }
    }
}
