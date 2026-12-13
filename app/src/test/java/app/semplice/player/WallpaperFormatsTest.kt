package app.semplice.player

import app.semplice.player.data.*
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class WallpaperFormatsTest {
    private val key = "a".repeat(32)

    @Test fun legacyImagesKeepTheirValuesAndModernSettingsAreBounded() {
        assertEquals(ThemeBackground("$key.png", 10, 85, 60), decodeBackground("$key.png,10,85,60"))
        val movie = requireNotNull(decodeBackground("$key.mp4,8,75,55,230"))
        assertEquals(BackgroundKind.VIDEO, movie.kind)
        assertEquals(200, movie.speed)
        assertEquals(50, decodeBackground("$key.gif,8,75,55,15")?.speed)
        assertNull(decodeBackground("../$key.mp4,8,75,55,100"))
        assertNull(decodeBackground("$key.avi,8,75,55,100"))
        assertNull(decodeBackground("flow-unknown,0,0,0,100"))
    }

    @Test fun gradientsDoNotBecomeFileReferencesAndAssetsAreDeduplicated() {
        val gradient = ThemeBackground("flow-ocean")
        val animated = ThemeBackground("$key.webp")
        val snapshot = AppSettings(lightBackground = gradient, darkBackground = animated, visual = VisualStyle(
            wallpapers = mapOf("PLAYER/DARK" to animated, "QUEUE/LIGHT" to gradient)))
        assertEquals(gradient, snapshot.background(ThemePack.LIGHT, StylePage.SONGS))
        assertEquals(BackgroundKind.ANIMATION, snapshot.background(ThemePack.DARK, StylePage.PLAYER)?.kind)
        assertEquals(setOf("$key.webp"), snapshot.snapshot().files)
    }

    @Test fun gifSpeedOnlyAffectsGraphicControlBlocks() {
        val bytes = "47494638396101000100800000000000ffffff21f904000a0000002c00000000010001000002024401003b".hexToByteArray()
        val original = bytes.copyOf()
        retimeAnimation(ByteBuffer.wrap(bytes), "gif", 200)
        assertEquals(5, bytes[23].toInt())
        bytes[23] = 10
        assertArrayEquals(original, bytes)
    }

    @Test fun webpTimingSkipsPaddedUnknownChunksAndRejectsTruncation() {
        val file = ByteArray(12) + "JUNK".encodeToByteArray() + byteArrayOf(1,0,0,0,1,0) +
            "ANMF".encodeToByteArray() + byteArrayOf(16,0,0,0) + ByteArray(12) + byteArrayOf(80,0,0,0)
        retimeAnimation(ByteBuffer.wrap(file), "webp", 50)
        assertEquals(160, file[file.size - 4].toInt() and 255)
        assertTrue(runCatching { retimeAnimation(ByteBuffer.wrap(file.copyOf(file.size - 1)), "webp", 100) }.isFailure)
    }
}
