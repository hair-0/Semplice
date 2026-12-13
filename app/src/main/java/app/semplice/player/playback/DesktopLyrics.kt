package app.semplice.player.playback

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.Player
import app.semplice.player.R
import app.semplice.player.sempliceGraph
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal enum class DesktopLineMode { ONE, TWO, BILINGUAL }

@Serializable
internal data class DesktopLyricStyle(
    val enabled: Boolean = false,
    val locked: Boolean = false,
    val lines: DesktopLineMode = DesktopLineMode.TWO,
    val hidePaused: Boolean = true,
    val hideInApp: Boolean = true,
    val textSize: Int = 20,
    val font: String = "sans-serif",
    val color: Int = 0xffffffff.toInt(),
    val background: Int = 0xff101116.toInt(),
    val backgroundOpacity: Int = 48,
    val opacity: Int = 95,
    val outline: Int = 1,
    val highlight: Boolean = true,
    val highlightColor: Int = 0xff89c2ff.toInt(),
)

internal class DesktopLyricPreferences(context: Context) {
    private val store = context.getSharedPreferences("desktop-lyrics", Context.MODE_PRIVATE)
    val style = MutableStateFlow(runCatching {
        Json.decodeFromString<DesktopLyricStyle>(store.getString("style", null).orEmpty())
    }.getOrDefault(DesktopLyricStyle()))

    fun edit(change: (DesktopLyricStyle) -> DesktopLyricStyle) {
        val next = change(style.value)
        store.edit().putString("style", Json.encodeToString(next)).apply()
        style.value = next
    }

    var geometryRevision = 0
        private set

    fun geometry() = LyricWindowFractions(store.getFloat("x", .5f), store.getFloat("y", .67f),
        store.getFloat("width", .83f), store.getFloat("height", 0f))

    fun saveGeometry(position: LyricWindowFractions) {
        store.edit().putFloat("x", position.x).putFloat("y", position.y)
            .putFloat("width", position.width).putFloat("height", position.height).apply()
    }

    fun resetGeometry() {
        store.edit().remove("x").remove("y").remove("width").remove("height").apply()
        geometryRevision++
    }
}

internal object DesktopVisibility : Application.ActivityLifecycleCallbacks {
    private var visible = 0
    val inApp = MutableStateFlow(false)
    override fun onActivityStarted(activity: Activity) { visible++; inApp.value = true }
    override fun onActivityStopped(activity: Activity) { visible = (visible - 1).coerceAtLeast(0); inApp.value = visible > 0 }
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

internal fun desktopLines(sheet: LyricSheet, position: Long, mode: DesktopLineMode): Pair<String, String>? {
    val i = sheet.activeAt(position)
    val line = sheet.lines.getOrNull(i) ?: return null
    return line.text to when (mode) {
        DesktopLineMode.ONE -> ""
        DesktopLineMode.TWO -> sheet.lines.getOrNull(i + 1)?.text.orEmpty()
        DesktopLineMode.BILINGUAL -> line.translation.orEmpty()
    }
}

private data class DesktopPlayback(val song: QueueSong?, val playing: Boolean)

/** Owned by the existing MediaSessionService. No second player, polling job or notification listener. */
internal class DesktopLyricsController(private val service: Context, private val player: Player, scope: CoroutineScope) {
    private val graph = service.sempliceGraph
    private val prefs = graph.desktopLyrics
    private val window = DesktopWindow(service, prefs)
    private val playback = MutableStateFlow(snapshot())
    private val screen = MutableStateFlow(unlocked())
    private fun snapshot() = DesktopPlayback(player.currentMediaItem?.asQueueSong(), player.isPlaying)
    private fun unlocked() = service.getSystemService(PowerManager::class.java)?.isInteractive == true &&
        service.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { playback.value = snapshot() }
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            screen.value = intent?.action != Intent.ACTION_SCREEN_OFF && unlocked()
            if (!screen.value) window.hide()
        }
    }

    init {
        player.addListener(listener)
        val actions = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) service.registerReceiver(receiver, actions, Context.RECEIVER_NOT_EXPORTED)
        else service.registerReceiver(receiver, actions)
        scope.launch {
            val eligible = combine(playback, DesktopVisibility.inApp, prefs.style, screen) { now, foreground, style, visible ->
                if (!style.enabled || !visible || (style.hideInApp && foreground) || (style.hidePaused && !now.playing)) null
                else now.song?.let { it to style }
            }.distinctUntilChanged { previous, next ->
                // Size is applied to the live TextViews, independent of loading or
                // translating the lyric sheet. All other style changes recreate the layout.
                previous == next || (previous != null && next != null && previous.first == next.first &&
                    previous.second.copy(textSize = next.second.textSize) == next.second)
            }
            combine(eligible, graph.languages.revision, graph.lyrics.revision) { request, _, _ -> request }
                .collectLatest { request ->
                    if (request == null || !Settings.canDrawOverlays(service)) return@collectLatest
                    val (song, style) = request
                    try {
                        val source = graph.lyrics.load(song.id, graph.library.grantedTreeDocument(song.id))
                        if (source.lines.none { it.timeMs != null }) return@collectLatest
                        val lyrics = graph.languages.sheet(song.id, song.title, source)
                        var tick = 0
                        while (isActive && player.currentMediaItem?.queueIdentity() == song.entryId) {
                            if (tick++ % 8 == 0 && (!Settings.canDrawOverlays(service) || !unlocked())) break
                            val time = player.currentPosition
                            val pair = desktopLines(lyrics, time, style.lines)
                            val active = lyrics.lines.getOrNull(lyrics.activeAt(time))
                            if (pair == null || active == null) window.hide() else
                                window.show(pair, style, desktopWordPosition(active, time))
                            delay(when {
                                !player.isPlaying -> 450L
                                style.highlight && !active?.words.isNullOrEmpty() -> 40L
                                else -> 125L
                            })
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        graph.diagnostics.event("desktop-lyrics", "unavailable")
                    } finally { window.hide() }
                }
        }
    }

    fun close() {
        player.removeListener(listener)
        service.unregisterReceiver(receiver)
        window.hide()
    }
}

internal fun desktopWordPosition(line: LyricLine, time: Long): Float {
    if (line.timeMs == null || time < line.timeMs) return 0f
    if (line.words.isEmpty()) return line.text.length.toFloat()
    val word = line.words.lastOrNull { it.startMs <= time } ?: return 0f
    val until = word.endMs
    val ratio = if (until == null || until <= word.startMs) 1f
        else ((time - word.startMs).toFloat() / (until - word.startMs)).coerceIn(0f, 1f)
    return word.start + (word.end - word.start) * ratio
}

internal data class LyricWindowFractions(val x: Float, val y: Float, val width: Float, val height: Float)
internal data class LyricWindowRect(val x: Int, val y: Int, val width: Int, val height: Int) {
    /** Expansion is transient. The saved geometry always describes the lyrics alone. */
    fun withMenu(w: Int, h: Int, minimumWidth: Int, barHeight: Int): LyricWindowRect {
        val expandedWidth = maxOf(width, minimumWidth).coerceAtMost(w)
        val expandedHeight = (height + barHeight).coerceAtMost(h)
        return LyricWindowRect((x - (expandedWidth - width) / 2).coerceIn(0, w - expandedWidth),
            y.coerceIn(0, h - expandedHeight), expandedWidth, expandedHeight)
    }

    fun normalized(w: Int, h: Int) = LyricWindowFractions(
        x / (w - width).coerceAtLeast(1).toFloat(), y / (h - height).coerceAtLeast(1).toFloat(),
        width.toFloat() / w, height.toFloat() / h)
}

internal class LyricWindowBounds(val width: Int, val height: Int, minW: Int, minH: Int) {
    private val minWidth = minW.coerceIn(1, width)
    private val minHeight = minH.coerceIn(1, height)

    fun restore(position: LyricWindowFractions): LyricWindowRect {
        val w = (position.width * width).roundToInt().coerceIn(minWidth, width)
        val h = (position.height * height).roundToInt().coerceIn(minHeight, height)
        return LyricWindowRect(((width - w) * position.x.coerceIn(0f, 1f)).roundToInt(),
            ((height - h) * position.y.coerceIn(0f, 1f)).roundToInt(), w, h)
    }

    fun drag(rect: LyricWindowRect, dx: Int, dy: Int, resize: Boolean): LyricWindowRect = if (resize)
        rect.copy(width = (rect.width + dx).coerceIn(minWidth, width - rect.x),
            height = (rect.height + dy).coerceIn(minHeight, height - rect.y))
    else rect.copy(x = (rect.x + dx).coerceIn(0, width - rect.width),
        y = (rect.y + dy).coerceIn(0, height - rect.height))
}

/** Paint the highlight in display coordinates, using the actual wrapped glyph layout. */
private class LyricHighlight(context: Context) : androidx.appcompat.widget.AppCompatTextView(context) {
    private val mask = Path()
    var progress = 0f
        set(value) {
            if (value != field) { field = value; invalidate() }
        }

    override fun onDraw(canvas: Canvas) {
        val metrics = layout ?: return
        if (progress <= 0f || text.isEmpty()) return
        if (progress >= text.length) return super.onDraw(canvas)
        val filled = progress.toInt().coerceIn(0, text.length)
        mask.reset()
        if (filled > 0) metrics.getSelectionPath(0, filled, mask)
        if (filled < text.length && progress > filled) {
            val row = metrics.getLineForOffset(filled)
            val start = metrics.getPrimaryHorizontal(filled)
            val end = if (metrics.getLineForOffset(filled + 1) == row) metrics.getPrimaryHorizontal(filled + 1)
                else metrics.getLineRight(row)
            val edge = start + (end - start) * (progress - filled)
            mask.addRect(minOf(start, edge), metrics.getLineTop(row).toFloat(), maxOf(start, edge),
                metrics.getLineBottom(row).toFloat(), Path.Direction.CW)
        }
        mask.offset(totalPaddingLeft.toFloat(), totalPaddingTop.toFloat())
        val saved = canvas.save()
        canvas.clipPath(mask)
        super.onDraw(canvas)
        canvas.restoreToCount(saved)
    }
}

private class DesktopWindow(private val context: Context, private val prefs: DesktopLyricPreferences) {
    private val overlayContext by lazy {
        if (Build.VERSION.SDK_INT >= 30) {
            val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            if (display == null) context else context.createDisplayContext(display)
                .createWindowContext(LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else context
    }
    private val manager by lazy { overlayContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager }
    private val density get() = overlayContext.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()
    private var panel: FrameLayout? = null
    private var last: Pair<String, String>? = null
    private var dimensions: Pair<Int, Int>? = null
    private var cells = emptyList<List<TextView>>()
    private var overlay: LyricHighlight? = null
    private var reset = -1
    private var applySize: ((Int) -> Unit)? = null

    fun hide() {
        applySize = null
        panel?.let { runCatching { manager.removeViewImmediate(it) } }
        panel = null
        overlay = null
        last = null
        cells = emptyList()
    }

    fun show(pair: Pair<String, String>, style: DesktopLyricStyle, progress: Float) {
        val display = overlayContext.resources.displayMetrics
        val bounds = display.widthPixels to display.heightPixels
        if (panel == null || dimensions != bounds || reset != prefs.geometryRevision) {
            hide()
            dimensions = bounds
            reset = prefs.geometryRevision
            val size = if (Build.VERSION.SDK_INT >= 30) {
                val metrics = manager.currentWindowMetrics
                val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                    android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                metrics.bounds.width() - insets.left - insets.right to metrics.bounds.height() - insets.top - insets.bottom
            } else bounds.first to (bounds.second - dp(72))
            create(style.copy(textSize = prefs.style.value.textSize), size.first.coerceAtLeast(1), size.second.coerceAtLeast(1))
        }
        applySize?.invoke(prefs.style.value.textSize)
        if (last != pair) {
            last = pair
            cells.forEachIndexed { i, group ->
                val value = (if (i == 0) pair.first else pair.second).replace('\n', ' ')
                group.forEach { it.text = value }
            }
        }
        overlay?.progress = progress
    }

    @SuppressLint("ClickableViewAccessibility", "RtlHardcoded")
    private fun create(style: DesktopLyricStyle, width: Int, height: Int) {
        val view = FrameLayout(overlayContext).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(style.background)
                alpha = (style.backgroundOpacity * 2.55f).roundToInt().coerceIn(0, 255)
            }
        }
        val rows = LinearLayout(overlayContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val side = dp(if (style.locked) 12 else 20)
            setPadding(side, dp(6), side, dp(6))
        }
        view.addView(rows, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val count = if (style.lines == DesktopLineMode.ONE) 1 else 2
        cells = List(count) { index ->
            val frame = FrameLayout(overlayContext)
            rows.addView(frame, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            val karaoke = index == 0 && style.highlight
            val layers = (if (style.outline > 0) 2 else 1) + if (karaoke) 1 else 0
            List(layers) { layer ->
                val stroke = layer == 0 && style.outline > 0
                val mask = karaoke && layer == layers - 1
                val label = if (mask) LyricHighlight(overlayContext).also { overlay = it }
                    else androidx.appcompat.widget.AppCompatTextView(overlayContext)
                label.apply {
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(when {
                        stroke -> 0xff101010.toInt()
                        mask || (style.highlight && index == 1 && style.lines == DesktopLineMode.BILINGUAL) -> style.highlightColor
                        else -> style.color
                    })
                    textSize = style.textSize * (if (index == 0) 1f else .8f)
                    typeface = Typeface.create(style.font, Typeface.BOLD)
                    if (stroke) {
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = density * style.outline
                    }
                    if (stroke || mask) importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    if (index == 1 && style.lines == DesktopLineMode.TWO) alpha = .76f
                    frame.addView(this, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                }
            }
        }
        fun currentBounds(): LyricWindowBounds {
            val lineHeight = cells.first().first().lineHeight.coerceAtLeast(1)
            return LyricWindowBounds(width, height, dp(176), maxOf(dp(48), (lineHeight + dp(5)) * count + dp(12)))
        }
        var bounds = currentBounds()
        var rect = bounds.restore(prefs.geometry())
        val flags = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCH_MODAL or
            (if (style.locked) LayoutParams.FLAG_NOT_TOUCHABLE else 0)
        val layout = LayoutParams(rect.width, rect.height, LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT)
        layout.gravity = Gravity.TOP or Gravity.LEFT
        val limit = if (style.locked && Build.VERSION.SDK_INT >= 31)
            context.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch ?: .8f else 1f
        layout.alpha = (style.opacity / 100f).coerceIn(0f, limit)
        layout.title = context.getString(R.string.desktop_lyrics)
        var menuVisible = false
        var textSize = style.textSize
        val menuHeight = dp(50)
        fun applyRect(value: LyricWindowRect) {
            rect = value
            val box = if (menuVisible) rect.withMenu(width, height, dp(270), menuHeight) else rect
            layout.x = box.x
            layout.y = box.y
            layout.width = box.width
            layout.height = box.height
            val available = (box.height - dp(12) - if (menuVisible) menuHeight else 0) / count
            cells.forEach { group -> group.forEach { label ->
                val limitLines = ((available - dp(4)) / label.lineHeight.coerceAtLeast(1)).coerceIn(1, 12)
                if (label.maxLines != limitLines) label.maxLines = limitLines
            } }
            if (panel === view) runCatching { manager.updateViewLayout(view, layout) }.onFailure { hide() }
        }
        applyRect(rect)
        val sizeLabel = TextView(overlayContext)
        applySize = { requested ->
            val size = requested.coerceIn(12, 42)
            if (size != textSize && panel === view) {
                textSize = size
                cells.forEachIndexed { index, group ->
                    group.forEach { label -> label.textSize = size * if (index == 0) 1f else .8f }
                }
                sizeLabel.text = context.getString(R.string.desktop_menu_size, size)
                bounds = currentBounds()
                applyRect(bounds.restore(prefs.geometry()))
            }
        }
        if (!style.locked) {
            val grip = object : View(overlayContext) {
                private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = style.color
                    strokeWidth = dp(2).toFloat()
                    strokeCap = Paint.Cap.ROUND
                }
                override fun onDraw(canvas: Canvas) {
                    val edge = dp(16).toFloat()
                    canvas.drawLine(edge, dp(6).toFloat(), dp(6).toFloat(), edge, ink)
                    canvas.drawLine(edge, dp(12).toFloat(), dp(12).toFloat(), edge, ink)
                }
            }
            view.addView(grip, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.RIGHT or Gravity.BOTTOM))
            val menu = LinearLayout(overlayContext).apply {
                visibility = View.GONE
                gravity = Gravity.CENTER
                orientation = LinearLayout.HORIZONTAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(0xf020222b.toInt())
                }
            }
            view.addView(menu, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, menuHeight, Gravity.BOTTOM))
            fun toggleMenu(visible: Boolean) {
                if (panel !== view || menuVisible == visible) return
                menuVisible = visible
                menu.visibility = if (visible) View.VISIBLE else View.GONE
                grip.visibility = if (visible) View.GONE else View.VISIBLE
                rows.layoutParams = (rows.layoutParams as FrameLayout.LayoutParams).apply {
                    bottomMargin = if (visible) menuHeight else 0
                }
                applyRect(rect)
            }
            val dismiss = Runnable { toggleMenu(false) }
            fun extend() {
                view.removeCallbacks(dismiss)
                view.postDelayed(dismiss, 7000)
            }
            fun element(label: TextView, caption: String, description: String, size: Float, click: (() -> Unit)?) {
                label.gravity = Gravity.CENTER
                label.setTextColor(0xfff5f6fc.toInt())
                label.text = caption
                label.textSize = size
                label.maxLines = 1
                label.contentDescription = description
                if (click != null) label.setOnClickListener { extend(); click() }
                menu.addView(label, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            }
            fun changeSize(delta: Int) {
                val next = (textSize + delta).coerceIn(12, 42)
                if (textSize != next) {
                    prefs.edit { it.copy(textSize = next) }
                    applySize?.invoke(next)
                }
            }
            element(TextView(overlayContext), "−", context.getString(R.string.zoom_out), 24f) { changeSize(-1) }
            element(sizeLabel, context.getString(R.string.desktop_menu_size, textSize),
                context.getString(R.string.desktop_size), 13f, null)
            element(TextView(overlayContext), "+", context.getString(R.string.zoom_in), 24f) { changeSize(1) }
            element(TextView(overlayContext), context.getString(R.string.desktop_menu_lock),
                context.getString(R.string.desktop_lock), 14f) { prefs.edit { it.copy(locked = true) } }
            element(TextView(overlayContext), context.getString(R.string.desktop_menu_hide),
                context.getString(R.string.desktop_menu_hide), 14f) { prefs.edit { it.copy(enabled = false) } }

            var start = rect
            var startX = 0f
            var startY = 0f
            var resizing = false
            var dragging = false
            var handled = false
            val slop = ViewConfiguration.get(overlayContext).scaledTouchSlop
            view.setOnLongClickListener {
                handled = true
                toggleMenu(true)
                extend()
                true
            }
            androidx.core.view.ViewCompat.replaceAccessibilityAction(view,
                androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                context.getString(R.string.desktop_menu_open)) { target, _ -> target.performLongClick() }
            val held = Runnable { if (!dragging && panel === view) view.performLongClick() }
            view.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        handled = menuVisible
                        dragging = false
                        start = rect
                        startX = event.rawX
                        startY = event.rawY
                        resizing = event.x >= rect.width - dp(48) && event.y >= rect.height - dp(48)
                        view.removeCallbacks(held)
                        if (handled) toggleMenu(false)
                        else if (!resizing) view.postDelayed(held, ViewConfiguration.getLongPressTimeout().toLong())
                    }
                    MotionEvent.ACTION_MOVE -> if (!handled) {
                        val dx = event.rawX - startX
                        val dy = event.rawY - startY
                        if (dragging || dx * dx + dy * dy > slop * slop) {
                            dragging = true
                            view.removeCallbacks(held)
                            val next = bounds.drag(start, dx.roundToInt(), dy.roundToInt(), resizing)
                            if (rect != next) applyRect(next)
                        }
                    }
                    MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                        view.removeCallbacks(held)
                        if (dragging) applyRect(start)
                        dragging = false
                        handled = true
                    }
                    MotionEvent.ACTION_UP -> {
                        view.removeCallbacks(held)
                        if (dragging) prefs.saveGeometry(rect.normalized(width, height))
                        dragging = false
                    }
                }
                true
            }
        }
        manager.addView(view, layout)
        panel = view
    }
}
