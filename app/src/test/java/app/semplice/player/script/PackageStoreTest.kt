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

    private fun bundledAssets(vararg packages: Pair<String, ByteArray>): MutableMap<String, ByteArray> {
        val assets = packages.associate { (id, bytes) -> "plugins/$id-1.0.0.zip" to bytes }.toMutableMap()
        assets["plugins/SHA256SUMS"] = assets.entries.joinToString("\n") { (path, bytes) ->
            "${bytes.packageDigest()}  ${path.substringAfter('/')}"
        }.encodeToByteArray()
        return assets
    }

    @Test fun publishedDefaultsRequireReviewAndRespectRemovalAcrossRestarts() = runBlocking {
        val location = temporary.newFolder()
        val assets = File("src/main/assets")
        val reads = mutableListOf<String>()
        suspend fun launchStore() = PackageStore(location, PLUGIN_PUBLIC_KEY, bundledAssets = {
            reads.add(it)
            assets.resolve(it).inputStream()
        }).apply { awaitReady() }
        val store = launchStore()
        val plugins = store.installed.value.associateBy { it.manifest.id }
        assertEquals(setOf("ai-library", "batch-workspace", "ai-statistics", "listening-statistics"), plugins.keys)
        for ((id, plugin) in plugins) {
            assertEquals("1.0.1", plugin.manifest.version)
            assertTrue(plugin.signed && plugin.enabled && plugin.pendingReview)
            assertTrue(plugin.permissions.isEmpty())
            assertFalse(plugin.availableToBatch)
            assertFalse(store.allowed(id, plugin.digest))
            fails { store.source(id) }
            assertTrue(store.asset(id, requireNotNull(plugin.manifest.icon)).isNotEmpty())
        }
        val id = "ai-library"
        val digest = plugins.getValue(id).digest
        // A third-party ID must not collide with the one-time installation marker.
        val userPlugin = store.preview(standalone(template.copy(id = "bundled-ai-library.seen")))
        store.install(userPlugin, emptySet())
        val dependent = store.preview(standalone(template.copy(dependencies = mapOf(id to "^1.0.0"))))
        store.install(dependent, emptySet())
        store.enable(id, false)
        store.enable(id, true)
        fails { store.permissions(id, setOf("storage"), "stale") }
        assertFalse(store.allowed(template.id, dependent.digest))
        store.permissions(id, setOf("storage", "library"), digest)
        assertFalse(store.installed.value.single { it.manifest.id == id }.availableToBatch)
        store.permissions(id, setOf("storage", "library", "ai"), digest)
        assertTrue(store.installed.value.single { it.manifest.id == id }.availableToBatch)
        store.permissions(id, setOf("storage"), digest)
        assertFalse(store.installed.value.single { it.manifest.id == id }.availableToBatch)
        assertTrue(store.allowed(template.id, dependent.digest))
        assertFalse(store.allowed(id, digest, "network"))
        store.writeValue(id, "mode", "metadata")
        store.permissions("ai-statistics", emptySet())
        store.remove("batch-workspace", clearData = false)
        reads.clear()
        val restored = launchStore()
        assertTrue(reads.isEmpty())
        val entries = restored.installed.value.associateBy { it.manifest.id }
        assertTrue(userPlugin.manifest.id in entries)
        assertFalse("batch-workspace" in entries)
        assertTrue(entries.getValue("listening-statistics").pendingReview)
        assertFalse(entries.getValue("ai-statistics").pendingReview)
        assertEquals(setOf("storage"), restored.granted(id))
        assertEquals("metadata", restored.readValue(id, "mode"))

        for (remaining in entries.keys) restored.remove(remaining, clearData = false)
        val empty = launchStore()
        assertTrue(empty.installed.value.isEmpty())
        assertTrue(reads.isEmpty())
        val reimport = empty.preview(assets.resolve("plugins/ai-library-1.0.1.zip").readBytes())
        empty.install(reimport, setOf("storage"))
        assertEquals("metadata", empty.readValue(id, "mode"))
        assertEquals(id, launchStore().installed.value.single().manifest.id)
    }

    @Test fun updateOnlyKnownBundlesAndRespectRollbackRevocationAndRemoval() = runBlocking {
        val root = temporary.newFolder()
        val id = "ai-library"
        val spec = template.copy(id = id, permissions = listOf("network", "storage"), domains = listOf("a.example.org"))
        val old = packageZip(spec, signed = true)
        val next = packageZip(spec.copy(version = "1.0.1", domains = spec.domains + "b.example.org",
            permissions = spec.permissions + "library"), signed = true)
        val initial = PackageStore(root, key)
        initial.install(initial.preview(old), spec.permissions.toSet())
        initial.writeValue(id, "mode", "cover")
        initial.enable(id, false)
        root.resolve(".bundled-$id.seen").createNewFile() // v1.0.1 player
        suspend fun launch(previous: String = old.packageDigest()) = PackageStore(root, key,
            bundledAssets = { name -> when (name) {
                "plugins/SHA256SUMS" -> ("${next.packageDigest()}  $id-1.0.1.zip\n").byteInputStream()
                "plugins/$id-1.0.1.zip" -> next.inputStream()
                else -> error(name)
            } }, releases = mapOf(id to BundledRelease("1.0.1", setOf(previous)))).apply { awaitReady() }
        assertEquals(old.packageDigest(), launch("not-shipped").installed.value.single().digest)
        val upgraded = launch()
        val plugin = upgraded.installed.value.single()
        assertEquals(next.packageDigest(), plugin.digest)
        assertFalse(plugin.enabled)
        assertTrue(plugin.pendingReview)
        assertEquals(setOf("storage"), plugin.permissions)
        upgraded.enable(id, true)
        assertFalse(upgraded.allowed(id, plugin.digest))
        upgraded.permissions(id, setOf("storage"), plugin.digest)
        assertEquals("cover", upgraded.readValue(id, "mode"))
        upgraded.rollback(id)
        val rolled = launch()
        assertEquals(old.packageDigest(), rolled.installed.value.single().digest)
        assertEquals(setOf("storage"), rolled.granted(id))
        rolled.remove(id, clearData = false)
        val removed = launch()
        assertTrue(removed.installed.value.isEmpty())
        removed.install(removed.previewBundled(id), setOf("storage"))
        assertEquals("cover", removed.readValue(id, "mode"))
    }

    @Test fun batchProvidersLoseAccessToTrackInputWhenLibraryAccessIsRevoked() = runBlocking {
        val store = PackageStore(temporary.newFolder(), key)
        for (id in listOf("ai-library", "online-lyrics")) {
            val grants = if (id == "ai-library") setOf("network", "ai") else setOf("network")
            val spec = template.copy(id = id, permissions = grants.toList() + "library")
            store.install(store.preview(packageZip(spec, signed = true)), spec.permissions.toSet())
            fun provider() = store.installed.value.single { it.manifest.id == id }
            assertTrue(provider().availableToBatch)
            store.permissions(id, grants)
            assertTrue(provider().readyToRun)
            assertFalse(provider().availableToBatch)
        }
    }

    @Test fun defaultsRespectExistingRevisionsAndRetainedSettingsFromEarlierPlayers() = runBlocking {
        val location = temporary.newFolder()
        val original = PackageStore(location, key)
        val id = "ai-library"
        val old = original.preview(packageZip(template.copy(id = id, version = "2.0.0"), signed = true))
        original.install(old, setOf("storage"))
        original.writeValue(id, "key", "saved")
        original.enable(id, false)
        val removed = "batch-workspace"
        location.resolve(removed).apply { mkdirs() }.resolve("values.json").writeText("""{"key":"retained"}""")
        val zip = packageZip(template.copy(id = removed), signed = true)
        val assets = bundledAssets(id to packageZip(template.copy(id = id), signed = true), removed to zip,
            "ai-statistics" to packageZip(template.copy(id = "ai-statistics"), signed = true))
        val upgraded = PackageStore(location, key, bundledAssets = { assets.getValue(it).inputStream() },
                releases = BUNDLED_RELEASES.mapValues { BundledRelease("1.0.0") })
        upgraded.awaitReady()
        val entries = upgraded.installed.value.associateBy { it.manifest.id }
        assertEquals(setOf(id, "ai-statistics"), entries.keys)
        assertEquals(original.installed.value.single(), entries.getValue(id))
        upgraded.enable(id, true)
        assertEquals("saved", upgraded.readValue(id, "key"))
        upgraded.install(upgraded.preview(zip), setOf("storage"))
        assertEquals("retained", upgraded.readValue(removed, "key"))
    }

    @Test fun badDefaultsAreIsolatedAndOnlyFailedPackagesRetry() = runBlocking {
        val location = temporary.newFolder()
        val id = "ai-library"
        val spec = template.copy(id = id)
        val other = "ai-statistics"
        val valid = packageZip(spec, signed = true)
        val companion = packageZip(template.copy(id = other), signed = true)
        suspend fun launchStore(assets: Map<String, ByteArray>) =
            PackageStore(location, key, bundledAssets = { assets.getValue(it).inputStream() },
                releases = BUNDLED_RELEASES.mapValues { BundledRelease("1.0.0") }).apply { awaitReady() }
        assertTrue(launchStore(emptyMap()).installed.value.isEmpty())
        val assets = bundledAssets(id to valid, other to companion, "example.test" to packageZip(signed = true))
        assets["plugins/$id-1.0.0.zip"] = packageZip(spec.copy(description = "Different package"), signed = true)
        val partial = launchStore(assets)
        assertEquals(other, partial.installed.value.single().manifest.id)
        partial.remove(other, clearData = true)
        for (invalid in listOf(packageZip(spec), packageZip(spec, signed = true, tamper = true),
            companion, packageZip(spec.copy(version = "1.0.1"), signed = true))) {
            assertTrue(launchStore(bundledAssets(id to invalid, other to companion)).installed.value.isEmpty())
        }
        val restored = launchStore(bundledAssets(id to valid, other to companion))
        assertEquals(id, restored.installed.value.single().manifest.id)
        val update = restored.preview(packageZip(spec.copy(version = "1.0.1"), signed = true))
        restored.install(update, setOf("storage"))
        assertTrue(restored.allowed(id, update.digest))
        restored.rollback(id)
        assertTrue(restored.installed.value.single().pendingReview)
        assertFalse(restored.allowed(id, valid.packageDigest()))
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
