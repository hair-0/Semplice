package app.semplice.player

import androidx.activity.ComponentActivity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import app.semplice.player.playback.PlaybackClient
import app.semplice.player.playback.asMediaItem
import app.semplice.player.playback.withQueueIdentity
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Exercise the actual session and player. All media belongs to the temporary test fixture. */
class PlaybackQueueDeviceTest : PlaybackDeviceFixture() {
    // Keep a foreground activity for audio focus, without making media assertions wait on UI animation.
    @get:Rule val foreground = ActivityScenarioRule(ComponentActivity::class.java)

    @Test fun aTapWhileTheControllerIsBindingSurvivesAndObsoleteRequestsDoNotReplaceIt() {
        val observer = connect()
        val first = trackId(fixture("qa.wav", "audio/wav"))
        val second = trackId(fixture("qa.mp3", "audio/mpeg"))
        val songs = runBlocking { graph.library.availableByIds(listOf(first, second)) }
        val a = songs.getValue(first).asMediaItem()
        val b = songs.getValue(second).asMediaItem()
        val client = PlaybackClient(context)
        try {
            runBlocking(Dispatchers.Main) {
                val obsolete = launch(start = CoroutineStart.UNDISPATCHED) { client.beginSelection(b) }
                obsolete.cancel()
                val entry = requireNotNull(client.beginSelection(a))
                obsolete.join()
                assertFalse(client.completeSelection("stale", emptyList(), listOf(b)))
                assertTrue(client.completeSelection(entry, emptyList(), listOf(b.withQueueIdentity())))
                assertFalse(client.completeSelection(entry, emptyList(), listOf(b.withQueueIdentity())))
            }
            waitPlaying(observer, first)
            awaitPlayer(30_000) { observer.mediaItemCount == 2 && observer.getMediaItemAt(1).mediaId == second }
            onPlayerLooper {
                observer.pause()
                client.close()
            }
            // Binding a second time must not depend on any previous controller.
            runBlocking(Dispatchers.Main) { assertTrue(client.play(listOf(a, b, a), 1)) }
            waitPlaying(observer, second)
        } finally { onPlayerLooper { client.close() } }
    }
}
