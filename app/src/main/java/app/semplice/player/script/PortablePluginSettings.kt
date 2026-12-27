package app.semplice.player.script

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Only typed, non-executable UI choices. Raw storage, prompts, jobs and grants stay on this device. */
@Serializable
internal data class PortablePluginSettings(
    val id: String,
    val digest: String,
    val pinned: Boolean,
    val preferences: Map<String, String> = emptyMap(),
)

private val modes = setOf("metadata", "cover", "search", "format", "transcribe", "align", "language")
private val digestPattern = Regex("[0-9a-f]{64}")

private fun portableValue(id: String, key: String, raw: String): String? {
    if (raw.length > 512) return null
    val value = try { Json.parseToJsonElement(raw) } catch (_: Exception) { return null }
    fun JsonElement.task(accepted: Set<String>): Boolean =
        this is JsonPrimitive && isString && content in accepted
    fun validList(accepted: Set<String>): Boolean = value is JsonArray && value.size <= accepted.size &&
        value.distinct().size == value.size && value.all { it.task(accepted) }
    val valid = when (id to key) {
        "ai-library" to "mode" -> value.task(modes)
        "ai-library" to "order" -> validList(modes) && (value as JsonArray).size == modes.size
        "batch-workspace" to "recipe" -> validList(modes + "online-lyrics")
        "listening-statistics" to "covers" -> value is JsonPrimitive && !value.isString && value.booleanOrNull != null
        else -> false
    }
    return if (valid) value.toString() else null
}

internal fun portableValues(id: String, values: Map<String, String>): Map<String, String> = buildMap {
    for (key in listOf("mode", "order", "recipe", "covers")) {
        val value = values[key] ?: continue
        portableValue(id, key, value)?.let { put(key, it) }
    }
}

internal fun validatePluginSettings(entries: List<PortablePluginSettings>) {
    require(entries.size <= BUNDLED_PLUGIN_IDS.size && entries.distinctBy { it.id }.size == entries.size)
    for (entry in entries) {
        require(entry.id in BUNDLED_PLUGIN_IDS && digestPattern.matches(entry.digest))
        require(entry.preferences == portableValues(entry.id, entry.preferences))
    }
}
