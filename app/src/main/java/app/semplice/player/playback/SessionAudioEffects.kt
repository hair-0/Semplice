package app.semplice.player.playback

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class EffectBand(val frequency: Int, val level: Int)
internal data class EffectState(val bands: List<EffectBand> = emptyList(), val presets: List<String> = emptyList(),
    val enabled: Boolean = false, val bass: Int? = null, val minimum: Int = -1500, val maximum: Int = 1500)

internal class SessionAudioEffects(context: Context) {
    private val store = context.getSharedPreferences("session_audio_effects", Context.MODE_PRIVATE)
    private var session = 0
    private var eq: Equalizer? = null
    private var lower: BassBoost? = null
    private val mutable = MutableStateFlow(EffectState())
    val state = mutable.asStateFlow()

    fun attach(id: Int) {
        if (id == session) return
        runCatching { eq?.release() }
        runCatching { lower?.release() }
        session = id
        eq = if (id > 0) runCatching { Equalizer(0, id) }.getOrNull() else null
        lower = if (id > 0) runCatching {
            BassBoost(0, id).let { boost ->
                if (boost.strengthSupported) boost else { boost.release(); null }
            }
        }.getOrNull() else null
        eq?.let { effect -> runCatching {
            val bounds = effect.bandLevelRange
            for (index in 0 until effect.numberOfBands.toInt()) {
                val hz = effect.getCenterFreq(index.toShort())
                val stored = store.getInt("band:$hz", 0).coerceIn(bounds[0].toInt(), bounds[1].toInt())
                effect.setBandLevel(index.toShort(), stored.toShort())
            }
            effect.enabled = store.getBoolean("enabled", false)
        } }
        adjustBass(store.getInt("bass", 0), save = false)
        publish()
    }

    fun toggle(enable: Boolean) {
        val effect = eq ?: return
        runCatching {
            effect.enabled = enable
            store.edit().putBoolean("enabled", enable).apply()
        }
        publish()
    }

    fun band(index: Int, value: Int) {
        val effect = eq ?: return
        runCatching {
            val key = index.toShort()
            val min = effect.bandLevelRange[0].toInt()
            val max = effect.bandLevelRange[1].toInt()
            val level = value.coerceIn(min, max)
            effect.setBandLevel(key, level.toShort())
            store.edit().putInt("band:${effect.getCenterFreq(key)}", level).apply()
        }
        publish()
    }

    fun preset(index: Int) {
        val effect = eq ?: return
        runCatching {
            effect.usePreset(index.toShort())
            val edit = store.edit()
            for (i in 0 until effect.numberOfBands.toInt()) {
                edit.putInt("band:${effect.getCenterFreq(i.toShort())}", effect.getBandLevel(i.toShort()).toInt())
            }
            edit.apply()
        }
        publish()
    }

    fun bass(value: Int) { adjustBass(value, save = true); publish() }

    fun reset() {
        store.edit().clear().apply()
        eq?.let { effect -> runCatching {
            for (i in 0 until effect.numberOfBands.toInt()) effect.setBandLevel(i.toShort(), 0)
            effect.enabled = false
        } }
        adjustBass(0, save = false)
        publish()
    }

    private fun adjustBass(value: Int, save: Boolean) {
        val bass = lower ?: return
        runCatching {
            val strength = value.coerceIn(0, 1000)
            bass.setStrength(strength.toShort())
            bass.enabled = strength != 0
            if (save) store.edit().putInt("bass", strength).apply()
        }
    }

    private fun publish() {
        val fresh = eq?.let { effect ->
            runCatching {
                val bands = List(effect.numberOfBands.toInt()) {
                    EffectBand(effect.getCenterFreq(it.toShort()) / 1000, effect.getBandLevel(it.toShort()).toInt())
                }
                val presets = List(effect.numberOfPresets.toInt()) { effect.getPresetName(it.toShort()) }
                EffectState(bands, presets, effect.enabled, minimum = effect.bandLevelRange[0].toInt(),
                    maximum = effect.bandLevelRange[1].toInt())
            }.getOrNull()
        } ?: EffectState()
        mutable.value = fresh.copy(bass = lower?.let { runCatching { it.roundedStrength.toInt() }.getOrNull() })
    }
}
