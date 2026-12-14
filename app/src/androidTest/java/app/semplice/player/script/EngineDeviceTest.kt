package app.semplice.player.script

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EngineDeviceTest {
    private val engine = ScriptEngine(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test fun isolationCodecAndLargeRpc() = runBlocking {
        val source = """
            definePlugin({async run(input) {
              if (typeof eval !== 'undefined' || typeof Function !== 'undefined' || (()=>{}).constructor) {
                throw Error('Dynamic script evaluation available');
              }
              const out = new TextDecoder().decode(new TextEncoder().encode(input.title));
              const binary = btoa(atob("AP8="));
              const result = await semplice.network.request({url: "https://example.invalid"});
              return [out, binary, result.length, typeof java, typeof require, typeof fetch];
            }});
        """.trimIndent()
        engine.validate(source)
        val size = 2_200_000
        val result = engine.invoke(source, "run", """{"title":"夜曲 🎶"}""") { name, args ->
            assertEquals("network.request", name)
            assertEquals("""{"url":"https://example.invalid"}""", args)
            "\"" + "a".repeat(size) + "\""
        }
        assertEquals("""["夜曲 🎶","AP8=",2200000,"undefined","undefined","undefined"]""", result)
    }

    @Test fun invalidScriptsAndUnboundedLoopsDoNotBreakTheNextInvocation() = runBlocking {
        for (source in listOf("definePlugin({})", "while (true) {}", "const invalid = ,")) {
            val failure = runCatching { engine.validate(source) }.exceptionOrNull()
            assertTrue(failure.toString(), failure is IllegalStateException)
        }
        val code = "definePlugin({ main() { return 'ok' } })"
        assertEquals("\"ok\"", engine.invoke(code, "main", "null") { _, _ -> error("Unexpected host call") })
    }

    @Test fun cancellationDuringHostCallCleansUpTheProcess() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val job = launch {
            engine.invoke("definePlugin({main(){return semplice.ui.ask()}})", "main", "null") { _, _ ->
                started.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(50_000) { started.await() }
        withTimeout(10_000) { job.cancelAndJoin() }
        engine.validate("definePlugin({main(){return true}})")
    }
}
