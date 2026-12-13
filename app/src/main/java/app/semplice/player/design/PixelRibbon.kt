package app.semplice.player.design

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.playback.SpectrumAudio
import app.semplice.player.playback.SpectrumAnalyzer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.*
import java.io.File
import java.util.Calendar
import kotlinx.coroutines.*

// Pager retains neighbours during transitions. Only the settled tab may subscribe to
// the player FFT or fetch weather, so a prefetched page cannot steal the audio feed.
internal val LocalStageActive = compositionLocalOf { true }

internal fun songHeaders(shortcuts: Boolean, banner: Boolean) = 1 + (if (shortcuts) 1 else 0) + (if (banner) 1 else 0)

@Composable internal fun PixelSettings(model: MainViewModel, options: PixelSceneOptions) {
    fun update(change: (PixelSceneOptions) -> PixelSceneOptions) = model.editVisual { it.copy(banner = change(it.banner)) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) model.importSprite(it)
    }
    PixelRibbon(options, model)
    SwitchRow(stringResource(R.string.pixel_show), null, options.visible, true, "pixel-show") { v -> update { it.copy(visible = v) } }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val heroes = listOfNotNull(R.string.pixel_singer, R.string.pixel_keeper, R.string.pixel_wizard,
            R.string.pixel_custom.takeIf { options.custom != null })
        heroes.forEachIndexed { index, label ->
            ChoicePill(stringResource(label), options.hero == index, { update { it.copy(hero = index) } })
        }
    }
    SwitchRow(stringResource(R.string.pixel_auto), stringResource(R.string.pixel_time), options.automatic, true, "pixel-auto") {
        v -> update { it.copy(automatic = v) }
    }
    if (!options.automatic) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(R.string.pixel_morning, R.string.pixel_day, R.string.pixel_evening, R.string.pixel_night).forEachIndexed { index, label ->
            ChoicePill(stringResource(label), options.period == index, { update { it.copy(period = index) } })
        }
    }
    StageWeatherSettings(model, options.visible && LocalStageActive.current)
    ValueSlider(stringResource(R.string.pixel_height), options.height, 68..144, "dp", { v -> update { it.copy(height = v) } }, "pixel-height")
    ValueSlider(stringResource(R.string.pixel_corners), options.radius, 0..36, "dp", { v -> update { it.copy(radius = v) } }, "pixel-radius")
    ValueSlider(stringResource(R.string.pixel_tempo), options.speed, 0..150, "%", { v -> update { it.copy(speed = v) } }, "pixel-speed")
    ScriptText(stringResource(R.string.pixel_hint))
    PillAction({ picker.launch(arrayOf("*/*")) }) { ScriptText(stringResource(R.string.pixel_load)) }
    if (options.custom != null) PillAction({ update { it.copy(hero = if (it.hero == 3) 0 else it.hero, custom = null) } }) {
        ScriptText(stringResource(R.string.pixel_remove))
    }
}

@Composable internal fun PixelRibbon(options: PixelSceneOptions, model: MainViewModel, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val custom = options.custom?.takeIf { options.hero == 3 && spriteFile.matches(it) }
    val sprite by produceState<SpriteSheet?>(null, custom) {
        value = null
        if (custom != null) value = withContext(Dispatchers.IO) {
            runCatching { decodeSprite(File(context.filesDir, "theme-backgrounds/$custom")) }.getOrNull()
        }
    }
    val art = remember { PixelStage() }
    var visible by remember { mutableStateOf(false) }
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = LocalStageActive.current && visible && state.isAtLeast(Lifecycle.State.RESUMED)
    val animate = active && options.speed > 0 && LocalStyleSettings.current.visual.pageMotion && allowWallpaperMotion()
    val city = rememberWeatherCity()
    val sky by produceState(StageSky.LOCAL, city, active, options.visible) {
        value = StageSky.LOCAL
        while (city.isNotEmpty() && active && options.visible) {
            value = StageWeather.sky(context)
            delay(900_000L)
        }
    }
    val now by model.playback.now.collectAsStateWithLifecycle()
    val playing = now.showPause && !now.buffering && !now.error && now.volume > 0f
    val beat = remember { mutableFloatStateOf(0f) }
    var click by remember { mutableIntStateOf(0) }
    val tap = remember { mutableFloatStateOf(0f) }
    var holiday by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        while (active) {
            val date = Calendar.getInstance()
            holiday = stageHoliday(date.get(Calendar.MONTH) + 1, date.get(Calendar.DAY_OF_MONTH))
            delay(60_000)
        }
    }
    LaunchedEffect(animate, playing) {
        beat.floatValue = 0f
        if (!animate || !playing) return@LaunchedEffect
        androidx.compose.animation.core.withInfiniteAnimationFrameNanos { }
        val receiver = SpectrumAudio.open()
        try {
            val analyzer = SpectrumAnalyzer()
            while (isActive) {
                val bass = withContext(Dispatchers.Default) {
                    val spectrum = receiver.capture.poll(analyzer)
                    if (spectrum == null) 0f else (0..6).maxOf { spectrum[it] }
                }
                beat.floatValue = maxOf(beat.floatValue * .61f, ((bass - .20f) * 1.5f).coerceIn(0f, 1f))
                delay(82L)
            }
        } finally { receiver.close() }
    }
    LaunchedEffect(click, animate) {
        if (click == 0 || !animate) { tap.floatValue = 0f; click = 0; return@LaunchedEffect }
        for (i in 10 downTo 0) { tap.floatValue = i * .1f; delay(60L) }
    }
    val clock = remember { mutableLongStateOf(0L) }
    val period by produceState(options.period, options.automatic, options.period, active) {
        if (!options.automatic) value = options.period.coerceIn(0, 3)
        else while (active) {
            value = pixelPeriod(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
            delay(30_000)
        }
    }
    val rate = maxOf(12, sprite?.spec?.fps ?: 0)
    LaunchedEffect(animate, options.speed, rate) {
        if (!animate) return@LaunchedEffect
        androidx.compose.animation.core.withInfiniteAnimationFrameNanos { }
        val speed = options.speed.coerceIn(1, 150)
        val interval = (100_000L / (speed * rate)).coerceIn(33L, 1000L)
        val start = android.os.SystemClock.uptimeMillis()
        val previous = clock.longValue
        while (isActive) {
            delay(interval)
            clock.longValue = previous + (android.os.SystemClock.uptimeMillis() - start) * speed / 100
        }
    }
    Canvas(modifier.fillMaxWidth().height(options.height.coerceIn(68, 144).dp)
        .clip(RoundedCornerShape(options.radius.coerceIn(0, 36).dp)).testTag("pixel-stage")
        .clickable(enabled = animate, onClickLabel = stringResource(R.string.pixel_title)) { click++ }
        .onGloballyPositioned { visible = !it.boundsInWindow().isEmpty }) {
        drawIntoCanvas { art.paint(it.nativeCanvas, size.width, size.height, clock.longValue,
            options.hero.takeIf { it in 0..2 } ?: 0, period, sprite, sky, holiday, playing, beat.floatValue, tap.floatValue) }
    }
}

@Composable private fun rememberWeatherCity(): String {
    val app = LocalContext.current.applicationContext
    val data = remember(app) { StageWeather.prefs(app) }
    var city by remember(data) { mutableStateOf(StageWeather.city(app)) }
    DisposableEffect(data) {
        val callback = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            city = StageWeather.city(app)
        }
        data.registerOnSharedPreferenceChangeListener(callback)
        onDispose { data.unregisterOnSharedPreferenceChangeListener(callback) }
    }
    return city
}

@Composable private fun StageWeatherSettings(model: MainViewModel, enabled: Boolean) {
    val app = LocalContext.current.applicationContext
    val city = rememberWeatherCity()
    var input by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var candidate by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AppearanceHeading(stringResource(R.string.epsilon_weather))
    ScriptText(stringResource(R.string.epsilon_weather_hint), style = androidx.compose.material.MaterialTheme.typography.caption)
    PillAction({ input = true }, enabled = !busy) {
        ScriptText(if (busy) stringResource(R.string.epsilon_weather_loading) else
            city.ifBlank { stringResource(R.string.epsilon_weather_city) })
    }
    if (city.isNotEmpty()) {
        val links = androidx.compose.ui.platform.LocalUriHandler.current
        val status by produceState<StageSky?>(null, city, enabled) { value = if (enabled) StageWeather.sky(app) else null }
        if (status == StageSky.LOCAL) ScriptText(stringResource(R.string.epsilon_weather_missing))
        androidx.compose.material.TextButton(onClick = {
            runCatching { links.openUri("https://developer.yr.no/doc/TermsOfService/") }
                .onFailure { model.showMessage(R.string.action_failed) }
        }) { ScriptText(stringResource(R.string.epsilon_weather_credit)) }
        androidx.compose.material.TextButton(onClick = { StageWeather.forget(app) }, enabled = !busy) {
            ScriptText(stringResource(R.string.epsilon_weather_off))
        }
    }
    if (input) InputDialog(stringResource(R.string.epsilon_weather), stringResource(R.string.epsilon_weather_city),
        stringResource(R.string.done), initial = city, onClose = { input = false }) {
        candidate = it
        input = false
    }
    candidate?.let { name ->
        ConfirmDialog(name, stringResource(R.string.epsilon_weather_city_prompt), { candidate = null }, {
            candidate = null
            busy = true
            scope.launch {
                try {
                    if (!StageWeather.choose(app, name)) model.showMessage(R.string.epsilon_weather_no_city)
                } finally { busy = false }
            }
        }, R.string.epsilon_weather_set)
    }
}
