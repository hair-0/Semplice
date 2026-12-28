package app.semplice.player.script

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class LegacySearchTest {
    private val request = Json.parseToJsonElement("""{
        "lang":"zh","query":"old","data":{"query":"技术演示","page":3,"token":"abc","version":"1.0","extra":false}
    }""").jsonObject
    private val response = Json.parseToJsonElement("""{
        "title":"技术演示","message":"Error: RESTRICTED","actions":[{"method":"open"}],"rows":[{"title":"old"}]
    }""").jsonObject

    @Test fun failureDropsStaleCacheAndCanRetryTheSamePage() {
        for (id in listOf("bilibili", "youtube")) {
            val answer = legacySearchResponse(id, "1.0.1", true, "search", request, response).jsonObject
            assertEquals("技术演示", answer.str("queryValue"))
            assertTrue(answer.array("rows").isEmpty())
            val retry = answer.array("actions").single().jsonObject
            assertEquals("search", retry.str("method"))
            val data = retry.getValue("data").jsonObject
            assertEquals(3L, data.num("page"))
            assertEquals("技术演示", data.str("query"))
            assertEquals(id == "youtube", "token" in data)
            assertFalse("extra" in data)
        }
    }

    @Test fun keepsEmptyResultsSuccessNewerAndThirdPartyResponses() {
        val noResults = JsonObject(response + ("message" to JsonPrimitive("没有结果")))
        val success = JsonObject(response - "message")
        for (item in listOf(noResults, success)) {
            assertSame(item, legacySearchResponse("bilibili", "1.0.1", true, "search", request, item))
        }
        assertSame(response, legacySearchResponse("youtube", "1.0.2", true, "search", request, response))
        assertSame(response, legacySearchResponse("bilibili", "1.0.0", false, "search", request, response))
        assertSame(response, legacySearchResponse("other", "1.0.1", true, "search", request, response))
        assertSame(response, legacySearchResponse("youtube", "1.0.1", true, "detail", request, response))
    }
}
