package app.semplice.player.design

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.data.ExportCheckException
import app.semplice.player.data.stageExport
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlinx.coroutines.*

private const val ICON_LIMIT = 10 * 1024 * 1024

internal fun readPersonalIcon(context: Context, uri: Uri): Bitmap {
    val bytes = ByteArrayOutputStream()
    checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
        val block = ByteArray(65536)
        while (true) {
            val n = input.read(block)
            if (n < 0) break
            require(bytes.size() + n <= ICON_LIMIT)
            bytes.write(block, 0, n)
        }
    }
    return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes.toByteArray()))) { decoder, info, _ ->
        require(info.mimeType in setOf("image/png","image/jpeg","image/webp") && !info.isAnimated)
        val w = info.size.width
        val h = info.size.height
        val edge = maxOf(w, h)
        require(minOf(w, h) >= 192 && edge <= 32768)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        if (edge > 2048) decoder.setTargetSize(w * 2048 / edge, h * 2048 / edge)
    }
}

private fun croppedIcon(bitmap: Bitmap, crop: CropFrame, edge: Int) =
    Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888).apply {
        android.graphics.Canvas(this).drawBitmap(bitmap, crop.matrix(bitmap, edge.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
    }

@Composable
internal fun PersonalIconDialog(close: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val shortcuts = remember(context) { context.getSystemService(ShortcutManager::class.java) }
    val canPin = shortcuts?.isRequestPinShortcutSupported == true
    val scope = rememberCoroutineScope()
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var help by rememberSaveable { mutableStateOf(false) }
    var uri by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var crop by rememberSaveable(uri, stateSaver = androidx.compose.runtime.saveable.Saver<CropFrame, List<Float>>(
        save = { listOf(it.turn.toFloat(),it.zoom,it.x,it.y) }, restore = { CropFrame(it[0].toInt(),it[1],it[2],it[3]) }
    )) { mutableStateOf(CropFrame()) }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { result -> if (result != null) uri = result.toString() }
    LaunchedEffect(uri) {
        val item = uri ?: return@LaunchedEffect
        failed = false
        image = null
        try { image = withContext(Dispatchers.IO) { readPersonalIcon(context, Uri.parse(item)) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true; uri = null }
    }
    fun error() { Toast.makeText(context, R.string.action_failed, Toast.LENGTH_SHORT).show() }
    val export = rememberLauncherForActivityResult(CreateDocument("image/png")) { dest ->
        if (dest != null) scope.launch {
            try {
                val source = image ?: withContext(Dispatchers.IO) { readPersonalIcon(context, Uri.parse(requireNotNull(uri))) }
                withContext(Dispatchers.IO) {
                    val icon = croppedIcon(source, crop, 1024)
                    try { context.stageExport(dest) {
                        check(icon.compress(Bitmap.CompressFormat.PNG, 100, it))
                    } } finally { icon.recycle() }
                }
                Toast.makeText(context, R.string.eps_icon_done, Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) { throw e }
            catch (e: ExportCheckException) { Toast.makeText(context, e.messageId, Toast.LENGTH_LONG).show() }
            catch (_: Exception) { error() }
        }
    }
    val bitmap = image
    GlassAlert(close, title = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScriptText(stringResource(R.string.launcher_icon_title), Modifier.weight(1f))
            GlyphButton(Glyph.Help, stringResource(R.string.eps_icon_help), { help = !help }, Modifier.testTag("launcher-icon-help"))
        }
    }, text = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            if (help) ScriptText(stringResource(R.string.eps_icon_specs), Modifier.testTag("launcher-icon-specs"))
            if (failed) ScriptText(stringResource(R.string.eps_icon_fail), color = MaterialTheme.colors.error)
            if (uri != null && bitmap == null) CircularProgressIndicator()
            if (bitmap != null) {
                val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
                Canvas(Modifier.sizeIn(maxWidth = 248.dp, maxHeight = 248.dp).fillMaxWidth().aspectRatio(1f).clipToBounds()
                    .pointerInput(bitmap) { detectTransformGestures { focus, move, zoom, _ ->
                        val edge = size.width.coerceAtLeast(1).toFloat()
                        crop = crop.adjust(bitmap.width,bitmap.height,zoom,move.x/edge,move.y/edge,focus.x/edge-.5f,focus.y/edge-.5f)
                    } }) {
                    drawContext.canvas.nativeCanvas.drawBitmap(bitmap, crop.matrix(bitmap,size.width), paint)
                    drawCircle(Color.Black.copy(alpha=.36f), size.width*.49f, style=Stroke(3.dp.toPx()))
                    drawCircle(Color.White, size.width*.49f, style=Stroke(1.dp.toPx()))
                }
                ScriptText(stringResource(R.string.eps_icon_preview), style = MaterialTheme.typography.caption)
                Slider(crop.zoom, { crop = crop.adjust(bitmap.width,bitmap.height,it/crop.zoom) }, valueRange=1f..8f)
                Row {
                    SmallAction({ crop=crop.rotate() }) { ScriptText(stringResource(R.string.crop_turn)) }
                    SmallAction({ crop=CropFrame() }) { ScriptText(stringResource(R.string.crop_reset)) }
                }
            }
            if (!canPin) ScriptText(stringResource(R.string.eps_icon_no))
            PillAction({ picker.launch(arrayOf("image/png","image/jpeg","image/webp")) },Modifier.testTag("launcher-icon-import")) {
                ScriptText(stringResource(R.string.eps_icon_choose))
            }
            if (bitmap != null) {
                SmallAction({ export.launch("Semplice.png") }) { ScriptText(stringResource(R.string.eps_icon_export)) }
                if (canPin) PillAction({
                    try {
                        val manager = requireNotNull(shortcuts)
                        val shortcut = ShortcutInfo.Builder(context,"personal-launcher")
                            .setShortLabel(resources.getString(R.string.app_name))
                            .setIcon(Icon.createWithBitmap(croppedIcon(bitmap,crop,manager.iconMaxWidth.coerceIn(48,384))))
                            .setIntent(Intent(Intent.ACTION_MAIN).setClassName(context,context.packageName + ".MainActivity")
                                .addCategory(Intent.CATEGORY_LAUNCHER)).build()
                        if (manager.pinnedShortcuts.any { it.id == shortcut.id }) {
                            if (!manager.updateShortcuts(listOf(shortcut))) error()
                        } else if (!manager.requestPinShortcut(shortcut,null)) error()
                    } catch (_: Exception) { error() }
                }) { ScriptText(stringResource(R.string.eps_icon_pin)) }
            }
        }
    }, confirmButton = { SmallAction(close) { ScriptText(stringResource(R.string.done)) } })
}
