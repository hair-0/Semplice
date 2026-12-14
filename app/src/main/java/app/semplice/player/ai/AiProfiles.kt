package app.semplice.player.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@kotlinx.serialization.Serializable internal data class PublicProfile(val vendor: AiVendor, val endpoint: String, val model: String)
@kotlinx.serialization.Serializable internal data class ProfileSettings(val enabled: Boolean, val active: AiVendor, val profiles: List<PublicProfile>) {
    fun validate() {
        require(profiles.size <= AiVendor.entries.size && profiles.distinctBy { it.vendor }.size == profiles.size)
        for (profile in profiles) {
            require(profile.model.length <= 200 && profile.endpoint.length <= 2048)
            apiEndpoint(profile.endpoint, profile.vendor.protocol)
        }
    }
}

internal class AiProfiles(context: Context) {
    val prompts = PromptStore(context)
    val meter = UsageMeter(context.applicationContext)
    suspend fun forTask(name: String, fallback: AiProfile?): AiProfile? {
        val vendor = meter.options.value.assignments[name] ?: return fallback
        return withContext(Dispatchers.IO) {
            lock.withLock {
                migrate()
                load(slot(vendor))?.takeIf { it.key.isNotBlank() } ?: throw AiFailure(AiIssue.CONFIGURATION)
            }
        }
    }
    private val store = context.getSharedPreferences("ai_profiles", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val alias = "semplice-model-profiles-v1"

    private val mutableEnabled = kotlinx.coroutines.flow.MutableStateFlow(store.getBoolean("enabled",
        store.getString("active", null)?.let { store.contains(it) } == true))
    val enabled: kotlinx.coroutines.flow.StateFlow<Boolean> = mutableEnabled

    internal suspend fun setEnabled(value: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!store.edit().putBoolean("enabled", value).commit()) throw AiFailure(AiIssue.CONFIGURATION)
            mutableEnabled.value = value
        }
    }

    suspend fun publicSettings(): ProfileSettings = withContext(Dispatchers.IO) { lock.withLock {
        migrate()
        ProfileSettings(enabled.value, activeVendor(), AiVendor.entries.mapNotNull { vendor ->
            load(slot(vendor))?.let { PublicProfile(vendor, it.base, it.model) }
        })
    } }

    suspend fun restorePublic(value: ProfileSettings) = withContext(Dispatchers.IO) { lock.withLock {
        value.validate()
        migrate()
        val edit = store.edit()
        // A local-edition backup can omit every provider. Absence is not a request to
        // forget a device key. A changed endpoint must still require fresh credentials.
        for (config in value.profiles) {
            val vendor = config.vendor
            val old = load(slot(vendor))
            val key = old?.takeIf { apiEndpoint(it.base, vendor.protocol) == apiEndpoint(config.endpoint, vendor.protocol) }?.key.orEmpty()
            edit.putString(slot(vendor), seal(AiProfile(vendor.protocol, config.endpoint, config.model, key, vendor), slot(vendor)))
        }
        if (value.profiles.any { it.vendor == value.active }) edit.putString("active_slot", value.active.name)
        check(edit.putBoolean("enabled", value.enabled).commit())
        mutableEnabled.value = value.enabled
    } }

    private fun activeVendor() = AiVendor.entries.firstOrNull { it.name == store.getString("active_slot", null) } ?: AiVendor.OPENAI
    private fun slot(vendor: AiVendor) = "model:" + vendor.name

    suspend fun info(vendor: AiVendor): AiProfileInfo = withContext(Dispatchers.IO) {
        lock.withLock { migrate(); describe(vendor) }
    }
    suspend fun info(protocol: AiProtocol): AiProfileInfo = info(AiVendor.native(protocol))
    suspend fun activeInfo(): AiProfileInfo = withContext(Dispatchers.IO) {
        lock.withLock { migrate(); describe(activeVendor()) }
    }
    suspend fun active(): AiProfile? = withContext(Dispatchers.IO) {
        lock.withLock { migrate(); load(slot(activeVendor()))?.takeIf { it.key.isNotBlank() } }
    }
    private fun audioSlot(service: SpeechService) = "transcription:" + service.name
    private fun selectedSpeech() = SpeechService.entries.firstOrNull { it.name == store.getString("asr", null) } ?: SpeechService.OPENAI
    private fun readSpeech(service: SpeechService): AiProfile? {
        load(audioSlot(service))?.let { return it }
        if (service != SpeechService.OPENAI || store.contains("asr")) return null
        return load(slot(AiVendor.OPENAI))?.takeIf {
            apiEndpoint(it.base, it.protocol) == apiEndpoint(AiVendor.OPENAI.endpoint, AiProtocol.OPENAI)
        }?.copy(base = service.url, model = service.defaultModel, speech = service)
    }
    internal suspend fun audioProfile(): AiProfile? = withContext(Dispatchers.IO) {
        lock.withLock { migrate(); readSpeech(selectedSpeech())?.takeIf { it.key.isNotBlank() } }
    }
    suspend fun audioInfo(service: SpeechService? = null) = withContext(Dispatchers.IO) {
        lock.withLock {
            migrate()
            val type = service ?: selectedSpeech()
            val value = readSpeech(type)
            SpeechConfig(type, value?.base ?: type.url, value?.model ?: type.defaultModel, value?.key?.isNotBlank() == true)
        }
    }
    suspend fun draftAudio(service: SpeechService, base: String, model: String, secret: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            migrate()
            val url = service.resolve(base)
            val key = secret.trim().ifEmpty { readSpeech(service)?.takeIf { it.base == url }?.key.orEmpty() }
            if (key.isEmpty() || key.length > 4096 || key.any { it.code !in 33..126 } ||
                model.isBlank() || model.length > 200) throw AiFailure(AiIssue.CONFIGURATION)
            AiProfile(AiProtocol.OPENAI, url, model.trim(), key, speech = service)
        }
    }
    suspend fun saveAudio(profile: AiProfile) = withContext(Dispatchers.IO) {
        lock.withLock {
            val type = requireNotNull(profile.speech)
            val name = audioSlot(type)
            check(store.edit().putString(name, seal(profile, name)).putString("asr", type.name).commit())
        }
    }
    suspend fun clearAudio(service: SpeechService) = withContext(Dispatchers.IO) {
        lock.withLock {
            val edit = store.edit().remove(audioSlot(service))
            if (service == selectedSpeech()) edit.putString("asr", service.name)
            check(edit.commit())
        }
    }
    private fun describe(vendor: AiVendor): AiProfileInfo {
        val stored = load(slot(vendor))
        return AiProfileInfo(vendor.protocol, stored?.base ?: vendor.endpoint, stored?.model.orEmpty(),
            stored?.key?.isNotBlank() == true, activeVendor() == vendor, vendor)
    }

    suspend fun draft(protocol: AiProtocol, base: String, model: String, secret: String): AiProfile =
        draft(AiVendor.native(protocol), base, model, secret)

    suspend fun draft(vendor: AiVendor, base: String, model: String, secret: String): AiProfile = withContext(Dispatchers.IO) {
        lock.withLock {
            migrate()
            val endpoint = apiEndpoint(base, vendor.protocol)
            val previous = load(slot(vendor))
            val secretValue = secret.trim().ifEmpty {
                previous?.takeIf { apiEndpoint(it.base, it.protocol) == endpoint }?.key.orEmpty()
            }
            if (secretValue.isEmpty() || secretValue.length > 4096 || secretValue.any { it.isISOControl() || it.code > 126 } ||
                model.isBlank() || model.length > 200) throw AiFailure(AiIssue.CONFIGURATION)
            AiProfile(vendor.protocol, endpoint.toString(), model.trim(), secretValue, vendor)
        }
    }

    suspend fun save(profile: AiProfile) = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                migrate()
                require(profile.vendor.protocol == profile.protocol)
                check(store.edit().putString(slot(profile.vendor), seal(profile, slot(profile.vendor)))
                    .putString("active_slot", profile.vendor.name).commit())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw AiFailure(AiIssue.CONFIGURATION)
            }
        }
    }

    suspend fun clear(vendor: AiVendor) = withContext(Dispatchers.IO) {
        lock.withLock { migrate(); check(store.edit().remove(slot(vendor)).commit()) }
    }
    suspend fun clear(protocol: AiProtocol) = clear(AiVendor.native(protocol))

    private fun migrate() {
        if (store.getBoolean("slots_v2", false)) return
        val edit = store.edit()
        val active = store.getString("active", null)
        for (protocol in AiProtocol.entries) {
            val legacy = load(protocol.name)?.takeIf { it.protocol == protocol } ?: continue
            val preset = AiVendor.recognize(protocol, legacy.base)
            edit.putString(slot(preset), seal(legacy.copy(vendor = preset), slot(preset)))
            if (active == protocol.name) edit.putString("active_slot", preset.name)
            edit.remove(protocol.name)
        }
        check(edit.putBoolean("enabled", mutableEnabled.value).putBoolean("slots_v2", true).commit())
    }

    private fun seal(profile: AiProfile, slot: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(slot.encodeToByteArray())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(Json.encodeToString(profile).encodeToByteArray()), Base64.NO_WRAP)
    }

    private fun load(slot: String): AiProfile? {
        val stored = store.getString(slot, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            require(bytes.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(slot.encodeToByteArray())
            Json.decodeFromString<AiProfile>(cipher.doFinal(bytes.copyOfRange(12, bytes.size)).decodeToString())
        }.getOrNull()
    }

    private fun key(): SecretKey {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keystore.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
}
