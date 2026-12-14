package app.semplice.player.script

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackageStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val keys = KeyPairGenerator.getInstance("EC").also { it.initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val key = Base64.getEncoder().encodeToString(keys.public.encoded)
    private val template = PluginManifest("example.test", "Example", "1.0.0", "Test", "Demo", "^1.0.0",
        capabilities = listOf("explore"), permissions = listOf("storage", "player"))
    private val source = "definePlugin({async open(){return {title:'Hello'}}})"

    private fun standalone(spec: PluginManifest = template): ByteArray =
        "// @semplice ${Json.encodeToString(spec)}\n$source".encodeToByteArray()

    private fun packageZip(
        spec: PluginManifest = template,
        signed: Boolean = false,
        tamper: Boolean = false,
        extra: Map<String, ByteArray> = emptyMap(),
    ): ByteArray {
        val map = linkedMapOf("manifest.json" to Json.encodeToString(spec).encodeToByteArray(),
            "index.js" to source.encodeToByteArray()) + extra
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            fun add(name: String, payload: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(payload)
                zip.closeEntry()
            }
            for ((name, value) in map) add(name, if (tamper && name == "index.js") value + 1.toByte() else value)
            if (signed) {
                val signer = Signature.getInstance("SHA256withECDSA")
                signer.initSign(keys.private)
                map.toSortedMap().forEach { (name, content) -> signer.update("${content.packageDigest()}  $name\n".encodeToByteArray()) }
                add("signature.der", signer.sign())
            }
        }
        return bytes.toByteArray()
    }

    private suspend fun fails(block: suspend () -> Unit) {
        try {
            block()
            fail("Rejected operation unexpectedly succeeded")
        } catch (_: Exception) { /* expected */ }
    }

    @Test fun standaloneInstallAndPermissionsSurviveRestart() = runBlocking {
        val location = temporary.newFolder()
        val store = PackageStore(location, key)
        val preview = store.preview(standalone())
        val id = preview.manifest.id
        assertEquals(template, preview.manifest)
        assertFalse(preview.signed)
        assertTrue(store.installed.value.isEmpty())
        fails { store.install(preview, setOf("network")) }
        store.install(preview, setOf("storage"))
        assertTrue(store.source(id).endsWith(source))
        assertFalse(store.allowed(id, preview.digest, "player"))
        assertTrue(store.allowed(id, preview.digest, "storage"))
        store.writeValue(id, "tab", "songs")
        store.enable(id, false)
        assertFalse(store.allowed(id, preview.digest))
        fails { store.source(id) }
        val relaunched = PackageStore(location, key)
        relaunched.awaitReady()
        assertFalse(relaunched.installed.value.single().enabled)
        relaunched.enable(id, true)
        assertEquals("songs", relaunched.readValue(id, "tab"))
        relaunched.permissions(id, setOf("player"))
        assertFalse(relaunched.allowed(id, preview.digest, "storage"))
        fails { relaunched.readValue(id, "tab") }
        assertTrue(relaunched.allowed(id, preview.digest, "player"))
    }

    @Test fun signatureCoversAssetsAndOfficialIdsCannotBeClaimed() = runBlocking {
        val store = PackageStore(temporary.newFolder(), key)
        val spec = template.copy(id = "bilibili", icon = "art/icon.png")
        val assets = mapOf("art/icon.png" to byteArrayOf(1, 2, 3))
        fails { store.preview(packageZip(spec, extra = assets)) }
        fails { store.preview(standalone(spec.copy(icon = null))) }
        fails { store.preview(packageZip(spec, signed = true, tamper = true, extra = assets)) }
        val bytes = packageZip(spec, signed = true, extra = assets)
        val otherKey = PackageStore(temporary.newFolder(), PLUGIN_PUBLIC_KEY)
        fails { otherKey.preview(bytes) }
        val preview = store.preview(bytes)
        assertTrue(preview.signed)
        store.install(preview, setOf("player"))
        assertArrayEquals(assets.getValue("art/icon.png"), store.asset(spec.id, "art/icon.png"))
        assertEquals(source, store.source(spec.id))
        fails { store.asset(spec.id, "../install.json") }
    }

    @Test fun signedThirdPartyIdCannotBeReplacedByUnsignedUpdate() = runBlocking {
        val store = PackageStore(temporary.newFolder(), key)
        store.install(store.preview(packageZip(signed = true)), emptySet())
        fails { store.preview(standalone(template.copy(version = "1.0.1"))) }
    }

    @Test fun updatesAndRollbackRevokeStaleCallbacksAndKeepSettings() = runBlocking {
        val store = PackageStore(temporary.newFolder(), key)
        val id = template.id
        val one = store.preview(standalone())
        store.install(one, template.permissions.toSet())
        store.writeValue(id, "color", "green")
        val two = store.preview(packageZip(template.copy(version = "1.0.1")))
        fails { store.install(two, emptySet()) { error("script error") } }
        assertEquals(one.digest, store.installed.value.single().digest)
        assertFalse(store.installed.value.single().canRollback)
        store.install(two, setOf("storage"))
        assertTrue(store.installed.value.single().canRollback)
        assertFalse(store.allowed(id, one.digest))
        fails { store.source(id, one.digest) }
        fails { store.permissions(id, setOf("player"), one.digest) }
        fails { store.install(two, emptySet()) }
        fails { store.preview(standalone()) }
        fails { store.writeValue(id, "color", "red", one.digest) }
        assertEquals("green", store.readValue(id, "color"))
        store.writeValue(id, "color", "red", two.digest)
        store.rollback(id)
        assertEquals(one.digest, store.installed.value.single().digest)
        assertFalse(store.allowed(id, one.digest, "player"))
        assertEquals("green", store.readValue(id, "color"))
        fails { store.rollback(id) }
        store.remove(id, clearData = false)
        assertFalse(store.allowed(id, one.digest))
        store.install(one, setOf("storage"))
        assertEquals("green", store.readValue(id, "color"))
        store.remove(id, clearData = true)
        store.install(one, setOf("storage"))
        assertNull(store.readValue(id, "color"))
    }

    @Test fun clearDataRemovesBothRevisionsAndKeepsOtherPlugins() = runBlocking {
        val store = PackageStore(temporary.newFolder(), key)
        val grant = setOf("storage")
        store.install(store.preview(standalone()), grant)
        store.writeValue(template.id, "color", "green")
        store.install(store.preview(standalone(template.copy(version = "1.1.0"))), grant)
        store.install(store.preview(standalone(template.copy(id = "other"))), grant)
        store.writeValue("other", "color", "blue")
        store.clearData(template.id)
        assertNull(store.readValue(template.id, "color"))
        store.rollback(template.id)
        assertNull(store.readValue(template.id, "color"))
        assertEquals("blue", store.readValue("other", "color"))
    }

    @Test fun previewBytesCannotChangeAfterApproval() = runBlocking {
        val store = PackageStore(temporary.newFolder(), key)
        val preview = store.preview(standalone())
        preview.bytes[0] = 0
        fails { store.install(preview, emptySet()) }
        assertTrue(store.installed.value.isEmpty())
    }

    @Test fun invalidManifestsAndUnsafeArchivesAreRejected() = runBlocking {
        val store = PackageStore(temporary.newFolder(), key)
        for (bad in listOf(
            template.copy(id = "../other"), template.copy(version = "1.0.preview"), template.copy(apiVersion = "^2.0.0"),
            template.copy(entry = "../index.js"), template.copy(dependencies = mapOf(template.id to "^1.0.0")),
            template.copy(icon = "missing.jpg"), template.copy(permissions = listOf("shell")),
            template.copy(domains = listOf("localhost")), template.copy(domains = listOf("*")),
        )) fails { store.preview(packageZip(bad)) }
        for (path in listOf("../abuse.js", "folder/../../abuse.js", "classes.dex", "bin/lib.so",
            "Index.JS", "raw\\path.txt", "/tmp/plugin.js", "a//b.js", "look\nalike.js")) {
            fails { store.preview(packageZip(extra = mapOf(path to byteArrayOf(0)))) }
        }
        val large = ByteArray(4 * 1024 * 1024)
        fails { store.preview(packageZip(extra = (1..4).associate { "$it.png" to large })) }
        fails { store.preview(packageZip(extra = (1..127).associate { "$it.txt" to byteArrayOf() })) }
        fails { store.preview(packageZip().dropLast(22).toByteArray()) }
        fails { ByteArrayInputStream(byteArrayOf(1, 2, 3)).bounded(2) }
    }

    @Test fun dependenciesAreCheckedAtEveryUse() = runBlocking {
        val store = PackageStore(temporary.newFolder(), key)
        val dependent = store.preview(standalone(template.copy(dependencies = mapOf("provider" to "^1.0.0"))))
        store.install(dependent, emptySet())
        assertFalse(store.allowed(template.id, dependent.digest))
        val provider = template.copy(id = "provider")
        store.install(store.preview(standalone(provider)), emptySet())
        assertTrue(store.allowed(template.id, dependent.digest))
        store.enable(provider.id, false)
        assertFalse(store.allowed(template.id, dependent.digest))
        store.enable(provider.id, true)
        store.install(store.preview(standalone(provider.copy(version = "2.0.0"))), emptySet())
        assertFalse(store.allowed(template.id, dependent.digest))
        store.rollback(provider.id)
        assertTrue(store.allowed(template.id, dependent.digest))
        store.remove(provider.id, false)
        assertFalse(store.allowed(template.id, dependent.digest))
    }

    @Test fun damagedUpdateRecoversPreviousVersionDisabled() = runBlocking {
        val location = temporary.newFolder()
        val store = PackageStore(location, key)
        val first = store.preview(standalone())
        val second = store.preview(standalone(template.copy(version = "1.0.1")))
        store.install(first, emptySet())
        store.install(second, emptySet())
        File(location, "${template.id}/${second.digest}.pkg").writeText("changed")
        fails { store.source(template.id) }
        val restored = PackageStore(location, key)
        restored.awaitReady()
        val recovered = restored.installed.value.single()
        assertEquals(first.digest, recovered.digest)
        assertFalse(recovered.enabled)
        assertEquals("recovered", recovered.lastError)
        restored.enable(template.id, true)
        assertTrue(restored.source(template.id).endsWith(source))
    }

    @Test fun publicHttpsDomainAndAddressPolicy() = runBlocking {
        val domains = listOf("example.com", "*.media.example.org")
        for (url in listOf("https://example.com/file", "https://sample.media.example.org/track")) {
            assertEquals(url, pluginNetworkUrl(url, domains).toString())
        }
        for (url in listOf("http://example.com", "https://example.com.invalid", "https://user@example.com",
            "https://media.example.org", "https://xmedia.example.org", "https://127.0.0.1", "https://[::1]")) {
            fails { pluginNetworkUrl(url, domains) }
        }
        for (ip in listOf("127.0.0.1", "0.0.0.0", "169.254.169.254", "10.1.2.3", "192.168.1.1",
            "100.64.0.1", "172.16.0.1", "224.0.0.2", "::1", "fc00::10", "fe80::1", "64:ff9b::7f00:1", "2002:7f00:1::")) {
            assertFalse(ip, publicAddress(InetAddress.getByName(ip)))
        }
        assertTrue(publicAddress(InetAddress.getByName("8.8.8.8")))
        assertTrue(publicAddress(InetAddress.getByName("2606:4700:4700::1111")))
    }
}
