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

internal class AiProfiles(context: Context) {
    private val store = context.getSharedPreferences("ai_profiles", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val alias = "semplice-model-profiles-v1"

    suspend fun info(protocol: AiProtocol): AiProfileInfo = withContext(Dispatchers.IO) {
        lock.withLock {
            val active = activeProtocol()
            val old = load(protocol)
            AiProfileInfo(protocol, old?.base ?: protocol.defaultBase, old?.model.orEmpty(), old != null, active == protocol)
        }
    }
    suspend fun activeInfo(): AiProfileInfo = info(activeProtocol())

    suspend fun active(): AiProfile? = withContext(Dispatchers.IO) { lock.withLock { load(activeProtocol()) } }

    suspend fun draft(protocol: AiProtocol, base: String, model: String, secret: String): AiProfile = withContext(Dispatchers.IO) {
        lock.withLock {
            val endpoint = apiEndpoint(base, protocol)
            val previous = load(protocol)
            val key = secret.trim().ifEmpty {
                previous?.takeIf { apiEndpoint(it.base, protocol) == endpoint }?.key.orEmpty()
            }
            if (key.isEmpty() || key.length > 4096 || key.any { it.isISOControl() || it.code > 126 } ||
                model.isBlank() || model.length > 200) throw AiFailure(AiIssue.CONFIGURATION)
            AiProfile(protocol, endpoint.toString(), model.trim(), key)
        }
    }

    suspend fun save(profile: AiProfile) = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key())
                cipher.updateAAD(profile.protocol.name.encodeToByteArray())
                val encrypted = cipher.doFinal(Json.encodeToString(profile).encodeToByteArray())
                check(store.edit().putString(profile.protocol.name, Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP))
                    .putString("active", profile.protocol.name).commit())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw AiFailure(AiIssue.CONFIGURATION)
            }
        }
    }

    suspend fun clear(protocol: AiProtocol) = withContext(Dispatchers.IO) {
        lock.withLock { check(store.edit().remove(protocol.name).commit()) }
    }

    private fun activeProtocol() = AiProtocol.entries.firstOrNull { it.name == store.getString("active", null) } ?: AiProtocol.OPENAI

    private fun load(protocol: AiProtocol): AiProfile? {
        val stored = store.getString(protocol.name, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            require(bytes.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(protocol.name.encodeToByteArray())
            Json.decodeFromString<AiProfile>(cipher.doFinal(bytes.copyOfRange(12, bytes.size)).decodeToString())
                .takeIf { it.protocol == protocol }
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
