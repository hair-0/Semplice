package app.semplice.player

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.semplice.player.data.*
import app.semplice.player.design.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BetaVisualDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun unfilteredPhotoMatchesReferenceInBothThemesAndPreview() {
        val store = InstrumentationRegistry.getInstrumentation().targetContext.sempliceGraph.themeImages
        val color = 0xff214578.toInt()
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val image = WallpaperImage(bitmap, color, color)
        val photo = ThemeBackground("a".repeat(32) + ".png", blur = 0, visibility = 100)
        var night by mutableStateOf(false)
        var preview by mutableStateOf(false)
        compose.setContent {
            SempliceTheme(AppSettings(theme = if (night) ThemeMode.DARK else ThemeMode.LIGHT), false) {
                Box(Modifier.size(120.dp).testTag("reference")) {
                    Wallpaper(store, photo, night, Modifier.matchParentSize(), editorPreview = preview, prepared = image)
                }
            }
        }
        for (dark in listOf(false, true)) for (editor in listOf(true, false)) {
            compose.runOnIdle { night = dark; preview = editor }
            compose.waitForIdle()
            val pixels = compose.onNodeWithTag("reference").captureToImage().toPixelMap()
            val result = pixels[pixels.width / 2, pixels.height / 2].toArgb()
            for (shift in listOf(0, 8, 16)) {
                assertEquals(((color shr shift) and 255).toDouble(), ((result shr shift) and 255).toDouble(), 2.0)
            }
        }
    }
}
