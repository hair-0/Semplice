package app.semplice.player.script

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Base64
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import com.dokar.quickjs.quickJs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean

/** Single-use isolated service. No app graph, storage, WebView or network in this process. */
class EngineService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean()

    override fun onBind(intent: Intent): IBinder {
        check(Process.isIsolated())
        return object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
                data.enforceInterface(ENGINE_DESCRIPTOR)
                if (!started.compareAndSet(false, true)) return false
                val socket = data.readFileDescriptor() ?: return false
                scope.launch { socket.use { execute(it) } }
                return true
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun execute(socket: ParcelFileDescriptor) {
        val channel = EngineChannel(socket)
        try {
            val method = channel.read(64)
            val source = channel.read(ENGINE_SOURCE)
            val input = channel.read(ENGINE_DATA)
            val lock = Mutex()
            var calls = 0
            val result = withTimeout(600_000L) {
                quickJs(Dispatchers.IO) {
                    memoryLimit = 96L * 1024 * 1024
                    maxStackSize = 256 * 1024L
                    // Registration cannot wait on the host and gets a short absolute deadline.
                    evaluationTimeoutMillis = 3_000
                    installCodecs()
                    asyncFunction("__request") { args: Array<Any?> ->
                        lock.withLock {
                            check(method.isNotEmpty() && ++calls <= ENGINE_MAX_CALLS)
                            val name = args[0] as String
                            require(name.matches(engineOperation))
                            channel.kind(ENGINE_CALL)
                            channel.write(name, 160)
                            channel.write(args[1] as String, ENGINE_BRIDGE)
                            channel.flush()
                            if (channel.kind() != ENGINE_RESULT) throw IllegalStateException("Host call failed")
                            channel.read(ENGINE_BRIDGE)
                        }
                    }
                    function("__input") { _: Array<Any?> -> input }
                    function("__method") { _: Array<Any?> -> method }
                    evaluate<Unit>(BOOTSTRAP, "sdk.js")
                    evaluate<Unit>("(function(){'use strict';\n" + source + "\n})(); void 0", "plugin.js")
                    if (method.isEmpty()) evaluate<String>("await __dispatch()", "dispatch.js")
                    else dispatch()
                }
            }
            require(result.length <= ENGINE_DATA && result.encodeToByteArray().size <= ENGINE_DATA)
            channel.kind(ENGINE_RESULT)
            channel.write(result, ENGINE_DATA)
            channel.flush()
        } catch (failure: Exception) {
            val message = when (failure) {
                is QuickJsInterruptedException -> "Plugin execution timed out"
                is QuickJsException -> failure.message?.lineSequence()?.firstOrNull()?.take(380)
                    ?: "Plugin execution failed"
                else -> "Plugin process failed or exceeded its limits"
            }
            runCatching {
                channel.kind(ENGINE_FAILURE)
                channel.write(message, 2048)
                channel.flush()
            }
        }
    }
}

// QuickJS's native deadline also elapses during long RPCs. Measure CPU in the
// dedicated process so a confirmation dialog or a slow network doesn't consume it.
private suspend fun QuickJs.dispatch(): String = coroutineScope {
    evaluationTimeoutMillis = 0
    val start = Process.getElapsedCpuTime()
    val guard = launch(Dispatchers.Default) {
        while (isActive) {
            delay(250)
            if (Process.getElapsedCpuTime() - start >= 15_000) {
                interruptEvaluation()
                break
            }
        }
    }
    try {
        evaluate<String>("await __dispatch()", "dispatch.js")
    } finally {
        guard.cancel()
    }
}

private fun QuickJs.installCodecs() {
    function<String, ByteArray>("__utf8") { it.encodeToByteArray() }
    function<ByteArray, String>("__text") { it.decodeToString() }
    function<String, String>("__btoa") {
        require(it.all { c -> c.code < 256 })
        Base64.encodeToString(it.toByteArray(Charsets.ISO_8859_1), Base64.NO_WRAP)
    }
    function<String, String>("__atob") {
        require(it.matches(Regex("[A-Za-z0-9+/=\\s]*")))
        Base64.decode(it, Base64.DEFAULT).toString(Charsets.ISO_8859_1)
    }
}

private const val BOOTSTRAP = """
(() => {
  'use strict';
  const call = __request, method = __method(), input = __input, utf8 = __utf8, text = __text;
  const parse = JSON.parse, stringify = JSON.stringify;
  // The package itself is compiled by QuickJS. Content from the network is data only.
  for (const fn of [function(){}, async function(){}, function*(){}, async function*(){}]) {
    Object.defineProperty(Object.getPrototypeOf(fn), 'constructor', {
      value: undefined, writable: false, configurable: false
    });
  }
  Reflect.deleteProperty(globalThis, 'eval');
  Reflect.deleteProperty(globalThis, 'Function');
  let plugin = null, active = false;
  globalThis.definePlugin = value => {
    if (plugin || !value || typeof value !== 'object' ||
        !Object.keys(value).some(k => typeof value[k] === 'function')) {
      throw new TypeError('Expected one plugin object with callable methods');
    }
    plugin = value;
  };
  globalThis.__dispatch = async () => {
    if (!plugin) throw Error('Missing definePlugin');
    if (!method) return 'null';
    if (!Object.prototype.hasOwnProperty.call(plugin, method) ||
        typeof plugin[method] !== 'function') throw Error('Unsupported plugin method');
    active = true;
    const result = await plugin[method](parse(input()));
    return stringify(result === undefined ? null : result);
  };
  globalThis.semplice = new Proxy(Object.create(null), {
    get(_, group) {
      return new Proxy(Object.create(null), {
        get(_, operation) {
          return async (arg = {}) => {
            if (!active) throw Error('Host unavailable during registration');
            return parse(await call(group + '.' + operation, stringify(arg)));
          };
        }
      });
    }
  });
  globalThis.btoa = __btoa;
  globalThis.atob = __atob;
  globalThis.TextEncoder = class {
    get encoding() { return 'utf-8' }
    encode(s = '') { return new Uint8Array(utf8(String(s))) }
  };
  globalThis.TextDecoder = class {
    constructor(label = 'utf-8') {
      if (!/^utf-?8$/i.test(label)) throw RangeError('Expected UTF-8');
    }
    get encoding() { return 'utf-8' }
    decode(bytes = new Uint8Array()) {
      const view = ArrayBuffer.isView(bytes)
          ? new Int8Array(bytes.buffer, bytes.byteOffset, bytes.byteLength) : new Int8Array(bytes);
      // The native bridge consumes the backing ArrayBuffer. A field inside a
      // larger binary packet must not include its neighbouring bytes.
      if (!view.byteLength) return "";
      return text(view.byteOffset === 0 && view.byteLength === view.buffer.byteLength ? view : view.slice());
    }
  };
  for (const key of ['__request', '__input', '__method', '__utf8', '__text', '__atob', '__btoa']) {
    Reflect.deleteProperty(globalThis, key);
  }
})();
"""
