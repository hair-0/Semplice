package app.semplice.player.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.room.withTransaction
import app.semplice.player.AppGraph
import app.semplice.player.data.QueueMember
import app.semplice.player.data.QueueSet
import app.semplice.player.plugins.downloadKey
import app.semplice.player.plugins.mimeType
import app.semplice.player.plugins.onlineMediaId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class QueuePlan(
    val positions: List<Int>, val current: Int, val atMs: Long, val order: List<Int>,
)

internal fun QueueSet.validate(members: List<QueueMember>) {
    require(id.isNotBlank() && id.length <= 128 && title.isNotBlank() && title.length <= 100)
    require(members.size in 1..50_000 && current in members.indices && atMs in 0..Long.MAX_VALUE / 1000 && repeatMode in 0..2)
    val seen = BooleanArray(members.size)
    members.forEachIndexed { index, member ->
        require(member.owner == id && member.position == index && member.playOrder in members.indices && !seen[member.playOrder])
        require(shuffle || member.playOrder == index)
        require(member.mediaId.length in 1..2048 && member.title.length <= 512 && member.album.length <= 512 && member.artist.length <= 512)
        seen[member.playOrder] = true
    }
}

/** Position, not media ID, is the identity of an entry. Preserve duplicate songs and the remaining shuffle sequence. */
internal fun planQueue(saved: QueueSet, members: List<QueueMember>, available: Set<String>): QueuePlan? {
    saved.validate(members)
    val remaining = members.filter { it.mediaId in available }
    if (remaining.isEmpty()) return null
    val target = members[saved.current]
    val play = remaining.indices.sortedBy { remaining[it].playOrder }
    val index = play.firstOrNull { remaining[it].playOrder >= target.playOrder } ?: play.first()
    return QueuePlan(remaining.map { it.position }, index,
        if (remaining[index].position == saved.current) saved.atMs else 0L, play)
}

/** Internal review identity. A change outside the displayed five examples must also invalidate confirmation. */
internal data class QueueTarget(
    val id: String, val rank: Int, val localId: String?, val location: String?, val modified: Long?, val size: Long?,
)

internal data class SkippedTrack(val title: String, val online: Boolean)

internal data class QueuePreview(
    val saved: QueueSet, val available: Int, val total: Int, val nextTitle: String,
    val position: Long, val offlineCopies: Int, val missing: List<SkippedTrack>,
    private val targets: List<QueueTarget>,
)

@OptIn(UnstableApi::class)
internal class SavedQueues(private val graph: AppGraph) {
    private val db = graph.db
    private val dao = db.features()
    private data class Active(val player: ExoPlayer, val tuning: PlaybackEngine)
    private var current: Active? = null
    val queues = dao.queues()

    fun bind(player: ExoPlayer, tuning: PlaybackEngine) { current = Active(player, tuning) }
    fun detach(player: ExoPlayer) { if (current?.player === player) current = null }

    private data class Snapshot(val timeline: Timeline, val saved: QueueSet)

    suspend fun save(name: String): Unit = withContext(Dispatchers.Default) {
        val (timeline, saved) = withContext(Dispatchers.Main.immediate) {
            val player = checkNotNull(current).player
            val snapshot = QueueSet(UUID.randomUUID().toString(), name.trim().take(100), player.currentMediaItemIndex,
                player.currentPosition.coerceAtLeast(0), player.shuffleModeEnabled, player.repeatMode, System.currentTimeMillis())
            Snapshot(player.currentTimeline, snapshot)
        }
        val count = timeline.windowCount
        require(count in 1..50_000)
        val ranks = IntArray(count) { -1 }
        var next = timeline.getFirstWindowIndex(saved.shuffle)
        repeat(count) { n ->
            require(next in ranks.indices && ranks[next] == -1)
            ranks[next] = n
            next = timeline.getNextWindowIndex(next, Player.REPEAT_MODE_OFF, saved.shuffle)
        }
        val cursor = Timeline.Window()
        val members = List(count) { i ->
            val item = timeline.getWindow(i, cursor).mediaItem
            val metadata = item.mediaMetadata
            QueueMember(saved.id, i, item.mediaId, ranks[i],
                (metadata.extras?.getString(ORIGINAL_QUEUE_TITLE) ?: metadata.title?.toString().orEmpty()).take(512),
                metadata.artist?.toString().orEmpty().take(512), metadata.albumTitle?.toString().orEmpty().take(512))
        }
        saved.validate(members)
        db.withTransaction { dao.saveQueue(saved); dao.addMembers(members) }
    }

    private fun enabled() = graph.scripts.store.installed.value.mapNotNullTo(hashSetOf()) { plugin ->
        plugin.manifest.id.takeIf { "stream" in plugin.manifest.capabilities && "network" in plugin.permissions &&
            graph.scripts.store.allowed(it, plugin.digest, "player") }
    }

    private data class Resolution(val preview: QueuePreview, val plan: QueuePlan?, val items: List<MediaItem>)

    private suspend fun resolve(id: String, prepare: Boolean): Resolution = withContext(Dispatchers.Default) {
        val (saved, members) = db.withTransaction { checkNotNull(dao.queue(id)) to dao.members(id) }
        saved.validate(members)
        graph.scripts.store.awaitReady()
        val ids = members.map { it.mediaId }.distinct()
        val tracks = graph.library.availableByIds(ids.filterNot { it.startsWith("plugin:") }).toMutableMap()
        val available = enabled()
        val sources = mutableMapOf<String, Uri>()
        for (key in ids) {
            currentCoroutineContext().ensureActive()
            val remote = onlineMediaId(key) ?: continue
            val copy = graph.downloads.published("plugin:" + remote.providerId, remote.downloadKey())
                ?.let { graph.library.track(it) }?.takeIf { it.available && !it.id.startsWith("plugin:") }
            if (copy != null) tracks[key] = copy
            else if (remote.providerId in available)
                sources[key] = Uri.Builder().scheme(PLUGIN_SCHEME).authority(remote.providerId)
                    .appendPath(remote.sourceId).appendPath(remote.trackId).build()
        }
        val playable = tracks.keys + sources.keys
        val plan = planQueue(saved, members, playable)
        val next = plan?.let { members[it.positions[it.current]] }
        val missing = members.asSequence().filter { it.mediaId !in playable }.take(5).map {
            SkippedTrack(it.title, it.mediaId.startsWith("plugin:"))
        }.toList()
        val targets = members.map {
            val local = tracks[it.mediaId]
            QueueTarget(it.mediaId, it.playOrder, local?.id, local?.uri ?: sources[it.mediaId]?.toString(),
                local?.dateModified, local?.size)
        }
        val currentTrack = tracks[next?.mediaId]
        val duration = currentTrack?.durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE
        val preview = QueuePreview(saved, plan?.positions?.size ?: 0, members.size,
            currentTrack?.title ?: next?.title.orEmpty(), minOf(plan?.atMs ?: 0L, duration),
            members.count { it.mediaId.startsWith("plugin:") && it.mediaId in tracks }, missing, targets)
        val items = if (!prepare || plan == null) emptyList() else plan.positions.map { index ->
            val row = members[index]
            val item = tracks[row.mediaId]?.asMediaItem() ?: run {
                val remote = requireNotNull(onlineMediaId(row.mediaId))
                MediaItem.Builder().setMediaId(row.mediaId).setMimeType(remote.mimeType)
                    .setUri(sources.getValue(row.mediaId))
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(row.title).setArtist(row.artist)
                        .setAlbumTitle(row.album).build()).build()
            }
            item.withQueueIdentity().withDisplayTitle(graph.languages)
        }
        Resolution(preview, plan, items)
    }

    suspend fun preview(id: String) = resolve(id, false).preview

    suspend fun restore(preview: QueuePreview) {
        val active = withContext(Dispatchers.Main.immediate) { checkNotNull(current) }
        val (verified, plan, items) = resolve(preview.saved.id, true)
        check(preview == verified && plan != null)
        withContext(Dispatchers.Main.immediate) {
            check(current === active)
            val allowed = enabled()
            check(items.all { item ->
                val uri = item.localConfiguration?.uri
                uri != null && (uri.scheme == "content" || pluginId(uri)?.providerId in allowed)
            })
            val player = active.player
            player.pause()
            player.setMediaItems(items, plan.current, verified.position)
            player.repeatMode = verified.saved.repeatMode
            player.shuffleModeEnabled = verified.saved.shuffle
            if (verified.saved.shuffle) active.tuning.restoreOrder(items, plan.order.toIntArray())
            player.prepare()
        }
    }

    suspend fun delete(id: String) = dao.deleteQueue(id)
}
