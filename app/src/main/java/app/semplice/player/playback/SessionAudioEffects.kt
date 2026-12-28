package app.semplice.player.playback

import android.content.Context
import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

@Serializable internal data class RouteSettings(val enabled: Boolean = false, val bass: Int = 0,
    val preset: String? = null, val levels: Map<Int, Int> = emptyMap(), val balance: Int = 0,
    val gain: GainMode = GainMode.OFF) {
    fun validate() {
        require(balance in -100..100 && bass in 0..1000 && (preset == null || preset.length in 1..256))
        require(levels.size <= 512 && levels.all { (hzMilli, level) ->
            hzMilli in 1..192_000_000 && level in Short.MIN_VALUE.toInt()..Short.MAX_VALUE.toInt()
        })
    }
}

// The original four fields represent the speaker, so older archives remain valid
// regardless of which route happens to be active at import or export time.
@Serializable internal data class EffectSettings(val enabled: Boolean = false, val bass: Int = 0,
    val preset: String? = null, val levels: Map<Int, Int> = emptyMap(),
    val listening: ListeningOptions = ListeningOptions(), val wired: RouteSettings = RouteSettings(),
    val bluetooth: RouteSettings = RouteSettings()) {
    fun speaker() = RouteSettings(enabled, bass, preset, levels, listening.balance, listening.gain)
    fun validate() {
        require(listening.transition in 0..12)
        speaker().validate()
        wired.validate()
        bluetooth.validate()
    }
}

internal data class EffectBand(val frequency: Int, val level: Int)
internal data class EffectPreset(val index: Short, val name: String)
internal data class EffectState(
    val session: Int = 0,
    val output: OutputRoute = OutputRoute.SPEAKER,
    val connecting: Boolean = false,
    val bands: List<EffectBand> = emptyList(),
    val presets: List<EffectPreset> = emptyList(),
    val presetName: String? = null,
    val enabled: Boolean = false,
    val canEdit: Boolean = false,
    val bass: Int? = null,
    val canBoost: Boolean = false,
    val minimum: Int = -1500,
    val maximum: Int = 1500,
)

internal class SessionAudioEffects(context: Context) {
    private val app = context
    // Effects talk to system audio services. Serialize their native calls and preference
    // changes, including control callbacks delivered on the main looper by some devices.
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val worker = CoroutineScope(SupervisorJob() + dispatcher)
    private fun enqueue(action: () -> Unit) {
        worker.launch { action() }
    }

    private fun changeCurrent(visible: EffectState, action: () -> Unit) {
        enqueue {
            // A gesture from the old device must not change the new route's settings.
            if (visible.session == session && visible.output == route && !visible.connecting) action()
        }
    }

    private var route = OutputRoute.SPEAKER
    private fun preferences(output: OutputRoute) = app.getSharedPreferences(
        if (output == OutputRoute.SPEAKER) "session_audio_effects" else "effects_" + output.name, Context.MODE_PRIVATE)
    private val store get() = preferences(route)
    fun route(destination: OutputRoute) = enqueue {
        if (route == destination) return@enqueue
        flushChanges()
        route = destination
        restoreAttached()
    }
    private val pending = mutableMapOf<String, Int>()
    private var flushJob: Job? = null
    private var manual = false
    private var session = 0
    private var eq: Equalizer? = null
    private var lower: BassBoost? = null
    private val mutable = MutableStateFlow(EffectState())
    val state = mutable.asStateFlow()

    fun attach(id: Int) = enqueue { bind(id.coerceAtLeast(0)) }

    private fun bind(id: Int) {
        if (id == session) return
        flushChanges()
        session = id
        if (id > 0) mutable.value = EffectState(session = id, output = route, connecting = true)
        listOfNotNull(eq, lower).forEach {
            runCatching { it.setControlStatusListener(null) }
            runCatching { it.release() }
        }
        eq = if (id > 0) runCatching { Equalizer(0, id) }.getOrNull() else null
        lower = if (id > 0) runCatching { BassBoost(0, id) }.getOrNull() else null
        lower?.let { boost ->
            if (!runCatching { boost.strengthSupported }.getOrDefault(false)) {
                runCatching { boost.release() }
                lower = null
            }
        }
        listOfNotNull(eq, lower).forEach { effect ->
            runCatching { effect.setControlStatusListener { source, granted ->
                enqueue {
                    if (source !== eq && source !== lower) return@enqueue
                    flushChanges()
                    if (granted) restore(source)
                    refresh()
                }
            } }
            if (runCatching { effect.hasControl() }.getOrDefault(false)) restore(effect)
        }
        refresh()
    }

    private fun restore(effect: AudioEffect) {
        runCatching {
            when (effect) {
                is Equalizer -> {
                    val selected = store.getString("preset", null)
                    val preset = selected?.let { name -> presets(effect).firstOrNull { it.name == name } }
                    val applied = preset != null && runCatching { effect.usePreset(preset.index) }.isSuccess
                    if (!applied) {
                        val range = effect.bandLevelRange
                        for (i in 0 until effect.numberOfBands.toInt()) {
                            val key = i.toShort()
                            val level = store.getInt("band:${effect.getCenterFreq(key)}", 0)
                            effect.setBandLevel(key, level.coerceIn(range[0].toInt(), range[1].toInt()).toShort())
                        }
                    }
                    effect.enabled = store.getBoolean("enabled", false)
                }
                is BassBoost -> {
                    val level = store.getInt("bass", 0).coerceIn(0, 1000)
                    effect.setStrength(level.toShort())
                    effect.enabled = level > 0
                }
                else -> Unit
            }
        }
    }

    private fun presets(effect: Equalizer): List<EffectPreset> = runCatching {
        (0 until effect.numberOfPresets.toInt()).mapNotNull { i ->
            val name = runCatching { effect.getPresetName(i.toShort()) }.getOrNull()
            name?.takeIf { it.isNotBlank() && it.length <= 256 }?.let { EffectPreset(i.toShort(), it) }
        }
    }.getOrDefault(emptyList())

    fun reconnect(visible: EffectState = state.value) = changeCurrent(visible) {
        val id = session.takeIf { it > 0 } ?: return@changeCurrent
        bind(0)
        bind(id)
    }

    fun toggle(enable: Boolean, visible: EffectState = state.value) = changeCurrent(visible) {
        val effect = eq ?: return@changeCurrent
        runCatching {
            if (effect.setEnabled(enable) == AudioEffect.SUCCESS) {
                store.edit().putBoolean("enabled", effect.enabled).apply()
            }
        }
        refresh()
    }

    fun band(index: Int, value: Int, visible: EffectState = state.value) = changeCurrent(visible) {
        val effect = eq ?: return@changeCurrent
        val current = mutable.value
        val previous = current.bands.getOrNull(index) ?: return@changeCurrent
        if (!current.canEdit || !current.enabled) return@changeCurrent
        val level = value.coerceIn(current.minimum, current.maximum)
        if (previous.level == level) return@changeCurrent
        runCatching {
            val key = index.toShort()
            val preferenceKey = "band:${effect.getCenterFreq(key)}"
            effect.setBandLevel(key, level.toShort())
            val actual = effect.getBandLevel(key).toInt()
            manual = true
            queueChange(preferenceKey, actual)
            val bands = current.bands.toMutableList().also { it[index] = previous.copy(level = actual) }
            mutable.value = current.copy(bands = bands, presetName = null)
        }.onFailure { refresh() }
    }

    fun preset(preset: EffectPreset, visible: EffectState = state.value) = changeCurrent(visible) {
        val effect = eq ?: return@changeCurrent
        val current = mutable.value
        if (!current.canEdit || !current.enabled || preset !in current.presets) return@changeCurrent
        flushChanges()
        runCatching {
            effect.usePreset(preset.index)
            val edit = store.edit().putString("preset", preset.name)
            for (i in current.bands.indices) {
                val key = i.toShort()
                edit.putInt("band:${effect.getCenterFreq(key)}", effect.getBandLevel(key).toInt())
            }
            edit.apply()
        }
        refresh()
    }

    fun bass(value: Int, visible: EffectState = state.value) = changeCurrent(visible) {
        val boost = lower ?: return@changeCurrent
        if (!mutable.value.canBoost) return@changeCurrent
        runCatching {
            val strength = value.coerceIn(0, 1000)
            boost.setStrength(strength.toShort())
            if (boost.setEnabled(strength > 0) == AudioEffect.SUCCESS) {
                val actual = if (boost.enabled) boost.roundedStrength.toInt() else 0
                queueChange("bass", strength)
                mutable.value = mutable.value.copy(bass = actual.coerceIn(0, 1000))
            } else refresh()
        }.onFailure { refresh() }
    }

    private fun queueChange(key: String, value: Int) {
        pending[key] = value
        flushJob?.cancel()
        flushJob = worker.launch {
            delay(250L)
            flushJob = null
            flushChanges()
        }
    }

    fun saveChanges() = enqueue { flushChanges() }

    private fun flushChanges() {
        flushJob?.cancel()
        flushJob = null
        if (pending.isEmpty()) return
        val edit = store.edit()
        pending.forEach { (key, value) -> edit.putInt(key, value) }
        if (manual) edit.remove("preset")
        edit.apply()
        pending.clear()
        manual = false
    }

    private fun readRoute(output: OutputRoute): RouteSettings {
        val prefs = preferences(output)
        val options = app.listeningOptions(output)
        val levels = buildMap {
            for ((name, value) in prefs.all) {
                if (!name.startsWith("band:") || value !is Int) continue
                name.substringAfter(':').toIntOrNull()?.let { put(it, value) }
            }
        }
        return RouteSettings(prefs.getBoolean("enabled", false), prefs.getInt("bass", 0),
            prefs.getString("preset", null), levels, options.balance, options.gain)
    }

    suspend fun snapshot(): EffectSettings = withContext(dispatcher) {
        flushChanges()
        val speaker = readRoute(OutputRoute.SPEAKER)
        EffectSettings(speaker.enabled, speaker.bass, speaker.preset, speaker.levels,
            app.listeningOptions(OutputRoute.SPEAKER), readRoute(OutputRoute.WIRED), readRoute(OutputRoute.BLUETOOTH))
    }

    suspend fun restoreSettings(settings: EffectSettings) {
        settings.validate()
        withContext(dispatcher) {
            flushChanges()
            for ((route, profile) in mapOf(OutputRoute.SPEAKER to settings.speaker(),
                OutputRoute.WIRED to settings.wired, OutputRoute.BLUETOOTH to settings.bluetooth)) {
                val edit = preferences(route).edit().clear().putBoolean("enabled", profile.enabled)
                    .putInt("bass", profile.bass).putString("preset", profile.preset)
                profile.levels.forEach { (frequency, level) -> edit.putInt("band:$frequency", level) }
                edit.apply()
                app.updateListening(route, settings.listening.copy(balance = profile.balance, gain = profile.gain))
            }
            restoreAttached()
            // Drain preference writes before the restore journal is cleared.
            for (route in OutputRoute.entries) check(preferences(route).edit().commit())
            check(app.tuningPreferences().edit().commit())
        }
    }

    fun reset(visible: EffectState = state.value) = changeCurrent(visible) {
        flushChanges()
        store.edit().clear().apply()
        restoreAttached()
    }

    private fun restoreAttached() {
        listOfNotNull(eq, lower).filter { runCatching { it.hasControl() }.getOrDefault(false) }.forEach(::restore)
        refresh()
    }

    private fun refresh() {
        val base = EffectState(session = session, output = route)
        val fresh = eq?.let { effect ->
            runCatching {
                val range = effect.bandLevelRange
                require(range.size >= 2 && range[0] < range[1])
                val bands = List(effect.numberOfBands.toInt()) {
                    EffectBand((effect.getCenterFreq(it.toShort()) / 1000).coerceAtLeast(1),
                        effect.getBandLevel(it.toShort()).toInt().coerceIn(range[0].toInt(), range[1].toInt()))
                }
                val names = presets(effect)
                base.copy(bands = bands, presets = names, presetName = if (manual || !effect.hasControl()) null
                    else store.getString("preset", null)?.takeIf { name -> names.any { it.name == name } },
                    enabled = effect.enabled, canEdit = effect.hasControl(),
                    minimum = range[0].toInt(), maximum = range[1].toInt())
            }.getOrDefault(base)
        } ?: base
        mutable.value = lower?.let { boost ->
            runCatching {
                fresh.copy(bass = if (boost.enabled) boost.roundedStrength.toInt().coerceIn(0, 1000) else 0,
                    canBoost = boost.hasControl())
            }.getOrDefault(fresh)
        } ?: fresh
    }
}
