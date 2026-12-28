package app.semplice.player

import androidx.media3.common.Player
import app.semplice.player.design.displayModeChanges
import app.semplice.player.playback.PlaybackMode
import app.semplice.player.playback.playbackMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ModeNoticeTest {
    @Test fun playerAndQueueUseTheSameFourModes() {
        assertEquals(PlaybackMode.ORDERED, playbackMode(false, Player.REPEAT_MODE_OFF))
        assertEquals(PlaybackMode.ONE, playbackMode(false, Player.REPEAT_MODE_ONE))
        assertEquals(PlaybackMode.ALL, playbackMode(false, Player.REPEAT_MODE_ALL))
        assertEquals(PlaybackMode.SHUFFLE, playbackMode(true, Player.REPEAT_MODE_ALL))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun onlyExplicitSwitchesDisplayAndLatestWinsForThreeSeconds() = runTest {
        val updates = MutableSharedFlow<PlaybackMode>()
        val seen = mutableListOf<PlaybackMode?>()
        backgroundScope.launch { displayModeChanges(updates) { seen.add(it) } }
        runCurrent()
        assertTrue(seen.isEmpty())
        updates.emit(PlaybackMode.ONE)
        advanceTimeBy(2_000)
        updates.emit(PlaybackMode.SHUFFLE)
        advanceTimeBy(2_999)
        assertEquals(listOf(PlaybackMode.ONE, PlaybackMode.SHUFFLE), seen)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(PlaybackMode.ONE, PlaybackMode.SHUFFLE, null), seen)
    }
}
