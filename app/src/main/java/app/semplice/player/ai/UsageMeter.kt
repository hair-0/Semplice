package app.semplice.player.ai

import android.content.Context
import android.widget.Toast
import app.semplice.player.R
import app.semplice.player.data.AiUsage
import app.semplice.player.sempliceGraph
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import app.semplice.player.BuildConfig
import app.semplice.player.data.DiscoverModule
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable internal data class AiRate(
    val input: Double? = null, val output: Double? = null, val audioMinute: Double? = null
) {
    fun valid() = listOfNotNull(input, output, audioMinute).all { it.isFinite() && it in 0.0..1e9 }
}

@Serializable internal data class AiPreferences(
    val enabled: Boolean = true,
    val budget: Double = 0.0,
    val rates: Map<String, AiRate> = emptyMap(),
    val assignments: Map<String, AiVendor> = emptyMap(),
    val days: Int = 30,
    val limitMiB: Int = 128
) {
    fun currentTasks() = copy(assignments = assignments.currentTaskSettings())

    fun validate() {
        require(budget.isFinite() && budget in 0.0..1e9 && days in 1..365 && limitMiB in 8..1024)
        require(rates.size <= 500 && rates.all { (k, v) -> k.length in 1..300 && v.valid() })
        require(assignments.keys.all { name -> PromptKind.entries.any { it.name == name } })
    }
}

internal data class Consumption(val input: Long?, val output: Long?, val cached: Long?) {
    fun estimate(rate: AiRate?, audioMs: Long): Double? {
        if (rate == null) return null
        if (audioMs > 0 && rate.audioMinute != null) return audioMs / 60000.0 * rate.audioMinute
        if (input == null || output == null || rate.input == null || rate.output == null) return null
        return (input * rate.input + output * rate.output) / 1_000_000.0
    }
}

internal fun parseConsumption(response: JsonObject?): Consumption {
    val usage = response?.get("usage").objectValue()
    fun amount(value: JsonElement?) = (value as? JsonPrimitive)?.longOrNull?.takeIf { it in 0..1_000_000_000 }
    val cached = amount(usage?.get("cache_read_input_tokens"))
    val extra = amount(usage?.get("cache_creation_input_tokens"))
    val input = amount(usage?.get("prompt_tokens")) ?: amount(usage?.get("input_tokens"))?.let {
        it + (cached ?: 0L) + (extra ?: 0L)
    }
    return Consumption(input, amount(usage?.get("completion_tokens")) ?: amount(usage?.get("output_tokens")),
        cached ?: amount(usage?.get("prompt_tokens_details").objectValue()?.get("cached_tokens"))
        ?: amount(usage?.get("input_tokens_details").objectValue()?.get("cached_tokens")))
}

internal fun LocalDate.startMs() = atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
internal fun priceKey(vendor: String, model: String) = "$vendor / $model"

internal class UsageMeter(private val app: Context) {
    private val prefs = app.getSharedPreferences("ai-accounting", Context.MODE_PRIVATE)
    private val mutable = kotlinx.coroutines.flow.MutableStateFlow(runCatching {
        val saved = Json.decodeFromString<AiPreferences>(prefs.getString("value", null).orEmpty())
        saved.currentTasks().also {
            it.validate()
            if (it != saved) prefs.edit().putString("value", Json.encodeToString(it)).apply()
        }
    }.getOrDefault(AiPreferences()))
    val options: kotlinx.coroutines.flow.StateFlow<AiPreferences> get() = mutable
    private val db get() = app.sempliceGraph.db.aiRecords()
    @Synchronized fun update(edit: (AiPreferences) -> AiPreferences) {
        val next = edit(mutable.value)
        next.validate()
        prefs.edit().putString("value", Json.encodeToString(next)).apply()
        mutable.value = next
    }

    suspend fun <T> measure(task: String, profile: AiProfile, audioMs: Long = 0,
        block: suspend (capture: (JsonObject?) -> Unit) -> T): T {
        val configuration = options.value
        if (!configuration.enabled) return block {}
        val start = System.nanoTime()
        var response: Consumption? = null
        var failure: String? = null
        try {
            return block { response = parseConsumption(it) }
        } catch (cause: Exception) {
            failure = when (cause) {
                is AiFailure -> cause.issue.name
                is CancellationException -> "CANCELLED"
                is java.io.IOException -> "NETWORK"
                else -> "PROTOCOL"
            }
            throw cause
        } finally {
            val elapsed = (System.nanoTime() - start) / 1_000_000
            val vendor = profile.speech?.title ?: profile.vendor.label
            val rate = configuration.rates[priceKey(vendor, profile.model)]
            val estimate = if (failure == null) response?.estimate(rate, audioMs) else null
            val event = AiUsage(UUID.randomUUID().toString(), System.currentTimeMillis(), task,
                vendor, profile.model, elapsed, failure, response?.input, response?.output,
                response?.cached, audioMs, estimate)
            // A logging failure must never turn a successful paid call into an automatic retry.
            withContext(Dispatchers.IO + NonCancellable) {
                if (options.value.enabled && app.sempliceGraph.scripts.has("ai-statistics", "statistics")) try {

                    db.log(event)
                    if (estimate != null && configuration.budget > 0) remind(configuration.budget)
                } catch (_: Exception) { /* Statistics are best effort. */ }
            }
        }
    }
    private suspend fun remind(budget: Double) {
        val start = LocalDate.now().withDayOfMonth(1).startMs()
        if (prefs.getLong("warned", 0) == start || db.cost(start) < budget) return
        synchronized(this) {
            if (prefs.getLong("warned", 0) == start) return
            prefs.edit().putLong("warned", start).apply()
        }
        withContext(Dispatchers.Main) { Toast.makeText(app, R.string.epsilon_budget_reached, Toast.LENGTH_LONG).show() }
    }
}

internal suspend fun <T> UsageMeter?.track(task: String, profile: AiProfile, durationMs: Long = 0,
    block: suspend ((JsonObject?) -> Unit) -> T): T =
    if (this == null) block {} else measure(task, profile, durationMs, block)
