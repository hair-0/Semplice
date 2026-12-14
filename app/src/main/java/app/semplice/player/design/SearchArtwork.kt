package app.semplice.player.design

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import app.semplice.player.ExtensionHost

@Composable
internal fun SearchArtwork(model: ExtensionHost, url: String?, modifier: Modifier = Modifier.size(88.dp, 50.dp)) {
    key(url) {
        val bitmap by produceState<Bitmap?>(null) { value = url?.let { model.biliArtwork.load(it) } }
        CoverImage(bitmap, modifier.clip(RoundedCornerShape(6.dp)))
    }
}
