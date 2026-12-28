package app.semplice.player.script

import kotlinx.serialization.json.*

/** Only adapt error pages emitted by the original signed providers. A failure in
 * these versions may otherwise expose a raw exception and an unbounded old cache. */
internal fun legacySearchResponse(
    id: String, version: String, signed: Boolean, method: String, input: JsonObject, response: JsonElement,
): JsonElement {
    if (method != "search" || !signed || id !in setOf("bilibili", "youtube") ||
        version !in setOf("1.0.0", "1.0.1") || response !is JsonObject) return response
    val message = response.str("message")
    if (message.isBlank() || message in setOf("没有结果", "No results") ||
        response.array("actions").none { (it as? JsonObject)?.str("method") == "open" }) return response
    val data = input["data"] as? JsonObject
    val query = data?.str("query").orEmpty().ifBlank { input.str("query") }
        .trim().take(250).dropLastWhile(Char::isHighSurrogate)
    if (query.isBlank() || "://" in query || response.str("title") != query) return response
    val page = data?.num("page")?.takeIf { it in 2L..100L } ?: 1L
    val token = data?.str("token").orEmpty()
    val client = data?.str("version").orEmpty()
    val en = input.str("lang") == "en"
    val blocked = listOf("RESTRICTED", "VERIFY", "LIMIT", "验证", "Verification").any { it in message }
    return buildJsonObject {
        put("title", query)
        put("query", if (en) "Search" else "搜索")
        put("queryValue", query)
        put("message", when {
            blocked && en -> "The source restricted this request. Try again later."
            blocked -> "来源网站要求验证或暂时限制了请求，请稍后再试。"
            en -> "Search failed. Check your connection or update the plugin, then retry."
            else -> "搜索失败，请检查网络或更新插件后重试。"
        })
        putJsonArray("rows") {}
        putJsonArray("actions") {
            addJsonObject {
                put("title", if (en) "Retry" else "重试")
                put("method", "search")
                putJsonObject("data") {
                    put("query", query)
                    if (page > 1 && id == "bilibili") put("page", page)
                    if (page > 1 && id == "youtube" && token.length in 1..32767 && client.length in 1..100) {
                        put("page", page)
                        put("token", token)
                        put("version", client)
                    }
                }
            }
        }
    }
}
