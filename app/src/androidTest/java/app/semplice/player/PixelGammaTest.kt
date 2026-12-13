package app.semplice.player

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semplice.player.design.PixelStage
import app.semplice.player.data.decodeSprite
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataOutputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class PixelGammaTest {
    @Test fun everyPeriodHasMotionAndTheEveningGatheringIsShared() {
        val stage = PixelStage()
        val image = Bitmap.createBitmap(224,64,Bitmap.Config.ARGB_8888)
        val scene = Canvas(image)
        val keys = mutableSetOf<Int>()
        fun render(hero: Int, period: Int, time: Long): Int {
            stage.paint(scene,224f,64f,time,hero,period,null)
            val pixels = IntArray(224*64)
            image.getPixels(pixels,0,224,0,0,224,64)
            assertTrue(pixels.all { it ushr 24 == 255 })
            assertTrue(pixels.toSet().size >= 16)
            return pixels.contentHashCode()
        }
        repeat(3) { hero ->
            repeat(4) { slot ->
                val a = render(hero,slot,0L)
                assertNotEquals(a,render(hero,slot,1500L))
                keys.add(a)
            }
        }
        assertEquals(11,keys.size)
        assertEquals(render(1,3,900L),render(2,3,900L))
    }

    @Test fun validatesPngWithTheDeclaredFrameLayout() {
        val dir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("pixel-test",".sprite",dir)
        try {
            val image = Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888)
            fun stage(frames: Int) {
                val json = """{"version":1,"frames":$frames,"fps":8,"rows":4}""".toByteArray()
                DataOutputStream(file.outputStream()).use {
                    it.writeInt(json.size)
                    it.write(json)
                    image.compress(Bitmap.CompressFormat.PNG,100,it)
                }
            }
            stage(4)
            assertEquals(4, decodeSprite(file).spec.frames)
            stage(3)
            assertTrue(runCatching { decodeSprite(file) }.isFailure)
        } finally { file.delete() }
    }
}
