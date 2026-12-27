package app.semplice.player.design

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import app.semplice.player.ExtensionHost

@Composable
internal fun SearchArtwork(model: ExtensionHost, url: String?, modifier: Modifier) {
    key(url) {
        val bitmap by produceState<Bitmap?>(null) { value = url?.let { model.biliArtwork.load(it) } }
        CoverImage(bitmap, modifier.clip(RoundedCornerShape(6.dp)))
    }
}
