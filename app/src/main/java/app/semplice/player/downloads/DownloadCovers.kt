package app.semplice.player.downloads

import android.content.Context
import android.net.Uri
import app.semplice.player.AppGraph
import app.semplice.player.data.PublishedDownload
import app.semplice.player.library.Track
import app.semplice.player.library.TagWriteException
import app.semplice.player.library.TagWriteFailure
import app.semplice.player.library.tags
import app.semplice.player.playback.PlaybackService
import app.semplice.player.plugins.*
import app.semplice.player.plugins.biliArtwork as normalizeBiliArtwork
import app.semplice.player.sempliceGraph
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal enum class CoverStatus { UNKNOWN, DISABLED, PENDING, EMBEDDED, LOCAL, CUSTOM, FAILED }
internal val PublishedDownload.coverStatus get() =
    CoverStatus.entries.firstOrNull { it.name == coverState } ?: CoverStatus.UNKNOWN

/** The durable publication outlives the optional transfer history. */
internal fun DownloadTask.publication(id: String, verified: Boolean = false): PublishedDownload {
    val status = when {
        !sourceCover || onlineMediaId("$sourceId:$trackId") == null -> CoverStatus.DISABLED
        verified -> CoverStatus.EMBEDDED
        else -> CoverStatus.PENDING
    }
    return PublishedDownload(sourceId, trackId, id, status.name,
        artwork?.takeUnless { status == CoverStatus.DISABLED }?.let(::approvedArtwork)?.toString(),
        token.takeIf { status == CoverStatus.PENDING })
}

internal data class CoverCandidate(val row: PublishedDownload, val name: String, val artist: String, val preview: String?)

/** Old downloads are inspected locally. Only confirmed candidates can be queued. */
internal class DownloadCovers(
    private val context: Context,
    private val fetch: suspend (PluginTrackId, String?) -> ByteArray? = { media, url ->
        context.sempliceGraph.sourcePicture(media, url, refresh = true)
    },
    private val submit: (PublishedDownload) -> Unit = { CoverRepairWorker.schedule(context, it) },
) {
    private val previewQueries = Semaphore(2)
    private val graph: AppGraph get() = context.sempliceGraph
    private val dao get() = graph.db.organizing()
    private val audio = SharedAudio(context)

    private suspend fun update(row: PublishedDownload, next: PublishedDownload) =
        dao.updateCover(row.sourceId, row.trackId, row.trackKey, row.coverState, row.coverToken,
            next.coverState, next.coverUrl, next.coverToken) == 1

    private suspend fun stillPresent(row: PublishedDownload): Track? {
        val track = graph.library.track(row.trackKey)?.takeIf { it.available } ?: return null
        if (audio.ownedDownloadState(Uri.parse(track.uri)) != SharedAudioState.PUBLISHED) return null
        return track
    }

    private suspend fun existing(track: Track): CoverStatus? = when {
        graph.covers.hasOverride(track.id) -> CoverStatus.CUSTOM
        audio.hasPicture(Uri.parse(track.uri)) -> CoverStatus.EMBEDDED
        graph.covers.hasSource(track.id) -> CoverStatus.LOCAL
        else -> null
    }

    suspend fun preview(rows: List<PublishedDownload>, progress: (Int) -> Unit): List<CoverCandidate> = withContext(Dispatchers.IO) {
        val settings = graph.settings.settings.first()
        val candidates = mutableListOf<CoverCandidate>()
        rows.forEachIndexed { i, row ->
            ensureActive()
            try {
                val id = onlineMediaId("${row.sourceId}:${row.trackId}") ?: return@forEachIndexed
                if (!settings.sourceEnabled(id.providerId) || row.coverStatus == CoverStatus.PENDING) return@forEachIndexed
                val track = stillPresent(row) ?: return@forEachIndexed
                val present = existing(track)
                if (present != null) {
                    if (row.coverStatus != present &&
                        update(row, row.copy(coverState = present.name, coverToken = null)))
                        graph.covers.invalidate(track.id)
                    return@forEachIndexed
                }
                val remote = row.coverUrl ?: graph.db.downloads().get(row.sourceId, row.trackId)?.artwork
                val preview = remote?.let(::approvedArtwork)?.toString()
                    ?: if (id.providerId == YOUTUBE_ID) youtubeThumbnail(id.sourceId) else null
                candidates.add(CoverCandidate(row, track.title, track.artist, preview))
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Unreadable files are never considered empty. */ }
            finally { progress(i + 1) }
        }
        candidates.distinctBy { it.row.trackKey }
    }

    /** Only visible rows without a stored thumbnail need a metadata request. */
    suspend fun previewUrl(candidate: CoverCandidate): String? {
        val row = candidate.row
        val media = onlineMediaId("${row.sourceId}:${row.trackId}") ?: return null
        return previewQueries.withPermit {
            if (!graph.settings.settings.first().sourceEnabled(media.providerId)) return@withPermit null
            try { graph.resolvePictureUrl(media) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
        }
    }

    suspend fun enqueue(candidates: List<CoverCandidate>) = withContext(Dispatchers.IO) {
        for (candidate in candidates) {
            ensureActive()
            val row = candidate.row
            val track = stillPresent(row) ?: continue
            if (existing(track) != null) continue
            val pending = row.copy(coverToken = UUID.randomUUID().toString(),
                coverState = CoverStatus.PENDING.name, coverUrl = candidate.preview)
            if (update(row, pending)) submit(pending)
        }
    }

    /** null means the job became stale, so no other publication may be touched. */
    suspend fun repair(row: PublishedDownload, allowLocalWhenBusy: Boolean = false): CoverStatus? {
        if (dao.publication(row.sourceId, row.trackId) != row) return null
        val media = onlineMediaId("${row.sourceId}:${row.trackId}") ?: return CoverStatus.FAILED
        val track = stillPresent(row) ?: return CoverStatus.FAILED
        existing(track)?.let { status ->
            graph.covers.invalidate(track.id)
            return status
        }
        if (!graph.settings.settings.first().sourceEnabled(media.providerId)) return CoverStatus.FAILED
        if (!allowLocalWhenBusy && PlaybackService.activeTrackId == track.id) throw IOException("Song in use")
        val bytes = fetch(media, row.coverUrl) ?: throw IOException("Cover unavailable")
        currentCoroutineContext().ensureActive()
        return graph.covers.editCover(track.id) { commit(row, track, media, bytes, allowLocalWhenBusy) }
    }

    private suspend fun commit(row: PublishedDownload, track: Track, media: PluginTrackId, bytes: ByteArray,
        allowLocalWhenBusy: Boolean): CoverStatus? {
        if (dao.publication(row.sourceId, row.trackId) != row) return null
        val current = stillPresent(row)?.takeIf { it.uri == track.uri } ?: return CoverStatus.FAILED
        existing(current)?.let { return it }
        val uri = Uri.parse(current.uri)
        val embedded = try {
            if (PlaybackService.activeTrackId == current.id) throw PlayingDuringRepair()
            graph.fileTags.write(current, uri, current.tags(), cover = bytes, textFields = emptySet()) {
                if (PlaybackService.activeTrackId == current.id) throw PlayingDuringRepair()
                if (graph.covers.hasOverride(current.id) || dao.publication(row.sourceId, row.trackId) != row ||
                    stillPresent(row)?.uri != current.uri || !graph.settings.settings.first().sourceEnabled(media.providerId))
                    throw ChangedDuringRepair()
            }
            audio.hasPicture(uri)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: PlayingDuringRepair) {
            if (!allowLocalWhenBusy) throw IOException("Song in use")
            false
        }
        catch (_: ChangedDuringRepair) { return if (graph.covers.hasOverride(current.id)) CoverStatus.CUSTOM else CoverStatus.FAILED }
        catch (e: TagWriteException) {
            if (e.failure !in setOf(TagWriteFailure.UNSUPPORTED, TagWriteFailure.WRITE_FAILED)) return CoverStatus.FAILED
            false
        } catch (_: IOException) { false }
        if (dao.publication(row.sourceId, row.trackId) != row) return null
        if (stillPresent(row)?.uri != current.uri) return CoverStatus.FAILED
        if (!embedded) {
            existing(current)?.let { return it }
            if (!graph.settings.settings.first().sourceEnabled(media.providerId)) return CoverStatus.FAILED
        }
        graph.covers.updateSource(current.id, if (embedded) null else bytes)
        if (embedded) graph.library.refreshEmbeddedCover(current)
        return if (embedded) CoverStatus.EMBEDDED else CoverStatus.LOCAL
    }

    private class PlayingDuringRepair : Exception()
    private class ChangedDuringRepair : Exception()
}

private fun youtubeThumbnail(id: String) = "https://i.ytimg.com/vi/$id/hqdefault.jpg"

/** Re-resolve stale CDN links by video ID. Only a matching part is ever used. */
internal suspend fun AppGraph.sourcePicture(media: PluginTrackId, url: String?, refresh: Boolean): ByteArray? {
    val initial = url?.let(::approvedArtwork)?.takeIf { (media.providerId == YOUTUBE_ID) == (it.host == "i.ytimg.com") }
    initial?.let { biliArtwork.forEmbedding(it.toString()) }?.let { return it }
    if (media.providerId == YOUTUBE_ID) {
        val fallback = youtubeThumbnail(media.sourceId)
        return if (initial.toString() == fallback) null else biliArtwork.forEmbedding(fallback)
    }
    if (!refresh) return null
    return resolvePictureUrl(media)?.let { biliArtwork.forEmbedding(it) }
}

private suspend fun AppGraph.resolvePictureUrl(media: PluginTrackId): String? {
    if (media.providerId == YOUTUBE_ID) return youtubeThumbnail(media.sourceId)
    val updated = pluginSearch.providerFor(media.providerId)?.tracks(media.sourceId)?.firstOrNull { it.id == media }
    return updated?.artwork?.toString()?.let(::normalizeBiliArtwork)?.toString()
}
