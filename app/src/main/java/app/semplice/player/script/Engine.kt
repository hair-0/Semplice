package app.semplice.player.script

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

private const val MIB = 1024 * 1024
internal const val ENGINE_SOURCE = 4 * MIB
internal const val ENGINE_DATA = 2 * MIB
internal const val ENGINE_BRIDGE = 12 * MIB
internal const val ENGINE_CALL = 1
internal const val ENGINE_RESULT = 2
internal const val ENGINE_FAILURE = 3
internal const val ENGINE_MAX_CALLS = 4096
internal const val ENGINE_DESCRIPTOR = "app.semplice.player.script.Engine"
internal val engineOperation = Regex("[a-zA-Z][a-zA-Z0-9_]{0,63}\\.[a-zA-Z][a-zA-Z0-9_]{0,63}")

/** Only the channel descriptor crosses Binder. Lengths are byte counts, including for UTF-8 data. */
internal class EngineChannel(private val socket: ParcelFileDescriptor) {
    private val input = DataInputStream(BufferedInputStream(FileInputStream(socket.fileDescriptor)))
    private val output = DataOutputStream(BufferedOutputStream(FileOutputStream(socket.fileDescriptor)))

    fun write(text: String, limit: Int) {
        require(text.length <= limit) { "Plugin payload too large" }
        val bytes = text.encodeToByteArray()
        require(bytes.size <= limit) { "Plugin payload too large" }
        output.writeInt(bytes.size)
        output.write(bytes)
    }

    fun read(limit: Int): String {
        val length = input.readInt()
        if (length !in 0..limit) throw IOException("Invalid plugin payload size")
        return ByteArray(length).also { input.readFully(it) }.decodeToString(throwOnInvalidSequence = true)
    }

    fun kind() = input.readInt()
    fun kind(code: Int) = output.writeInt(code)
    fun flush() = output.flush()

    // Cancellation of a coroutine alone cannot interrupt an OS-level socket read.
    suspend fun <T> exchange(block: EngineChannel.() -> T): T = withTimeoutOrNull(45_000L) {
        val guard = Job(currentCoroutineContext()[Job])
        guard.invokeOnCompletion { failure ->
            if (failure != null) runCatching { Os.shutdown(socket.fileDescriptor, OsConstants.SHUT_RDWR) }
        }
        try {
            block()
        } finally {
            guard.complete()
        }
    } ?: throw IOException("Plugin channel timed out")
}

/**
 * Each call gets a fresh isolated UID. The player never loads the engine's JNI library
 * and never shares a Kotlin object, file path or database connection with JavaScript.
 */
internal class ScriptEngine(context: Context) {
    private val app = context.applicationContext

    suspend fun validate(source: String) {
        run(source, "", "null") { _, _ -> error("Plugin validation cannot call the player") }
    }

    suspend fun invoke(source: String, method: String, input: String,
        bridge: suspend (String, String) -> String): String {
        require(method.matches(Regex("[a-zA-Z_][a-zA-Z0-9_]{0,63}")))
        return run(source, method, input, bridge)
    }

    private suspend fun run(source: String, method: String, input: String,
        bridge: suspend (String, String) -> String): String = slots.withPermit {
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(if (method.isEmpty()) 60_000L else 600_000L) {
                val ready = CompletableDeferred<IBinder>()
                val connection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, service: IBinder) {
                        ready.complete(service)
                    }
                    override fun onServiceDisconnected(name: ComponentName) { lost() }
                    override fun onBindingDied(name: ComponentName) { lost() }
                    override fun onNullBinding(name: ComponentName) { lost() }
                    private fun lost() { ready.completeExceptionally(IOException("Plugin process stopped")) }
                }
                val name = "js" + UUID.randomUUID().toString().replace("-", "")
                val bound = app.bindIsolatedService(Intent(app, EngineService::class.java),
                    Context.BIND_AUTO_CREATE, name, app.mainExecutor, connection)
                try {
                    if (!bound) throw IOException("Cannot start isolated plugin process")
                    val service = withTimeoutOrNull(35_000L) { ready.await() }
                        ?: throw IOException("Plugin process start timed out")
                    val sockets = ParcelFileDescriptor.createSocketPair()
                    sockets[0].use { local ->
                        sockets[1].use { remote ->
                            val parcel = Parcel.obtain()
                            try {
                                parcel.writeInterfaceToken(ENGINE_DESCRIPTOR)
                                parcel.writeFileDescriptor(remote.fileDescriptor)
                                if (!service.transact(IBinder.FIRST_CALL_TRANSACTION, parcel, null, IBinder.FLAG_ONEWAY))
                                    throw IOException("Cannot start plugin session")
                            } finally {
                                parcel.recycle()
                            }
                        }
                        request(EngineChannel(local), source, method, input, bridge)
                    }
                } finally {
                    app.unbindService(connection)
                }
            } ?: throw IOException("Plugin invocation timed out")
        }
    }

    private suspend fun request(channel: EngineChannel, source: String, method: String, input: String,
        bridge: suspend (String, String) -> String): String {
        channel.exchange {
            write(method, 64)
            write(source, ENGINE_SOURCE)
            write(input, ENGINE_DATA)
            flush()
        }
        var callbackFailure: Exception? = null
        var count = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            when (channel.exchange { kind() }) {
                ENGINE_RESULT -> return channel.exchange { read(ENGINE_DATA) }
                ENGINE_FAILURE -> {
                    val reason = channel.exchange { read(2048) }
                    // A script can handle a failed call and then throw its own, more specific
                    // aggregate error. Only propagate the host exception for an unhandled RPC.
                    if ("Host call failed" in reason) callbackFailure?.let { throw it }
                    throw IllegalStateException(reason)
                }
                ENGINE_CALL -> {
                    check(method.isNotEmpty() && ++count <= ENGINE_MAX_CALLS)
                    val api = channel.exchange { read(160) }
                    check(api.matches(engineOperation))
                    val args = channel.exchange { read(ENGINE_BRIDGE) }
                    val reply = try {
                        bridge(api, args).also { callbackFailure = null }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (failure: Exception) {
                        callbackFailure = failure
                        // Error strings can contain private paths, authorization tokens or URLs.
                        null
                    }
                    channel.exchange {
                        if (reply == null) kind(ENGINE_FAILURE) else {
                            kind(ENGINE_RESULT)
                            write(reply, ENGINE_BRIDGE)
                        }
                        flush()
                    }
                }
                else -> throw IOException("Invalid plugin response")
            }
        }
    }

    private companion object {
        val slots = Semaphore(4)
    }
}
