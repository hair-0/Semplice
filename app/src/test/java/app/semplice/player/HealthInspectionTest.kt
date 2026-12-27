package app.semplice.player

import app.semplice.player.data.HealthRow
import app.semplice.player.library.healthMatchKey
import app.semplice.player.library.reusable
import org.junit.Assert.*
import org.junit.Test

class HealthInspectionTest {
    @Test fun missingOrPlaceholderArtistsNeverSuggestThatTwoTracksAreTheSameEdition() {
        for (missing in listOf("", "  ", "<unknown>", "Unknown artist", "未知艺人", "未知艺术家"))
            assertEquals("", healthMatchKey("Title", missing))
        assertEquals(healthMatchKey("Ｔｅｓｔ #1", "  Alice"), healthMatchKey("test1", "Alice"))
        assertNotEquals(healthMatchKey("Test", "A"), healthMatchKey("Test (Live)", "A"))
    }

    @Test fun cacheRetainsMissingMetadataAndRetriesUnavailableFiles() {
        val row = HealthRow("id", "stamp", "|metadata|lyrics|", "", "", 0, "", 9)
        assertTrue(row.reusable("stamp", false))
        assertFalse(row.reusable("changed", false))
        assertFalse(row.reusable("stamp", true))
        assertTrue(row.copy(digest = "ok").reusable("stamp", true))
        for (flag in listOf("offline", "access", "lost", "unreadable", "unindexed"))
            assertFalse(row.copy(flags = "|metadata|$flag|").reusable("stamp", false))
    }
}
