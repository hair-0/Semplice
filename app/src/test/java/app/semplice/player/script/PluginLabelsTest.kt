package app.semplice.player.script

import app.semplice.player.ai.AiFailure
import app.semplice.player.ai.AiIssue
import app.semplice.player.design.Labels
import org.junit.Assert.*
import org.junit.Test

class PluginLabelsTest {
    @Test fun knownCodesAreActionableAndUnknownDetailsStayPrivate() {
        for (zh in listOf(true, false)) {
            val labels = Labels(zh)
            val fallback = labels.error(Exception("https://example.invalid/?secret"))
            assertFalse(fallback.contains("secret"))
            for (code in listOf("NO_LYRICS", "LINE_MISMATCH", "TIMING_MISMATCH", "NO_MATCH", "TASK_CHANGED", "INVALID_LANGUAGE")) {
                val text = labels.error(IllegalStateException("Error: $code"))
                assertNotEquals(fallback, text)
                assertEquals(text, labels.error(IllegalStateException(code)))
                assertEquals(fallback, labels.error(IllegalStateException("$code content://file/private")))
            }
            assertEquals(AiIssue.entries.size - 1, AiIssue.entries.map { labels.error(AiFailure(it)) }.toSet().size)
            assertTrue(labels.error(MissingPluginAccess("lyrics")).contains(labels.grant("lyrics")))
        }
    }
}
