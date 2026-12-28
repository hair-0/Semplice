package app.semplice.player.design

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.semplice.player.R
import app.semplice.player.ai.AiFailure
import java.io.ByteArrayOutputStream
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@Composable
internal fun coverPicker(model: app.semplice.player.ExtensionHost, id: String): () -> Unit {
    val scope = rememberCoroutineScope()
    var targetJson by rememberSaveable { mutableStateOf<String?>(null) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it == null) targetJson = null
        chosen = it?.toString()
    }
    val uri = chosen
    val target = targetJson
    if (uri != null && target != null) key(uri, target) {
        val edit = remember { Json.decodeFromString<app.semplice.player.CoverTarget>(target) }
        CropDialog(model, edit, Uri.parse(uri)) { targetJson = null; chosen = null }
    }
    return {
        scope.launch {
            try {
                targetJson = Json.encodeToString(model.coverTarget(id))
                picker.launch(arrayOf("image/*"))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { targetJson = null; model.showMessage(R.string.cover_failed) }
        }
    }
}

// Positions use crop-square units, so rotation and screen size cannot change the saved result.
@kotlinx.serialization.Serializable
internal data class CropFrame(val turn: Int = 0, val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    fun adjust(w: Int, h: Int, factor: Float, dx: Float = 0f, dy: Float = 0f,
        focusX: Float = 0f, focusY: Float = 0f): CropFrame {
        val z = (zoom * factor).coerceIn(1f, 8f)
        val scale = z / zoom
        fun clamp(length: Int, point: Float, shift: Float, focus: Float): Float {
            val limit = ((length * z / min(w, h) - 1f) / 2f).coerceAtLeast(0f)
            return (focus + (point - focus) * scale + shift).coerceIn(-limit, limit)
        }
        return copy(zoom = z, x = clamp(if (turn % 2 == 0) w else h, x, dx, focusX),
            y = clamp(if (turn % 2 == 0) h else w, y, dy, focusY))
    }
    fun rotate() = copy(turn = (turn + 1) % 4, x = -y, y = x)
    fun matrix(bitmap: Bitmap, edge: Float) = Matrix().apply {
        val scale = edge * zoom / min(bitmap.width, bitmap.height)
        setTranslate(-bitmap.width / 2f, -bitmap.height / 2f)
        postScale(scale, scale)
        postRotate(turn * 90f)
        postTranslate((x + .5f) * edge, (y + .5f) * edge)
    }

    fun export(bitmap: Bitmap): ByteArray {
        val edge = (min(bitmap.width, bitmap.height) / zoom).toInt().coerceIn(1, 1024)
        val result = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        return try {
            android.graphics.Canvas(result).drawBitmap(bitmap, matrix(bitmap, edge.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
            ByteArrayOutputStream().use {
                check(result.compress(if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 94, it))
                it.toByteArray()
            }
        } finally { result.recycle() }
    }
}

@Composable
internal fun CoverDestination(toFile: Boolean, change: (Boolean) -> Unit) {
    SwitchRow(stringResource(R.string.metadata_save_file), if (toFile) null else stringResource(R.string.metadata_save_local),
        toFile, true, "cover-write-file", change)
}

@Composable
internal fun CropDialog(model: app.semplice.player.ExtensionHost, target: app.semplice.player.CoverTarget, uri: Uri,
    portrait: app.semplice.player.info.PortraitBytes? = null, artist: String = "", close: () -> Unit) {
    val context = LocalContext.current
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val defaults = LocalStyleSettings.current
    var toFile by rememberSaveable(target.id) { mutableStateOf(target.uri != null && defaults.writeFileTags) }
    var problem by remember(target.id, uri) { mutableIntStateOf(0) }
    var circle by rememberSaveable { mutableStateOf(defaults.visual.roundCover || target.id.startsWith("artist-cover:")) }
    val saver = remember { androidx.compose.runtime.saveable.Saver<CropFrame, String>(
        save = { Json.encodeToString(it) }, restore = { Json.decodeFromString<CropFrame>(it) }) }
    var frame by rememberSaveable(stateSaver = saver) { mutableStateOf(CropFrame()) }
    val authorize = rememberWriteAuthorization(model)
    val scope = rememberCoroutineScope()
    LaunchedEffect(uri) {
        image = try {
            withContext(Dispatchers.IO) {
                // ImageDecoder applies the EXIF orientation before we calculate crop coordinates.
                ImageDecoder.decodeBitmap(if (portrait == null) ImageDecoder.createSource(context.contentResolver, uri)
                    else ImageDecoder.createSource(java.nio.ByteBuffer.wrap(portrait.data))) { decoder, info, _ ->
                    val edge = maxOf(info.size.width, info.size.height)
                    require(edge in 1..32768)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    if (edge > 2048) decoder.setTargetSize((info.size.width * 2048 / edge).coerceAtLeast(1),
                        (info.size.height * 2048 / edge).coerceAtLeast(1))
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true; null }
    }
    val bitmap = image
    GlassAlert(onDismissRequest = { if (!saving) close() }, title = { ScriptText(stringResource(R.string.cover_crop)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (bitmap == null) {
                    if (failed) ScriptText(stringResource(R.string.cover_failed)) else CircularProgressIndicator()
                } else {
                    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
                    Canvas(Modifier.widthIn(max = 330.dp).fillMaxWidth().aspectRatio(1f)
                        .clip(if (circle) CircleShape else RectangleShape).testTag("crop-viewport")
                        .pointerInput(bitmap, saving) {
                            if (!saving) detectTransformGestures { center, delta, zoom, _ ->
                                val edge = size.width.toFloat().coerceAtLeast(1f)
                                frame = frame.adjust(bitmap.width, bitmap.height, zoom, delta.x / edge, delta.y / edge,
                                    center.x / edge - .5f, center.y / edge - .5f)
                            }
                        }) {
                        drawContext.canvas.nativeCanvas.drawBitmap(bitmap, frame.matrix(bitmap, size.width), paint)
                    }
                    Slider(frame.zoom, { frame = frame.adjust(bitmap.width, bitmap.height, it / frame.zoom) },
                        enabled = !saving, valueRange = 1f..8f)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        SmallAction({ frame = frame.rotate() }, enabled = !saving) { ScriptText(stringResource(R.string.crop_turn)) }
                        SmallAction({ frame = CropFrame() }, enabled = !saving) { ScriptText(stringResource(R.string.crop_reset)) }
                        SmallAction({ circle = !circle }, enabled = !saving) {
                            ScriptText(stringResource(if (circle) R.string.crop_square else R.string.crop_circle))
                        }
                    }
                    if (target.uri != null) CoverDestination(toFile) { if (!saving) toFile = it }
                    if (problem != 0) ScriptText(stringResource(problem), color = androidx.compose.material.MaterialTheme.colors.error)
                    if (saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = { PillAction({
            if (bitmap != null && !saving) {
                saving = true
                problem = 0
                scope.launch {
                    try {
                        val bytes = withContext(Dispatchers.Default) { frame.export(bitmap) }
                        val result = if (portrait == null) {
                            model.savePickedCover(target, bytes, toFile, authorize).also {
                                if (target.id.startsWith("artist-cover:")) context.getSharedPreferences("artist-credits", 0).edit().remove(target.id).apply()
                            }
                        } else model.changeJournal.record(target.id, artist, "ARTIST", portrait.credit.source) {
                            model.savePickedCover(target, bytes, false, authorize).also {
                                context.getSharedPreferences("artist-credits", 0).edit().putString(target.id, Json.encodeToString(portrait.credit)).apply()
                                model.covers.invalidate(target.id)
                            }
                        }
                        model.showMessage(when (result) {
                            app.semplice.player.AiApplied.FILE -> R.string.cover_ok
                            app.semplice.player.AiApplied.LOCAL -> R.string.cover_custom_saved
                        })
                        close()
                    } catch (e: CancellationException) { throw e }
                    catch (failure: app.semplice.player.MetadataWriteFailure) { problem = failure.reason }
                    catch (_: AiFailure) { model.showMessage(R.string.ai_changed); close() }
                    catch (_: Exception) { problem = R.string.cover_failed }
                    finally { saving = false }
                }
            }
        }, enabled = bitmap != null && !saving) { ScriptText(stringResource(if (toFile) R.string.metadata_save_file else R.string.save)) } },
        dismissButton = { SmallAction(close, enabled = !saving) { ScriptText(stringResource(R.string.cancel)) } })
}
