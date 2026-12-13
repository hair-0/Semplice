package app.semplice.player.design

import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Matrix
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.PowerManager
import android.view.TextureView
import android.widget.ImageView
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import app.semplice.player.data.BackgroundKind
import app.semplice.player.data.StylePage
import app.semplice.player.data.ThemeBackground
import app.semplice.player.data.ThemeImages
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal val LocalWallpaperMotion = staticCompositionLocalOf<WallpaperMotion?> { null }

/** A queue sheet, a lyrics override or an editor preview can cover the main wallpaper. */
internal class WallpaperMotion {
    private val visible = mutableStateMapOf<Any, Int>()
    private var videoKey: Any? = null
    private var stopVideo: (() -> Unit)? = null

    fun show(key: Any, priority: Int) { visible[key] = priority }
    fun hide(key: Any) { visible.remove(key) }
    fun isCurrent(key: Any) = visible.maxByOrNull { it.value }?.key === key

    // AndroidView can attach the next texture before disposing the previous one.
    // Transfer decoder ownership synchronously so a queue or preview cannot overlap it.
    fun acquireVideo(key: Any, stop: () -> Unit) {
        if (videoKey === key) return
        stopVideo?.invoke()
        videoKey = key
        stopVideo = stop
    }

    fun releaseVideo(key: Any) {
        if (videoKey !== key) return
        val stop = stopVideo
        videoKey = null
        stopVideo = null
        stop?.invoke()
    }
}

@Composable
internal fun WallpaperMotionLayer(prefs: ThemeBackground?, preview: Boolean, posterOnly: Boolean,
    content: @Composable (Modifier, Boolean) -> Unit) {
    val owners = LocalWallpaperMotion.current ?: remember { WallpaperMotion() }
    val priority = when {
        LocalStylePage.current == StylePage.QUEUE -> 4
        preview -> 3
        LocalStylePage.current == StylePage.LYRICS -> 2
        else -> 1
    }
    if (posterOnly || (priority == 1 && (prefs == null || prefs.kind == BackgroundKind.IMAGE))) {
        content(Modifier, false)
        return
    }
    val key = remember { Any() }
    var visible by remember { mutableStateOf(false) }
    DisposableEffect(owners, key, priority, visible) {
        if (visible) owners.show(key, priority)
        onDispose { owners.hide(key) }
    }
    val owner = LocalLifecycleOwner.current
    val state by owner.lifecycle.currentStateAsState()
    val active = prefs != null && prefs.visibility > 0 && prefs.kind != BackgroundKind.IMAGE &&
        visible && owners.isCurrent(key) && state.isAtLeast(Lifecycle.State.RESUMED) &&
        LocalStyleSettings.current.visual.pageMotion && allowWallpaperMotion()
    content(Modifier.onGloballyPositioned { visible = !it.boundsInWindow().isEmpty }, active)
}

@Composable
internal fun allowWallpaperMotion(): Boolean {
    val app = LocalContext.current.applicationContext
    val enabled by produceState(false, app) {
        val power = app.getSystemService(PowerManager::class.java)
        val keys = app.getSystemService(KeyguardManager::class.java)
        fun refresh() {
            value = power?.isInteractive == true && !power.isPowerSaveMode && keys?.isKeyguardLocked != true &&
                ValueAnimator.areAnimatorsEnabled()
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh()
        awaitDispose { app.unregisterReceiver(receiver) }
    }
    return enabled
}

@Composable
internal fun AnimatedWallpaper(store: ThemeImages, prefs: ThemeBackground, modifier: Modifier, poster: @Composable () -> Unit) {
    val animation by produceState<AnimatedImageDrawable?>(null, prefs.file, prefs.speed) {
        try { value = store.animation(prefs) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { value = null }
    }
    val drawable = animation ?: return poster()
    AndroidView(factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } },
        modifier = modifier, onRelease = { image ->
            (image.drawable as? AnimatedImageDrawable)?.stop()
            image.setImageDrawable(null)
        }, update = { image ->
            if (image.drawable !== drawable) {
                (image.drawable as? AnimatedImageDrawable)?.stop()
                image.setImageDrawable(drawable)
                drawable.start()
            }
        })
}

@Composable
internal fun MovieWallpaper(file: File, speed: Int, modifier: Modifier) {
    var failed by remember(file) { mutableStateOf(false) }
    val owners = LocalWallpaperMotion.current ?: remember { WallpaperMotion() }
    if (!failed) AndroidView(factory = { context ->
        MovieTexture(context).apply {
            owners.acquireVideo(this, this::releaseMovie)
            try { playMovie(file) { failed = true } }
            catch (_: Exception) { owners.releaseVideo(this); failed = true }
        }
    }, modifier = modifier, update = { it.rate(speed) }, onRelease = { owners.releaseVideo(it) })
}

/** No MediaSession, focus request, audible track or connection to the music service. */
private class MovieTexture(context: Context) : TextureView(context) {
    private var player: ExoPlayer? = null
    private var movieRatio = 0f
    private var speed = 100

    fun playMovie(file: File, failed: () -> Unit) {
        alpha = 0f
        val exo = ExoPlayer.Builder(context.applicationContext).build()
        player = exo
        exo.setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, false)
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        exo.volume = 0f
        exo.repeatMode = Player.REPEAT_MODE_ONE
        exo.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0) {
                    movieRatio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    crop()
                }
            }
            override fun onRenderedFirstFrame() {
                if (alpha == 0f) animate().alpha(1f).setDuration(120L).start()
            }
            override fun onPlayerError(error: PlaybackException) { failed() }
        })
        exo.setVideoTextureView(this)
        exo.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        exo.prepare()
        exo.playWhenReady = true
    }

    fun rate(percent: Int) {
        if (percent == speed) return
        speed = percent
        player?.setPlaybackSpeed(percent / 100f)
    }

    private fun crop() {
        if (width == 0 || height == 0 || movieRatio <= 0f) return
        val ratio = movieRatio * height / width
        setTransform(Matrix().apply {
            setScale(maxOf(1f, ratio), maxOf(1f, 1f / ratio), width / 2f, height / 2f)
        })
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        crop()
    }

    fun releaseMovie() {
        animate().cancel()
        player?.clearVideoTextureView(this)
        player?.release()
        player = null
    }
}

internal fun flowColors(key: String) = when (key) {
    "flow-dusk" -> listOf(Color(0xFFEB685C), Color(0xFFFFC977), Color(0xFF854FA8))
    "flow-meadow" -> listOf(Color(0xFF17756A), Color(0xFF96DA93), Color(0xFFF2D277))
    "flow-orchid" -> listOf(Color(0xFF552A99), Color(0xFFEE93CA), Color(0xFF94BFFF))
    else -> listOf(Color(0xFF124594), Color(0xFF50CBC7), Color(0xFFAF9AFF))
}

@Composable
internal fun FlowWallpaper(prefs: ThemeBackground, moving: Boolean, modifier: Modifier) {
    val colors = remember(prefs.file) { flowColors(prefs.file) }
    val speed by rememberUpdatedState(prefs.speed)
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (true) {
            delay(20)
            withFrameNanos { now ->
                phase = (phase + (now - previous).coerceAtMost(100_000_000) * speed / 100f / 3_500_000_000f) % 6.2831855f
                previous = now
            }
        }
    }
    Canvas(modifier) {
        val t = phase
        drawRect(colors[0])
        for (index in 1..2) {
            val angle = t + index * 3.14159f
            val middle = Offset(size.width * (.5f + .38f * sin(angle)), size.height * (.5f + .39f * cos(angle)))
            drawRect(Brush.radialGradient(listOf(colors[index], colors[index].copy(alpha = 0f)), middle, size.maxDimension * .85f))
        }
    }
}
