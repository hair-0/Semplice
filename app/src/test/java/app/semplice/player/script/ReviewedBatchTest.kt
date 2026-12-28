package app.semplice.player.script

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ReviewedBatchTest {
    @Test fun systemWriteRequestCannotOutgrowTheSelectionOrTheChosenDestinations() {
        val job = buildJsonObject {
            putJsonArray("ids") { add("one"); add("two") }
            putJsonArray("tasks") { add("cover"); add("metadata") }
            put("writeBack", true)
            put("sidecar", false)
        }
        val input = buildJsonObject {
            put("data", job)
            putJsonArray("selected") { add("two"); add("one") }
        }
        assertEquals(listOf("one", "two"), reviewedBatch(input, job))
        for ((key, value) in listOf(
            "ids" to buildJsonArray { add("one"); add("other") },
            "ids" to buildJsonArray { add("one"); add("one") },
            "tasks" to buildJsonArray { add("metadata") },
            "writeBack" to JsonPrimitive(false), "sidecar" to JsonPrimitive(true)
        )) {
            assertThrows(IllegalArgumentException::class.java) { reviewedBatch(input, JsonObject(job + (key to value))) }
        }
        val different = JsonObject(input + ("selected" to buildJsonArray { add("one") }))
        assertThrows(IllegalArgumentException::class.java) { reviewedBatch(different, job) }
    }
}
