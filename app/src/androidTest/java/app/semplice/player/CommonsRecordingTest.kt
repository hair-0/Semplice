package app.semplice.player

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.semplice.player.downloads.CommonsAudio
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CommonsRecordingTest {
    private val id = "YE7VzlLtp-4"
    private fun page(source: String = "https://www.youtube.com/watch?v=$id", license: String = "https://creativecommons.org/licenses/by/3.0/",
        cdn: String = "https://upload.wikimedia.org/track.webm") = buildJsonObject {
        put("ns", 6); put("pageid", 123); put("title", "File:Demo")
        putJsonArray("videoinfo") { addJsonObject {
            put("duration", 599)
            putJsonObject("extmetadata") {
                for ((key, value) in mapOf("Credit" to "<a href=\"$source\">Publisher</a>", "Artist" to "Author", "LicenseShortName" to "CC BY 3.0", "LicenseUrl" to license)) {
                    putJsonObject(key) { put("value", value) }
                }
            }
            putJsonArray("derivatives") { addJsonObject { put("src", cdn); put("type", "video/webm; codecs=\"vp9, opus\"") } }
        } }
    }

    @Test fun requiresExactSourceAndOpenLicense() {
        val recording = requireNotNull(CommonsAudio.recording(page(), id))
        assertEquals(123L, CommonsAudio.selectedPage(recording.page))
        assertTrue(recording.attribution.contains("Author"))
        assertNotNull(CommonsAudio.recording(page(source = "https://youtu.be/$id"), id))
        assertNull(CommonsAudio.recording(page(source = "https://www.youtube.com/watch?v=" + id + "x"), id))
        assertNull(CommonsAudio.recording(page(license = "https://creativecommons.org/licenses/by-nd/4.0/"), id))
        assertNull(CommonsAudio.recording(page(cdn = "https://other.example/track.webm"), id))
    }
}
