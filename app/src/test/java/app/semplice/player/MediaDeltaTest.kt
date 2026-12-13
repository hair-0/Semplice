package app.semplice.player

import app.semplice.player.design.CropFrame
import app.semplice.player.info.wikidataPortrait
import app.semplice.player.library.replaceFront
import com.kyant.taglib.Picture
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class MediaDeltaTest {
    @Test fun portraitAspectAndZoomStayCoveredAfterRotation() {
        val first = CropFrame().adjust(400, 200, 1f, dx = 4f, dy = -.2f)
        assertEquals(.5f, first.x, .001f)
        assertEquals(0f, first.y, .001f)
        val rotated = first.rotate()
        assertEquals(.5f, rotated.y, .001f)
        assertEquals(0f, rotated.x, .001f)
        val detail = rotated.adjust(400, 200, 10f, dx = 80f, dy = -30f)
        assertEquals(8f, detail.zoom, .001f)
        assertEquals(3.5f, detail.x, .001f)
        assertEquals(-7.5f, detail.y, .001f)
        assertEquals(1f, detail.adjust(400, 200, .001f).zoom, .001f)
    }

    @Test fun replacingFrontKeepsBookletBackAndOtherArt() {
        fun photo(type: String, data: Int) = Picture(byteArrayOf(data.toByte()), "scan", type, "image/jpeg")
        val back = photo("Back Cover", 1)
        val booklet = photo("Leaflet", 2)
        val old = photo("Front Cover", 3)
        val first = photo("Front Cover", 4)
        assertEquals(listOf(first, back, booklet), replaceFront(arrayOf(back, old, booklet), first).toList())
        assertEquals(listOf(first, back), replaceFront(arrayOf(back), first).toList())
        assertEquals(listOf(first), replaceFront(arrayOf(photo("Other", 1)), first).toList())
    }

    @Test fun wikidataPhotoOnlyAcceptsValidMediaClaims() {
        fun claim(value: String, rank: String = "normal") =
            """{"rank":"$rank","mainsnak":{"datatype":"commonsMedia","datavalue":{"value":"$value"}}}"""
        fun parse(vararg claims: String) = wikidataPortrait(Json.parseToJsonElement(
            """{"claims":{"P18":[${claims.joinToString(",")}]}}""").jsonObject)
        assertEquals("Artist.jpg", parse(claim("old.jpg"), claim("Artist.jpg", "preferred")))
        assertNull(parse(claim("stale.jpg", "deprecated"), claim("https://untrusted.com/p.jpg"), claim("one|two")))
    }
}
