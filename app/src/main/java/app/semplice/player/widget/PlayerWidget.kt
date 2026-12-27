package app.semplice.player.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Bundle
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
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

internal val palette = listOf(0xff583884, 0xff215264, 0xff822d4a, 0xff24212c).map { it.toInt() }

internal fun Context.widgetPrefs(id: Int) = getSharedPreferences("widget-"+id,Context.MODE_PRIVATE)
private fun Context.widgets() = AppWidgetManager.getInstance(this).getAppWidgetIds(ComponentName(this, PlayerWidget::class.java))

class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(context)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = update(context)
    override fun onDeleted(context: Context, ids: IntArray) {
        ids.forEach { context.deleteSharedPreferences("widget-"+it) }
        WidgetPlayback.layoutChanged()
        WidgetPlayback.refresh()
    }

    private fun update(context: Context) {
        WidgetPlayback.layoutChanged()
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
                    // An old launcher button may outlive its row or the history preference.
                    val key = action.substringAfterLast('.')
                    if (key == "recent" || key == "starred") {
                        val current = app.sempliceGraph.widgetShortcuts().first()
                        if (key == "recent" && current.recent.none { it.mediaId == intent.getStringExtra("track") })
                            return@withTimeout
                        if (key == "starred" && current.favorite?.id != intent.getLongExtra("list", -1))
                            return@withTimeout
                    }
                    client.connect()
                    client.now.first { it.connected || it.error }
                    if (client.now.value.error) return@withTimeout
                    when (key) {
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
                            when (key) {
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
    private val layoutChanges = MutableStateFlow(0L)
    fun layoutChanged() { layoutChanges.update { it + 1 } }

    // Only watch Room while the launcher has a variant that displays shortcuts.
    // The service may be stopped when the user clears or disables history.
    suspend fun watchShortcuts(context: Context) {
        layoutChanges.collectLatest {
            try {
                if (layouts(context).values.none { it.showsShortcuts }) return@collectLatest
                context.sempliceGraph.widgetShortcuts().collect {
                    withContext(Dispatchers.Main.immediate) { reload(context) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Retry when the widget host sends its next update.
            }
        }
    }

    private var running: Job? = null
    private val revision = AtomicLong()
    fun refresh() { updates.value = revision.incrementAndGet() }

    suspend fun reload(context: Context) {
        if (running?.isActive == true) refresh() else {
            revision.incrementAndGet()
            draw(context, null)
        }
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
                    try {
                        val layouts = layouts(app)
                        if (layouts.isEmpty()) return@collectLatest
                        val shortcuts = shortcuts(app, layouts)
                        val song = player.currentMediaItem?.asQueueSong()
                        if (song == null) return@collectLatest draw(app, null, layouts, shortcuts)
                        val graph = app.sempliceGraph
                        val track = graph.library.track(song.id)
                        val cover = track?.let { graph.covers.load(it, 192) }?.let {
                            if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it
                        }
                        val needsLyrics = layouts.values.any { it.needsLyrics }
                        val timedUpdates = layouts.values.any { it.showsProgress }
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
                                    draw(app, Snapshot(song.id,name,song.artist,player.isPlaying,position,player.duration,cover,sheet), layouts, shortcuts)
                                    if (!player.isPlaying || !timedUpdates) break
                                    val next = sheet.lines.getOrNull(sheet.activeAt(position)+1)?.timeMs
                                    delay(if (next == null) 15_000 else ((next-position)/player.playbackParameters.speed).toLong().coerceIn(750,15000))
                                }
                                // Keep observing edits while paused without polling the playback position.
                                awaitCancellation()
                            } finally { watcher.cancel() }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        // A vanished launcher must not end observation for future widgets.
                        try { draw(app, null) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { /* Retry on the next player event. */ }
                    }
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

    private suspend fun layouts(context: Context) = withContext(Dispatchers.IO) {
        val manager = AppWidgetManager.getInstance(context)
        val scale = context.resources.configuration.fontScale
        context.widgets().associateWith { id ->
            val preferred = context.widgetPrefs(id).getInt("layout", 0)
            widgetVariants(manager.getAppWidgetOptions(id), preferred, scale)
        }
    }

    private suspend fun shortcuts(context: Context, layouts: Map<Int, WidgetVariants>) =
        if (layouts.values.any { it.showsShortcuts }) context.sempliceGraph.widgetShortcuts().first()
        else WidgetShortcuts()

    private suspend fun draw(context: Context, song: Snapshot?) {
        val start = revision.get()
        val layouts = layouts(context)
        val shortcuts = shortcuts(context, layouts)
        if (revision.get() == start) draw(context, song, layouts, shortcuts)
    }

    private suspend fun draw(
        context: Context, song: Snapshot?, layouts: Map<Int, WidgetVariants>, shortcuts: WidgetShortcuts,
    ) = withContext(Dispatchers.IO) {
        val manager = AppWidgetManager.getInstance(context)
        val revisionAtStart = revision.get()
        for ((id, variants) in layouts) {
            val preferences = context.widgetPrefs(id)
            val art = song?.cover ?: androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.mipmap.gram_light)?.toBitmap(128,128)
            val color = if (art != null && preferences.getBoolean("art",false))
                Bitmap.createScaledBitmap(art,1,1,true).getPixel(0,0) else palette[preferences.getInt("tint",0).coerceIn(palette.indices)]
            val back = Bitmap.createBitmap(360,180,Bitmap.Config.ARGB_8888)
            val radius = preferences.getInt("radius",25).toFloat().coerceIn(0f,48f)
            Canvas(back).drawRoundRect(0f,0f,360f,180f,radius,radius,Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = Color.argb(preferences.getInt("alpha",90).coerceIn(20,100)*255/100,Color.red(color)/2,Color.green(color)/2,Color.blue(color)/2)
            })
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val open = PendingIntent.getActivity(context,0, Intent(context,PlayerActivity::class.java)
                .setAction(PlaybackService.OPEN_PLAYER).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),flags)
            fun command(action: String, value: Intent.() -> Unit = {}) = PendingIntent.getBroadcast(context,id,
                Intent(context,PlayerWidget::class.java).setAction("app.semplice.player.widget."+action).apply(value),flags)
            val views = variants.render { layout ->
                layout.createViews(context).apply {
                    setImageViewBitmap(R.id.widget_back,back)
                    setOnClickPendingIntent(R.id.widget_view,open)
                    setOnClickPendingIntent(R.id.widget_settings,PendingIntent.getActivity(context,id,
                        Intent(context,WidgetStyleActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id),flags))
                    setTextViewText(R.id.widget_title,song?.name ?: context.getString(R.string.app_name))
                    setTextViewText(R.id.widget_artist,song?.artist ?: context.getString(R.string.eps_widget_pick))
                    if (layout.kind != 1 && layout.kind != 5) setImageViewBitmap(R.id.widget_cover, art)
                    val playing = song?.playing == true
                    setImageViewResource(R.id.widget_toggle,if (playing) R.drawable.lucide_pause else R.drawable.lucide_play)
                    setContentDescription(R.id.widget_toggle,context.getString(if (playing) R.string.pause else R.string.play))
                    setOnClickPendingIntent(R.id.widget_toggle,command("toggle"))
                    setOnClickPendingIntent(R.id.widget_previous,command("previous"))
                    setOnClickPendingIntent(R.id.widget_next,command("next"))
                    setProgressBar(R.id.widget_progress,1000,if (song != null && song.duration > 0)
                        (song.position*1000/song.duration).toInt().coerceIn(0,1000) else 0,false)
                    if (layout.kind == 5) {
                        val lyric = song?.sheet?.let { it.lines.getOrNull(it.activeAt(song.position))?.text }
                        setTextViewText(R.id.widget_lyric,lyric ?: song?.artist.orEmpty())
                        setImageViewBitmap(R.id.widget_record,vinyl(art))
                    }
                    if (layout.kind == 3) {
                        val recent = shortcuts.recent.firstOrNull { it.mediaId != song?.id }
                        val favorite = shortcuts.favorite
                        setTextViewText(R.id.widget_recent, recent?.let { "↻  "+it.title } ?: context.getString(R.string.eps_widget_recent))
                        setTextViewText(R.id.widget_starred, favorite?.let { "★  "+it.name } ?: context.getString(R.string.eps_widget_favorites))
                        setOnClickPendingIntent(R.id.widget_recent,if (recent == null) open else command("recent") { putExtra("track",recent.mediaId) })
                        setOnClickPendingIntent(R.id.widget_starred,if (favorite == null) open else command("starred") { putExtra("list",favorite.id) })
                    }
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
