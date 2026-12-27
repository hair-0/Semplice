package app.semplice.player.design

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.semplice.player.R
import app.semplice.player.playback.LyricLine
import app.semplice.player.sempliceGraph
import java.io.File
import kotlinx.coroutines.*

private data class CardFormat(val theme: Int = 0, val size: Int = 54, val centered: Boolean = true,
    val signature: Boolean = true, val ratio: Int = 1, val font: Int = 0)

private fun renderCard(context: Context, title: String, artist: String, words: String, artwork: Bitmap?, style: CardFormat): Bitmap {
    val h = listOf(1080,1350,1920)[style.ratio]
    val result = Bitmap.createBitmap(1080,h,Bitmap.Config.ARGB_8888)
    val c = Canvas(result)
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    p.shader = LinearGradient(0f,0f,1080f,h.toFloat(),intArrayOf(0xff552a99.toInt(),0xff744fbc.toInt(),
        0xffcc80b3.toInt(),0xff94bfff.toInt()),null,Shader.TileMode.CLAMP)
    c.drawPaint(p)
    p.shader=null
    if (style.theme in 1..3 && artwork != null) {
        val layer = if (style.theme == 1) artwork else Bitmap.createScaledBitmap(artwork,15,15,true)
        val edge = minOf(layer.width,layer.height)
        val top = (layer.height-edge)/2
        val left = (layer.width-edge)/2
        c.drawBitmap(layer,Rect(left,top,left+edge,top+edge),Rect((1080-h)/2,0,(1080+h)/2,h),p)
    }
    if (style.theme == 4) {
        p.color=0xff171421.toInt()
        c.drawCircle(925f,140f,553f,p)
        p.style=Paint.Style.STROKE
        p.color=0xff39374d.toInt()
        for (radius in 240..550 step 8) c.drawCircle(925f,140f,radius.toFloat(),p)
        p.style=Paint.Style.FILL
        if (artwork != null) {
            c.save()
            c.clipPath(Path().apply { addCircle(925f,140f,230f,Path.Direction.CW) })
            c.drawBitmap(artwork,null,Rect(695,-90,1155,370),p)
            c.restore()
        }
    }
    c.drawColor(if (style.theme==0) 0x4414102e else 0x8814102e.toInt())
    if (style.theme==3) {
        p.color=0x35ffffff
        c.drawRoundRect(40f,48f,1040f,h-48f,60f,60f,p)
        p.color=0x88ffffff.toInt()
        p.style=Paint.Style.STROKE
        p.strokeWidth=2f
        c.drawRoundRect(40f,48f,1040f,h-48f,60f,60f,p)
    }
    val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = context.resources.getFont(listOf(R.font.crimsontext,R.font.inter,R.font.dancing_script)[style.font])
        color = Color.WHITE
        textSize = style.size.toFloat()
        setShadowLayer(9f,0f,2f,0x66000000)
    }
    fun layout(content: String) = StaticLayout.Builder.obtain(content,0,content.length,text,880)
        .setLineSpacing(10f,1.11f).setAlignment(if (style.centered) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL).build()
    var content = layout(words)
    while (content.height > h-380 && text.textSize > 20f) { text.textSize-=2f; content=layout(words) }
    require(content.height <= h-380)
    c.save()
    c.translate(100f,(h-content.height)/2f-28f)
    content.draw(c)
    c.restore()
    if (style.signature) {
        text.textSize=32f
        text.alpha=215
        text.typeface=context.resources.getFont(R.font.inter)
        c.save()
        c.translate(100f,h-179f)
        layout(listOf(title,artist).filter(String::isNotBlank).joinToString("   ·   ").take(50)).draw(c)
        c.restore()
    }
    text.textSize=48f
    text.typeface=context.resources.getFont(R.font.dancing_script)
    c.drawText("Semplice",100f,136f,text)
    return result
}

internal suspend fun shareCard(context: Context, bitmap: Bitmap) {
    val image = withContext(Dispatchers.IO) {
        val root = File(context.cacheDir,"lyric-cards").apply { mkdirs() }
        root.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(4).forEach { it.delete() }
        val file = File.createTempFile("Semplice-", ".png",root)
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        FileProvider.getUriForFile(context,context.packageName+".lyriccards",file)
    }
    val intent = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,image)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = ClipData.newRawUri("Semplice",image)
    context.startActivity(Intent.createChooser(intent,context.getString(R.string.player_share)))
}

@Composable
internal fun LyricCardDialog(id: String, title: String, artist: String, lines: List<LyricLine>, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val art by produceState<Bitmap?>(null,id) {
        val graph = context.sempliceGraph
        value = graph.library.track(id)?.let { graph.covers.load(it, 896) } ?: graph.covers.loadOverride(id,896)
    }
    var style by remember { mutableStateOf(CardFormat()) }
    var translation by remember { mutableStateOf(true) }
    val words = lines.joinToString("\n") { line ->
        listOfNotNull(line.text,line.translation?.takeIf { translation }).joinToString("\n")
    }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(style,art,words) {
        error=false
        preview=null
        delay(90)
        try { preview=withContext(Dispatchers.Default) { renderCard(context,title,artist,words,art,style) } }
        catch(e: CancellationException) { throw e }
        catch (_: Exception) { error=true }
    }
    DetailPanel(stringResource(R.string.eps_share_card), back, footer = {
        PillAction({
            preview?.let { bitmap -> scope.launch {
                try { shareCard(context, bitmap) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = true }
            } }
        }, enabled = preview != null) { ScriptText(stringResource(R.string.player_share)) }
    }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().height(204.dp),contentAlignment=Alignment.Center) {
                preview?.let { Image(it.asImageBitmap(),null,Modifier.fillMaxHeight()) }
                if (error) ScriptText(stringResource(R.string.action_failed))
            }
            SectionHeader(stringResource(R.string.eps_template))
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf(R.string.eps_card_gradient,R.string.eps_card_cover,R.string.eps_card_blur,R.string.eps_card_glass,
                    R.string.eps_card_vinyl).forEachIndexed { i,label ->
                    if (art != null || i !in 1..2) ChoicePill(stringResource(label),style.theme==i,{style=style.copy(theme=i)})
                }
            }
            SectionHeader(stringResource(R.string.eps_shape))
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("1∶1","4∶5","9∶16").forEachIndexed { i,k -> ChoicePill(k,style.ratio==i,{style=style.copy(ratio=i)}) }
            }
            SectionHeader(stringResource(R.string.eps_font))
            FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("Crimson Text","Inter","Dancing Script").forEachIndexed { i,k -> ChoicePill(k,style.font==i,{style=style.copy(font=i)}) }
            }
            ValueSlider(stringResource(R.string.eps_font_size),style.size,30..96,"px",{style=style.copy(size=it)},"share-size")
            if (lines.any { it.translation != null }) SwitchRow(stringResource(R.string.eps_translation),null,translation,true,"card-translation") {translation=it}
            SwitchRow(stringResource(R.string.eps_align),null,style.centered,true,"card-align") {style=style.copy(centered=it)}
            SwitchRow(stringResource(R.string.eps_signature),null,style.signature,true,"card-title") {style=style.copy(signature=it)}
        }
    }
}
