package app.semplice.player.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import androidx.media3.common.Player
import app.semplice.player.PlayerActivity
import app.semplice.player.R
import app.semplice.player.playback.*
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.atomic.AtomicLong

internal fun widgetLayout(width: Int, height: Int, preferred: Int): Int {
    if (height < 96 || preferred == 1) return 1
    if (width < 200 || preferred == 2) return 2
    if (preferred == 4) return 4
    if (height >= 224 && preferred != 3) return 5
    if (height >= 174 && preferred != 5) return 3
    return 4
}

internal val palette = listOf(0xff583884, 0xff215264, 0xff822d4a, 0xff24212c).map { it.toInt() }

internal fun Context.widgetPrefs(id: Int) = getSharedPreferences("widget-"+id,Context.MODE_PRIVATE)
private fun Context.widgets() = AppWidgetManager.getInstance(this).getAppWidgetIds(ComponentName(this, PlayerWidget::class.java))

class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = update(context)
    override fun onDeleted(context: Context, ids: IntArray) {
        ids.forEach { context.deleteSharedPreferences("widget-"+it) }
        WidgetPlayback.refresh()
    }

    private fun update(context: Context) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try { withTimeoutOrNull(6500) { WidgetPlayback.reload(context) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* A removed widget can race an update. */ }
            finally { pending?.finish() }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action.orEmpty()
        if (!action.startsWith("app.semplice.player.widget.")) return super.onReceive(context, intent)
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.Main.immediate).launch {
            val client = PlaybackClient(app)
            try {
                withTimeout(7000) {
                    client.connect()
                    client.now.first { it.connected || it.error }
                    if (client.now.value.error) return@withTimeout
                    when (action.substringAfterLast('.')) {
                        "starred" -> {
                            val tracks = app.sempliceGraph.db.library().playlistTracksForQueue(intent.getLongExtra("list",-1))
                            if (tracks.isNotEmpty()) client.play(tracks.map { it.asMediaItem() },0)
                        }
                        "recent" -> {
                            val track = app.sempliceGraph.library.track(intent.getStringExtra("track").orEmpty())
                            if (track?.available == true) client.play(listOf(track.asMediaItem()),0)
                        }
                        else -> {
                            client.now.first { it.song != null }
                            when (action.substringAfterLast('.')) {
                                "previous" -> client.previous()
                                "next" -> client.next()
                                "toggle" -> client.toggle()
                            }
                        }
                    }
                }
            } catch (_: Exception) { WidgetPlayback.refresh() }
            finally { client.close(); pending.finish() }
        }
    }
}

private data class Snapshot(val id: String, val name: String, val artist: String, val playing: Boolean,
    val position: Long, val duration: Long, val cover: Bitmap?, val sheet: LyricSheet)

internal object WidgetPlayback {
    private val updates = MutableStateFlow(0L)
    private var running: Job? = null
    private val revision = AtomicLong()
    fun refresh() { updates.value = revision.incrementAndGet() }

    suspend fun reload(context: Context) {
        if (running?.isActive == true) refresh() else draw(context, null)
    }

    fun attach(context: Context, player: Player, scope: CoroutineScope) {
        val app = context.applicationContext
        running?.cancel()
        val listener = object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_PLAYBACK_PARAMETERS_CHANGED, Player.EVENT_PLAYER_ERROR)) refresh()
            }
        }
        running = scope.launch {
            player.addListener(listener)
            try {
                updates.collectLatest {
                    delay(120)
                    val ids = app.widgets()
                    if (ids.isEmpty()) return@collectLatest
                    try {
                        val song = player.currentMediaItem?.asQueueSong()
                        if (song == null) return@collectLatest draw(app, null)
                        val graph = app.sempliceGraph
                        val track = graph.library.track(song.id)
                        val cover = track?.let { graph.covers.load(it, 192) }?.let {
                            if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it
                        }
                        val needsLyrics = ids.any { style(app,it) == 5 }
                        val sheet = if (needsLyrics) graph.languages.sheet(song.id, song.title,
                            graph.lyrics.load(song.id,graph.library.grantedTreeDocument(song.id)),rememberSource=false)
                            else LyricSheet()
                        val name = graph.languages.title(song.id,song.title)
                        coroutineScope {
                            val watcher = launch {
                                combine(graph.covers.revision(song.id), graph.lyrics.revision, graph.languages.revision) {
                                    coverRev, lyricRev, languageRev -> Triple(coverRev, lyricRev, languageRev)
                                }.drop(1).collect { refresh() }
                            }
                            try {
                                while (isActive) {
                                    val position = player.currentPosition.coerceAtLeast(0)
                                    draw(app, Snapshot(song.id,name,song.artist,player.isPlaying,position,player.duration,cover,sheet))
                                    if (!player.isPlaying) break
                                    val next = sheet.lines.getOrNull(sheet.activeAt(position)+1)?.timeMs
                                    delay(if (next == null) 15_000 else ((next-position)/player.playbackParameters.speed).toLong().coerceIn(750,15000))
                                }
                                // Keep observing edits while paused without polling the playback position.
                                awaitCancellation()
                            } finally { watcher.cancel() }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { draw(app, null) }
                }
            } finally { player.removeListener(listener) }
        }
    }

    fun detach(context: Context) {
        running?.cancel()
        running = null
        val app = context.applicationContext
        CoroutineScope(Dispatchers.Main).launch {
            runCatching { if (app.widgets().isNotEmpty()) reload(app) }
        }
    }

    private fun style(context: Context, id: Int): Int {
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(id)
        return widgetLayout(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,250),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,110),context.widgetPrefs(id).getInt("layout",0))
    }

    private suspend fun draw(context: Context, song: Snapshot?) = withContext(Dispatchers.IO) {
        val manager = AppWidgetManager.getInstance(context)
        val graph = context.sempliceGraph
        val revisionAtStart = revision.get()
        for (id in context.widgets()) {
            val layout = style(context,id)
            val preferences = context.widgetPrefs(id)
            val art = song?.cover ?: androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.mipmap.gram_light)?.toBitmap(128,128)
            val color = if (art != null && preferences.getBoolean("art",false))
                Bitmap.createScaledBitmap(art,1,1,true).getPixel(0,0) else palette[preferences.getInt("tint",0).coerceIn(palette.indices)]
            val back = Bitmap.createBitmap(360,180,Bitmap.Config.ARGB_8888)
            val radius = preferences.getInt("radius",25).toFloat().coerceIn(0f,48f)
            Canvas(back).drawRoundRect(0f,0f,360f,180f,radius,radius,Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = Color.argb(preferences.getInt("alpha",90)*255/100,Color.red(color)/2,Color.green(color)/2,Color.blue(color)/2)
            })
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val open = PendingIntent.getActivity(context,0, Intent(context,PlayerActivity::class.java)
                .setAction(PlaybackService.OPEN_PLAYER).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),flags)
            fun command(action: String, value: Intent.() -> Unit = {}) = PendingIntent.getBroadcast(context,id,
                Intent(context,PlayerWidget::class.java).setAction("app.semplice.player.widget."+action).apply(value),flags)
            val views = RemoteViews(context.packageName,R.layout.player_widget)
            with(views) {
                fun show(view: Int, visible: Boolean) = setViewVisibility(view, if (visible) View.VISIBLE else View.GONE)
                setImageViewBitmap(R.id.widget_back,back)
                setOnClickPendingIntent(R.id.widget_view,open)
                setOnClickPendingIntent(R.id.widget_settings,PendingIntent.getActivity(context,id,
                    Intent(context,WidgetStyleActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id),flags))
                show(R.id.widget_info,layout != 1)
                show(R.id.widget_titles,layout != 2)
                show(R.id.widget_previous,layout != 2)
                show(R.id.widget_next,layout != 2)
                show(R.id.widget_progress,layout >= 3)
                show(R.id.widget_cover,layout != 5)
                show(R.id.widget_record,layout == 5)
                show(R.id.widget_lyric,layout == 5)
                show(R.id.widget_recent,layout == 3)
                show(R.id.widget_starred,layout == 3)
                setTextViewText(R.id.widget_title,song?.name ?: context.getString(R.string.app_name))
                setTextViewText(R.id.widget_artist,song?.artist ?: context.getString(R.string.eps_widget_pick))
                setImageViewBitmap(R.id.widget_cover,art)
                val playing = song?.playing == true
                setImageViewResource(R.id.widget_toggle,if (playing) R.drawable.lucide_pause else R.drawable.lucide_play)
                setContentDescription(R.id.widget_toggle,context.getString(if (playing) R.string.pause else R.string.play))
                setOnClickPendingIntent(R.id.widget_toggle,command("toggle"))
                setOnClickPendingIntent(R.id.widget_previous,command("previous"))
                setOnClickPendingIntent(R.id.widget_next,command("next"))
                setProgressBar(R.id.widget_progress,1000,if (song != null && song.duration > 0)
                    (song.position*1000/song.duration).toInt().coerceIn(0,1000) else 0,false)
                if (layout == 5) {
                    val lyric = song?.sheet?.let { it.lines.getOrNull(it.activeAt(song.position))?.text }
                    setTextViewText(R.id.widget_lyric,lyric ?: song?.artist.orEmpty())
                    setImageViewBitmap(R.id.widget_record,vinyl(art))
                }
                if (layout == 3) {
                    val recent = if (graph.settings.settings.first().recordHistory) graph.db.history().recent().first()
                        .firstOrNull { it.mediaId != song?.id && !it.mediaId.startsWith("plugin:") } else null
                    val favorite = graph.db.library().playlists().first().firstOrNull { it.starred && it.count > 0 }
                    setTextViewText(R.id.widget_recent, recent?.let { "↻  "+it.title } ?: context.getString(R.string.eps_widget_recent))
                    setTextViewText(R.id.widget_starred, favorite?.let { "★  "+it.name } ?: context.getString(R.string.eps_widget_favorites))
                    setOnClickPendingIntent(R.id.widget_recent,if (recent == null) open else command("recent") { putExtra("track",recent.mediaId) })
                    setOnClickPendingIntent(R.id.widget_starred,if (favorite == null) open else command("starred") { putExtra("list",favorite.id) })
                }
            }
            if (revision.get() == revisionAtStart) runCatching { manager.updateAppWidget(id,views) }
        }
    }

    private fun vinyl(art: Bitmap?): Bitmap {
        val bitmap = Bitmap.createBitmap(260,260,Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.color = Color.rgb(24,23,31)
        canvas.drawCircle(130f,130f,128f,paint)
        paint.style = Paint.Style.STROKE
        paint.color = Color.rgb(52,51,60)
        for (r in 72..125 step 5) canvas.drawCircle(130f,130f,r.toFloat(),paint)
        canvas.clipPath(Path().apply { addCircle(130f,130f,68f,Path.Direction.CW) })
        if (art != null) canvas.drawBitmap(art,null,Rect(62,62,198,198),paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK
        canvas.drawCircle(130f,130f,5f,paint)
        return bitmap
    }
}
