package app.semplice.player.script

import android.content.Context
import app.semplice.player.sempliceGraph
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.semplice.player.plugins.*
import app.semplice.player.library.Track
import java.io.File
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.RequestBody.Companion.toRequestBody

/** An empty fields object is normal on a source-only retry. Use the reviewed query in that case. */
internal fun catalogVariants(input: JsonObject): Map<String, String> = buildMap {
    val data = input["data"] as? JsonObject
    val lookup = data?.get("lookup") as? JsonObject
    val track = (data?.get("track") ?: input["track"]) as? JsonObject
    val fields = (input["fields"] as? JsonObject)?.takeIf { data?.str("source").isNullOrEmpty() }
    for ((key, name) in listOf("title" to "Title", "artist" to "Artist")) {
        val text = ((fields?.get(key) as? JsonPrimitive)?.contentOrNull ?: (lookup?.get(key) as? JsonPrimitive)?.contentOrNull
            ?: track?.str(key)).orEmpty().take(320).trim()
        val alt = app.semplice.player.library.otherScript(text) ?: continue
        if (alt.isNotBlank() && alt != text) {
            put("alternate$name", alt)
            put("original$name", text)
        }
    }
}

internal class MissingPluginAccess(val grant: String) : IllegalStateException()

/** One malformed response field must not mask other independently authorised mirrors. */
internal fun mediaCandidates(values: JsonArray, domains: List<String>): List<HttpUrl> =
    values.asSequence().take(32).mapNotNull { value ->
        val raw = (value as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        if (raw.length !in 9..16384 || raw.any { it.isWhitespace() || it == '\\' }) return@mapNotNull null
        try { pluginNetworkUrl(raw, domains).takeIf { it.fragment == null } }
        catch (_: IllegalArgumentException) { null }
    }.distinct().take(3).toList()

/** Only fixed reason codes may leave the isolated resolver. Never echo URLs or provider payloads. */
internal fun mediaFailure(error: Exception): PluginIssue {
    if (error is MissingPluginAccess) return PluginIssue.DISABLED
    if (error is java.net.SocketTimeoutException) return PluginIssue.TIMEOUT
    if (error is java.io.IOException) return PluginIssue.NETWORK
    val reason = error.message.orEmpty().substringBefore('\n').substringAfter("Error: ").trim()
    return when (reason) {
        "VERIFY", "HTTP 412" -> PluginIssue.VERIFY
        "LIMIT", "HTTP 429" -> PluginIssue.LIMIT
        "LOGIN_REQUIRED", "AGE_CHECK_REQUIRED" -> PluginIssue.LOGIN
        "REGION" -> PluginIssue.REGION
        "RESTRICTED", "UNPLAYABLE", "HTTP 401", "HTTP 403", "HTTP 451" -> PluginIssue.RESTRICTED
        "timeout", "Plugin execution timed out" -> PluginIssue.TIMEOUT
        "dns", "tls", "connection", "address", "HTTP 408", "HTTP 500", "HTTP 502", "HTTP 503", "HTTP 504" -> PluginIssue.NETWORK
        "PROTOCOL", "WRONG_TRACK", "size", "redirect", "invalid" -> PluginIssue.PROTOCOL
        "FILE_LIMIT" -> PluginIssue.FILE_LIMIT
        else -> PluginIssue.UNAVAILABLE
    }
}

internal fun bufferedMediaExtension(file: File): String {
    val prefix = java.io.DataInputStream(file.inputStream()).use { it.readInt() }
    return if (prefix == 0x1a45dfa3) "webm" else "m4a"
}

internal object ScriptRegistry {
    val packages = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    fun active(id: String, grant: String) = packages.value.any {
        it.readyToRun && it.manifest.id == id && grant in it.permissions
    }
}

internal fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.num(key: String) = str(key).toLongOrNull() ?: 0
internal fun JsonObject.array(key: String) = this[key] as? JsonArray ?: JsonArray(emptyList())
internal fun Track.asScriptItem() = buildJsonObject {
    put("id", id); put("title", title); put("artist", artist); put("album", album); put("durationMs", durationMs)
}
internal typealias ScriptCallback = suspend (String, JsonObject) -> JsonElement
internal fun decodeIcon(bytes: ByteArray, size: Int = 256): Bitmap? {
    if (size !in 1..4096) return null
    val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt)
    if (opt.outWidth !in 1..13000 || opt.outHeight !in 1..13000) return null
    opt.inJustDecodeBounds = false
    while (maxOf(opt.outWidth, opt.outHeight) / opt.inSampleSize > size * 2) opt.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes,0,bytes.size,opt)
}

/** Every host call belongs to one revision, including callbacks from a suspended script. */
internal class ScriptHost(private val app: Context) {
    val store = PackageStore(app)
    val icons = PluginIcons(store)
    val engine by lazy { ScriptEngine(app) }
    private val catalogDelegate = lazy { CatalogTransport(app) }
    private val catalog by catalogDelegate
    private val artwork = CatalogArtwork()
    fun clearCatalog() {
        artwork.clear()
        if (catalogDelegate.isInitialized()) catalog.clear()
    }
    fun trimMemory() {
        clearCatalog()
        icons.clear()
    }
    private val InstalledPlugin.usesCatalog get() = signed && manifest.id == "ai-library" && manifest.bundledUi
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val media = File(app.cacheDir, "script-audio")
    init {
        scope.launch {
            store.installed.collect { entries ->
                val old = ScriptRegistry.packages.value.firstOrNull { it.manifest.id == "ai-library" }
                val next = entries.firstOrNull { it.manifest.id == "ai-library" }
                if (old != null && (old.digest != next?.digest || old.permissions != next.permissions || !next.readyToRun))
                    clearCatalog()
                ScriptRegistry.packages.value = entries
                val component = android.content.ComponentName(app, app.packageName + ".ShareBilibili")
                val manager = app.packageManager
                val state = if (has("bilibili","network")) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                runCatching {
                    if (manager.getComponentEnabledSetting(component) != state)
                        manager.setComponentEnabledSetting(component, state, android.content.pm.PackageManager.DONT_KILL_APP)
                }
            }
        }
        scope.launch { media.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86400000L }?.forEach { it.delete() } }
    }
    fun has(id: String, permission: String) = store.installed.value.any {
        it.readyToRun && it.manifest.id == id && permission in it.permissions
    }
    fun provider(id: String) = entry(id)?.takeIf { "stream" in it.manifest.capabilities }?.let { ScriptSource(id, this) }
    private fun entry(id: String) = store.installed.value.firstOrNull { it.manifest.id == id && it.readyToRun }
    fun allowedMedia(audio: PluginAudio, grant: String, url: HttpUrl? = null) =
        store.mediaAllowed(audio, grant, url)
    fun mediaClient(audio: PluginAudio, grant: String): OkHttpClient {
        val signed = entry(audio.providerId)?.let { it.signed && it.digest == audio.revision } == true
        val scoped = signed && audio.urls.isNotEmpty() && audio.urls.all { publisherMedia(audio.providerId, it) }
        val base = if (scoped) catalog.mediaClient(audio.providerId) else safeNetworkClient()
        return biliMediaClient(base) { url ->
            (!scoped || publisherMedia(audio.providerId, url)) && allowedMedia(audio, grant, url)
        }
    }
    suspend fun image(p: InstalledPlugin, url: String): ByteArray {
        check(store.allowed(p.manifest.id,p.digest,"network"))
        if (p.usesCatalog) {
            val target = pluginNetworkUrl(url, p.manifest.domains)
            val valid = { store.allowed(p.manifest.id, p.digest, "network") }
            return withContext(Dispatchers.IO) {
                artwork.load(p.digest, target, valid, { bytes ->
                    decodeIcon(bytes, 128)?.let { it.recycle(); true } ?: false
                }) { candidate -> catalog.image(candidate, p.manifest.domains, valid) }
            }
        }
        return request(p, buildJsonObject { put("url",url) }, true).second
    }

    private suspend fun request(p: InstalledPlugin, input: JsonObject, image: Boolean = false): Pair<JsonObject,ByteArray> {
        var target = pluginNetworkUrl(input.str("url"), p.manifest.domains)
        val post = input.str("method").uppercase().ifEmpty { "GET" }
        require(post in setOf("GET","POST","HEAD"))
        val payload = if (input.str("bodyBase64").isNotEmpty()) Base64.getDecoder().decode(input.str("bodyBase64"))
            else input.str("body").toByteArray()
        require(payload.size <= 2097152)
        val client = safeNetworkClient()
        val lookup = sourceLookup(p.manifest.id, p.signed, post, target)
        repeat(5) {
            check(store.allowed(p.manifest.id,p.digest,"network"))
            val builder = Request.Builder().url(target).header("User-Agent","Semplice/1.0 (Android; https://github.com/hair-0/Semplice)")
            (input["headers"] as? JsonObject)?.forEach { (name, value) ->
                if (name.lowercase() in setOf("user-agent","referer","accept","accept-language","origin","content-type","range","x-youtube-client-name","x-youtube-client-version"))
                    builder.header(name,value.jsonPrimitive.content.take(2048))
            }
            val call = builder.method(post, if (post == "POST") payload.toRequestBody() else null).build()
            if (lookup) {
                val reply = catalog.lookup(p.manifest.id, p.signed, call, p.manifest.domains) {
                    store.allowed(p.manifest.id, p.digest, "network")
                }
                if (image) require(reply.first.num("status") == 200L && reply.second.isNotEmpty())
                return reply
            }
            val result = client.consume(call) { response ->
                val bytes = response.body.byteStream().bounded(8 * 1024 * 1024)
                if (image) require(response.isSuccessful || response.isRedirect)
                buildJsonObject {
                    put("status",response.code)
                    putJsonObject("headers") {
                        for (key in listOf("Content-Type","Retry-After","Location","Content-Length","Content-Range"))
                            response.header(key)?.let { put(key.lowercase(), it) }
                    }
                } to bytes
            }
            if (result.first.num("status") !in listOf(301L,302L,303L,307L,308L) || post != "GET") return result
            val location = result.first.getValue("headers").jsonObject.str("location")
            target = pluginNetworkUrl(requireNotNull(target.resolve(location)).toString(), p.manifest.domains)
        }
        error("redirect")
    }

    suspend fun invoke(id: String, method: String, input: JsonObject, audio: File? = null, digest: String? = null,
        callback: ScriptCallback? = null): JsonElement = withContext(Dispatchers.IO) {
        store.awaitReady()
        val p = entry(id) ?: throw PluginFailure(PluginIssue.DISABLED)
        check(digest == null || p.digest == digest)
        if (method == "process") check(p.availableToBatch)
        if (p.signed && id in setOf("youtube", "bilibili") && method == "search" && "network" !in p.permissions)
            throw MissingPluginAccess("network")
        val job = currentCoroutineContext().job
        val watcher = launch {
            store.installed.first { entries -> entries.none { it.readyToRun && it.manifest.id == id &&
                it.digest == p.digest && it.permissions == p.permissions } }
            job.cancel(CancellationException("Plugin changed"))
        }
        val calls = AtomicInteger()
        var lastProgress = 0L
        val progressive = p.usesCatalog && method == "catalog" && input.str("progressive") == "true"
        var pending: Channel<JsonObject>? = null
        var searchJob: Job? = null
        var remaining = 0
        try {
            val code = store.source(id,p.digest)
            val params = if (p.signed && p.manifest.bundledUi || "statistics" in p.manifest.permissions ||
                "library" in p.permissions || "lyrics" in p.permissions)
                JsonObject(input + ("features" to buildJsonObject {
                if (p.signed && id in setOf("batch-workspace", "ai-library")) {
                    put("defaultTagWrite", app.sempliceGraph.settings.settings.first().writeFileTags)
                }
                put("health", p.signed && id == "library-health")
                put("tasks", p.signed && id == "batch-workspace")
                put("filterMissing", "library" in p.permissions)
                put("editPreviews", "library" in p.permissions)
                put("lyricRows", "lyrics" in p.permissions && "library" in p.permissions)
                put("lyricReceipts", "lyrics" in p.permissions)
                put("catalog", p.usesCatalog)
                put("progressive", progressive)
                if (p.usesCatalog && method in setOf("catalog", "process", "compare", "recommend")) {
                    catalogVariants(input).forEach { (key, value) -> put(key, value) }
                }
                put("statsSummary", "statistics" in p.manifest.permissions)
                put("statsPeriods", "statistics" in p.manifest.permissions)
                put("reports", p.signed && id in setOf("listening-statistics", "ai-statistics"))
            })) else input
            val result = engine.invoke(code,method,params.toString()) { name, json ->
                check(calls.incrementAndGet() <= 4096)
                val arg = parseScriptJson(json) as? JsonObject ?: buildJsonObject {}
                if (name == "library.playlist") error("REMOVED_FEATURE")
                val permission = when (name) {
                    "ui.open", "downloads.append" -> "network"
                    "ui.message" -> null
                    else -> name.substringBefore('.')
                }
                if (permission != null && permission !in p.permissions) throw MissingPluginAccess(permission)
                check(store.allowed(id,p.digest,permission))
                val out: JsonElement = when (name) {
                    "storage.get" -> store.readValue(id,arg.str("key"),p.digest)?.let(::parseScriptJson) ?: JsonNull
                    "storage.set" -> {
                        store.writeValue(id,arg.str("key"),arg["value"]?.takeUnless { it == JsonNull }?.toString(),p.digest)
                        JsonPrimitive(true)
                    }
                    "network.wait" -> { delay(arg.num("ms").coerceIn(0,5000)); JsonNull }
                    "network.catalogNext" -> {
                        require(progressive)
                        if (arg.containsKey("urls")) {
                            require(remaining == 0)
                            val channel = Channel<JsonObject>(3)
                            pending = channel
                            remaining = arg.array("urls").size.also { require(it in 1..3) }
                            searchJob = launch {
                                try { catalog.progressive(arg, p.manifest.domains, channel) {
                                    store.allowed(id, p.digest, "network")
                                } } catch (e: Exception) {
                                    channel.close(e)
                                } finally { channel.close() }
                            }
                        }
                        require(remaining > 0)
                        remaining--
                        checkNotNull(pending).receive()
                    }
                    "network.catalog" -> {
                        require(p.usesCatalog)
                        catalog.search(arg, p.manifest.domains) { store.allowed(id, p.digest, "network") }
                    }
                    "network.request" -> {
                        val (info, bytes) = request(p,arg)
                        val body = if (arg.str("base64") == "true") Base64.getEncoder().encodeToString(bytes) else bytes.decodeToString()
                        JsonObject(info + ("body" to JsonPrimitive(body)))
                    }
                    "downloads.append" -> {
                        check(method == "resolveAudio" && audio != null)
                        val data = Base64.getDecoder().decode(arg.str("base64"))
                        check(audio.length() + data.size <= 512L * 1024 * 1024) { "FILE_LIMIT" }
                        audio.appendBytes(data)
                        val report = currentCoroutineContext()[AudioTransferProgress]
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (report != null && now - lastProgress >= 250L) {
                            report.update(audio.length(), arg.num("total").takeIf { it in audio.length()..536870912L } ?: -1)
                            lastProgress = now
                        }
                        JsonPrimitive(data.size)
                    }
                    "events.plugins" -> JsonArray(store.installed.value.filter {
                        if (id == "batch-workspace") it.availableToBatch else it.readyToRun
                    }.map { JsonPrimitive(it.manifest.id) })
                    "ui.open" -> {
                        val url = pluginNetworkUrl(arg.str("url"), p.manifest.domains)
                        checkNotNull(callback)(name,buildJsonObject { put("url",url.toString()) })
                    }
                    else -> checkNotNull(callback)(name,arg)
                }
                check(store.allowed(id,p.digest,permission))
                out.toString()
            }
            check(store.allowed(id,p.digest))
            if (p.lastError != null) store.error(id,p.digest,null)
            legacySearchResponse(id, p.manifest.version, p.signed, method, input, parseScriptJson(result))
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            store.error(id,p.digest, if (e is java.io.IOException) "NETWORK" else "EXECUTION")
            throw e
        } finally { searchJob?.cancel(); pending?.cancel(); watcher.cancel() }
    }

    suspend fun resolve(item: PluginTrackId): PluginAudio {
        store.awaitReady()
        val p = entry(item.providerId) ?: throw PluginFailure(PluginIssue.DISABLED)
        if (!store.allowed(item.providerId, p.digest, "network") || "stream" !in p.manifest.capabilities)
            throw PluginFailure(PluginIssue.DISABLED)
        val tmp = withContext(Dispatchers.IO) { media.mkdirs(); File.createTempFile("audio-", ".part",media) }
        try {
            val result = invoke(item.providerId,"resolveAudio",buildJsonObject {
                put("sourceId",item.sourceId); put("trackId",item.trackId)
            },tmp,p.digest).jsonObject
            val referer = result.str("referer").takeIf(String::isNotBlank)?.let {
                require(it.length <= 2048)
                pluginNetworkUrl(it, p.manifest.domains).newBuilder().fragment(null).build().toString()
            }.orEmpty()
            currentCoroutineContext().ensureActive()
            if (!store.allowed(item.providerId, p.digest, "network")) throw PluginFailure(PluginIssue.DISABLED)
            if (result.str("buffered") == "true" && tmp.length() > 0) {
                val completed = File(media,tmp.nameWithoutExtension + "." + bufferedMediaExtension(tmp))
                check(tmp.renameTo(completed))
                return PluginAudio(emptyList(), referer, completed, item.providerId, p.digest)
            }
            val urls = mediaCandidates(result.array("urls"), p.manifest.domains)
            if (urls.isEmpty()) throw PluginFailure(PluginIssue.PROTOCOL)
            return PluginAudio(urls, referer, providerId = item.providerId, revision = p.digest)
        } catch(e: CancellationException) { throw e }
        catch(e: PluginFailure) { throw e }
        catch(e: Exception) { throw PluginFailure(mediaFailure(e)) }
        finally { tmp.delete() }
    }
}
