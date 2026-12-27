package app.semplice.player

import androidx.activity.ComponentActivity
import androidx.media3.common.Player
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.room.withTransaction
import app.semplice.player.playback.PlaybackClient
import app.semplice.player.playback.asMediaItem
import app.semplice.player.playback.withQueueIdentity
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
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

    @Test fun savedShuffleSurvivesDuplicateTracksAndStalePreviewsRequireASecondReview() {
        val player = connect()
        val first = trackId(fixture("qa.wav", "audio/wav"))
        val alternate = fixture("qa.m4a", "audio/mp4")
        val second = trackId(alternate)
        val order = listOf(first, second, first, second)
        val songs = runBlocking { graph.library.availableByIds(order) }
        val service = graph.savedQueues
        val dao = graph.db.features()
        val savedIds = mutableListOf<String>()
        suspend fun snapshot(): String {
            val name = "Queue QA " + UUID.randomUUID()
            service.save(name)
            return dao.queues().first().single { it.title == name }.id.also(savedIds::add)
        }
        val previous = onPlayerLooper { player.repeatMode to player.shuffleModeEnabled }
        try {
            onPlayerLooper {
                player.pause()
                player.setMediaItems(order.map { songs.getValue(it).asMediaItem().withQueueIdentity() }, 2, 1500)
                player.repeatMode = Player.REPEAT_MODE_ALL
                player.shuffleModeEnabled = true
                player.prepare()
            }
            awaitPlayer(45_000) { player.currentMediaItemIndex == 2 && player.playbackState == Player.STATE_READY }
            val id = runBlocking { snapshot() }
            val original = runBlocking { dao.members(id) }
            val preview = runBlocking { service.preview(id) }
            assertEquals(order, original.map { it.mediaId })
            assertEquals(4, preview.available)
            assertEquals(2, preview.saved.current)
            assertEquals(1500L, preview.position)
            runBlocking {
                suspend fun replace(orderOffset: Int) = graph.db.withTransaction {
                    dao.deleteQueue(id)
                    dao.saveQueue(preview.saved)
                    dao.addMembers(original.map { it.copy(playOrder = (it.playOrder + orderOffset) % original.size) })
                }
                replace(1)
                val differentOrder = service.preview(id)
                assertEquals(preview.available, differentOrder.available)
                assertEquals(preview.nextTitle, differentOrder.nextTitle)
                assertNotEquals(preview, differentOrder)
                assertTrue(runCatching { service.restore(preview) }.isFailure)
                replace(0)
            }
            onPlayerLooper {
                player.shuffleModeEnabled = false
                player.repeatMode = Player.REPEAT_MODE_OFF
                player.clearMediaItems()
            }
            awaitPlayer(15_000) { player.mediaItemCount == 0 }
            runBlocking { service.restore(preview) }
            awaitPlayer(45_000) { player.mediaItemCount == 4 && player.playbackState == Player.STATE_READY }
            onPlayerLooper {
                assertFalse(player.playWhenReady)
                assertEquals(2, player.currentMediaItemIndex)
                assertEquals(1500L, player.currentPosition)
                assertTrue(player.shuffleModeEnabled)
                assertEquals(Player.REPEAT_MODE_ALL, player.repeatMode)
            }
            val restored = runBlocking { dao.members(snapshot()) }
            assertEquals(original.map { it.playOrder }, restored.map { it.playOrder })
            assertEquals(order, restored.map { it.mediaId })

            runBlocking(Dispatchers.IO) {
                assertEquals(1, context.contentResolver.delete(alternate, null, null))
                media.remove(alternate)
                graph.library.refreshNow()
                assertTrue(runCatching { service.restore(preview) }.isFailure)
                val revised = service.preview(id)
                assertEquals(2, revised.available)
                assertEquals(2, revised.missing.size)
                service.restore(revised)
            }
            awaitPlayer(30_000) { player.mediaItemCount == 2 }
            onPlayerLooper {
                assertEquals(1, player.currentMediaItemIndex)
                assertEquals(first, player.currentMediaItem?.mediaId)
                assertFalse(player.playWhenReady)
            }
        } finally {
            onPlayerLooper {
                player.repeatMode = previous.first
                player.shuffleModeEnabled = previous.second
            }
            runBlocking { savedIds.forEach { service.delete(it) } }
        }
    }
}
