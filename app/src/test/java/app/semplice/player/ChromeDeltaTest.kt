package app.semplice.player

import androidx.compose.ui.geometry.Offset
import app.semplice.player.design.WallpaperMotion
import app.semplice.player.design.pillAt
import app.semplice.player.design.pillDestination
import app.semplice.player.design.pillDragEscaped
import app.semplice.player.design.pillVelocity
import app.semplice.player.design.pillScaleY
import app.semplice.player.design.wallpaperFraction
import app.semplice.player.design.wallpaperNeighbor
import org.junit.Assert.*
import org.junit.Test

class ChromeDeltaTest {
    @Test fun lensSpringsBackAcrossEquilibriumAndCanReverseWithoutRunawayMotion() {
        var wave = app.semplice.player.design.PillRipple().kick(1f)
        val first = wave.advance(20f)
        assertTrue(first.offset < 0f)
        assertTrue(first.advance(100f).offset > 0f)
        assertTrue(first.kick(-2f).advance(30f).offset > first.offset)
        repeat(120) { wave = wave.advance(8f) }
        assertFalse(wave.moving)
        assertFalse(first.advance(1000f).moving)
    }

    @Test fun heldPillClearsBothEdgesOfTheScaledDockEvenAtSpeed() {
        for (dp in listOf(1f, 1.75f, 3f)) for (width in listOf(288, 360, 544)) {
            val h = 56f * dp
            val w = width * dp
            val dock = 64 * dp * (1f + 12f * dp / w)
            fun height(force: Float, speed: Float, brake: Float = 0f) =
                pillScaleY(h, w, dp, 1f, force, speed, brake) * h
            assertTrue(height(.05f, 1f) >= dock + 3.99f * dp)
            assertTrue(height(.9f, 0f) > height(.3f, 0f))
            assertTrue(height(.9f, 0f) > height(.9f, 1f))
            assertTrue(height(.5f, -.5f, .9f) > height(.5f, .5f))
            assertTrue(height(1f, 0f, 1f) <= 78.01f * dp)
            for (i in 1..20) {
                val slow = (i - 1) / 20f
                val fast = i / 20f
                assertTrue(height(1f, fast, 1f) < height(1f, slow, 1f))
                assertTrue(height(fast, 0f, 1f) > height(slow, 0f, 1f))
            }
            assertTrue(pillScaleY(h, w, dp, 0f, 1f, 1f, 1f) == 1f)
        }
    }

    @Test fun dropsFollowActualFingerAndMirrorInRtl() {
        fun index(x: Float, rtl: Boolean = false) = pillDestination(pillAt(x, 320f, 4, rtl), 4)
        assertEquals(0, index(-120f))
        assertEquals(0, index(79f))
        assertEquals(1, index(81f))
        assertEquals(2, index(183f))
        assertEquals(3, index(499f))
        assertEquals(1, index(183f, true))
        assertEquals(3, index(0f, true))
        assertEquals(0, index(320f, true))
        assertEquals(1.5f, pillAt(160f, 320f, 4), 0f)
        assertEquals(0f, pillAt(12f, 0f, 4), 0f)
    }

    @Test fun liquidDeformationIsBoundedAndFollowsReversal() {
        val forward = pillVelocity(0f, .4f, 16)
        val reverse = pillVelocity(forward, -.8f, 10)
        assertTrue(forward in .1f..1f)
        assertTrue(reverse in -1f..-.1f)
        assertTrue(pillVelocity(0f, 100f, 0) <= 1f)
        assertTrue(pillVelocity(0f, .2f, 120) < pillVelocity(0f, .2f, 10))
    }

    @Test fun verticalEscapesCancelEvenOnTheLastPointerEvent() {
        fun escaped(x: Float, y: Float, dragging: Boolean) =
            pillDragEscaped(Offset(x, y), height = 56, slop = 8f, dragging = dragging)
        assertFalse(escaped(1f, -7f, false))
        assertTrue(escaped(12f, 16f, false))
        assertFalse(escaped(12f, 16f, true))
        assertFalse(escaped(158f, -48f, true))
        assertTrue(escaped(158f, -85f, true))
        assertTrue(escaped(-180f, 85f, true))
    }

    @Test fun wallpaperProgressFollowsSwipeAndCancellation() {
        assertEquals(0, wallpaperNeighbor(1, .95f, 4))
        assertEquals(2, wallpaperNeighbor(1, 1.05f, 4))
        assertNull(wallpaperNeighbor(1, 1f, 4))
        assertNull(wallpaperNeighbor(0, -.1f, 4))
        assertNull(wallpaperNeighbor(3, 3.1f, 4))
        assertEquals(.75f, wallpaperFraction(1, 0, .25f), 0f)
        assertEquals(.75f, wallpaperFraction(1, 2, 1.75f), 0f)
        assertEquals(1f, wallpaperFraction(1, 2, 3f), 0f)
        assertEquals(0f, wallpaperFraction(1, 2, .97f), 0f)
        assertEquals(0f, wallpaperFraction(1, 1, 2f), 0f)
    }

    @Test fun videoOwnershipCanTransferBeforeOldAndroidViewIsReleased() {
        val owners = WallpaperMotion()
        val root = Any()
        val queue = Any()
        val stops = mutableListOf<String>()
        owners.show(root, 1)
        owners.acquireVideo(root) { stops += "root" }
        owners.show(queue, 4)
        assertTrue(owners.isCurrent(queue))
        owners.acquireVideo(queue) { stops += "queue" }
        assertEquals(listOf("root"), stops)
        owners.releaseVideo(root)
        assertEquals(listOf("root"), stops)
        owners.hide(queue)
        owners.releaseVideo(queue)
        owners.releaseVideo(queue)
        assertTrue(owners.isCurrent(root))
        assertEquals(listOf("root", "queue"), stops)
    }
}
