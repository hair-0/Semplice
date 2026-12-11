package app.semplice.player.playback

import android.content.Context
import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable

@Serializable internal data class EffectSettings(val enabled: Boolean = false, val bass: Int = 0,
    val preset: String? = null, val levels: Map<Int, Int> = emptyMap()) {
    fun validate() {
        require(bass in 0..1000 && (preset == null || preset.length in 1..256))
        require(levels.size <= 512 && levels.all { (hzMilli, level) ->
            hzMilli in 1..192_000_000 && level in Short.MIN_VALUE.toInt()..Short.MAX_VALUE.toInt()
        })
    }
}

internal data class EffectBand(val frequency: Int, val level: Int)
internal data class EffectPreset(val index: Short, val name: String)
internal data class EffectState(
    val session: Int = 0,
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
    private val store = context.getSharedPreferences("session_audio_effects", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val pending = mutableMapOf<String, Int>()
    private val flush = Runnable { saveChanges() }
    private var manual = false
    private var session = 0
    private var eq: Equalizer? = null
    private var lower: BassBoost? = null
    private val mutable = MutableStateFlow(EffectState())
    val state = mutable.asStateFlow()

    fun attach(id: Int) {
        if (id == session) return
        saveChanges()
        runCatching { eq?.release() }
        runCatching { lower?.release() }
        session = id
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
                if (source === eq || source === lower) {
                    saveChanges()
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

    fun reconnect() {
        val id = session.takeIf { it > 0 } ?: return
        attach(0)
        attach(id)
    }

    fun toggle(enable: Boolean) {
        val effect = eq ?: return
        runCatching {
            if (effect.setEnabled(enable) == AudioEffect.SUCCESS) {
                store.edit().putBoolean("enabled", effect.enabled).apply()
            }
        }
        refresh()
    }

    fun band(index: Int, value: Int) {
        val effect = eq ?: return
        val current = mutable.value
        val previous = current.bands.getOrNull(index) ?: return
        if (!current.canEdit || !current.enabled) return
        val level = value.coerceIn(current.minimum, current.maximum)
        if (previous.level == level) return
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

    fun preset(preset: EffectPreset) {
        val effect = eq ?: return
        val current = mutable.value
        if (!current.canEdit || !current.enabled || preset !in current.presets) return
        saveChanges()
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

    fun bass(value: Int) {
        val boost = lower ?: return
        if (!mutable.value.canBoost) return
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
        handler.removeCallbacks(flush)
        handler.postDelayed(flush, 250L)
    }

    fun saveChanges() {
        handler.removeCallbacks(flush)
        if (pending.isEmpty()) return
        val edit = store.edit()
        pending.forEach { (key, value) -> edit.putInt(key, value) }
        if (manual) edit.remove("preset")
        edit.apply()
        pending.clear()
        manual = false
    }

    suspend fun snapshot(): EffectSettings = withContext(Dispatchers.Main.immediate) {
        saveChanges()
        val levels = buildMap {
            for ((name, value) in store.all) {
                if (!name.startsWith("band:") || value !is Int) continue
                name.substringAfter(':').toIntOrNull()?.let { put(it, value) }
            }
        }
        EffectSettings(store.getBoolean("enabled", false), store.getInt("bass", 0),
            store.getString("preset", null), levels)
    }

    suspend fun restoreSettings(settings: EffectSettings) {
        settings.validate()
        withContext(Dispatchers.Main.immediate) {
            saveChanges()
            val edit = store.edit().clear().putBoolean("enabled", settings.enabled)
                .putInt("bass", settings.bass).putString("preset", settings.preset)
            settings.levels.forEach { (frequency, level) -> edit.putInt("band:$frequency", level) }
            edit.apply()
            restoreAttached()
        }
        // Drain the asynchronous preferences write before clearing the DataStore restore journal.
        withContext(Dispatchers.IO) { check(store.edit().commit()) }
    }

    fun reset() {
        saveChanges()
        store.edit().clear().apply()
        restoreAttached()
    }

    private fun restoreAttached() {
        listOfNotNull(eq, lower).filter { runCatching { it.hasControl() }.getOrDefault(false) }.forEach(::restore)
        refresh()
    }

    private fun refresh() {
        val base = EffectState(session = session)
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
