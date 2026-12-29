package app.semplice.player.downloads

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import androidx.room.withTransaction
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.data.PublishedDownload
import app.semplice.player.library.LibraryRepository
import app.semplice.player.plugins.BILI_DOWNLOAD_SOURCE
import app.semplice.player.plugins.PluginTrack
import app.semplice.player.plugins.downloadKey
import app.semplice.player.sources.CatalogItem
import java.util.UUID
import app.semplice.player.sempliceGraph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class MediaSubmission { REQUESTED, QUEUED, ACTIVE, SAVED }

class DownloadRepository(private val context: Context, private val db: SempliceDatabase, private val library: LibraryRepository) {
    private val dao = db.downloads()
    private val work get() = WorkManager.getInstance(context)
    private val audio = SharedAudio(context)
    private val gate = Mutex()
    private var orphanedWorkCancelled = false
    val tasks = dao.observe()
    val pluginTasks = dao.observePlugins()

    internal suspend fun enqueue(item: CatalogItem) = withContext(Dispatchers.IO) {
        gate.withLock {
            if (published(item.sourceId, item.id, requireAccess = true) != null) return@withLock
            val previous = dao.get(item.sourceId, item.id)
            if (previous != null && previous.state in active) return@withLock
            if (previous?.state == DownloadStage.COMPLETE && previous.pendingUri != null &&
                isPublished(previous.pendingUri, requireAccess = true)
            ) return@withLock
            schedule(
                DownloadTask(
                    sourceId = item.sourceId, trackId = item.id, title = item.title, artist = item.artist,
                    url = item.downloadUrl, mimeType = item.mimeType, token = UUID.randomUUID().toString(),
                    pendingUri = previous?.pendingUri, updatedAt = System.currentTimeMillis(),
                ),
            )
        }
    }

    internal suspend fun enqueue(track: PluginTrack): MediaSubmission = withContext(Dispatchers.IO) {
        gate.withLock {
            val key = track.id.downloadKey()
            val source = "plugin:" + track.id.providerId
            if (published(source, key, requireAccess = true) != null) return@withLock MediaSubmission.SAVED
            val previous = dao.get(source, key)
            if (previous != null && previous.state in active) return@withLock MediaSubmission.ACTIVE
            if (previous?.state == DownloadStage.COMPLETE && previous.pendingUri != null &&
                isPublished(previous.pendingUri, requireAccess = true)
            ) return@withLock MediaSubmission.SAVED
            val prefs = context.sempliceGraph.settings.settings.first()
            schedule(DownloadTask(source, key, track.title, track.artist, track.sourceUrl.toString(),
                "audio/mp4", UUID.randomUUID().toString(), updatedAt = System.currentTimeMillis(), sourceAuthor = prefs.downloadAuthor,
                sourceCover = prefs.downloadCover, artwork = track.artwork?.toString(), pendingUri = previous?.pendingUri))
            MediaSubmission.QUEUED
        }
    }

    internal suspend fun stopPluginTasks(source: String = BILI_DOWNLOAD_SOURCE) = withContext(Dispatchers.IO) {
        gate.withLock {
            for (task in dao.unfinishedSource(source)) {
                if (dao.cancel(task.token) == 0) continue // An already committing file is local.
                work.cancelUniqueWork(downloadWorkName(task.sourceId, task.trackId)).result.get()
                ResumableAudio(java.io.File(context.cacheDir, "stream-parts"), task.token).discard()
                task.pendingUri?.let { runCatching { audio.deleteOwnedPendingDownload(Uri.parse(it)) } }
            }
        }
    }

    internal suspend fun retry(task: DownloadTask, copy: CommonsRecording? = null) = withContext(Dispatchers.IO) {
        gate.withLock {
            val current = dao.get(task.sourceId, task.trackId) ?: return@withLock
            if (current.token != task.token || current.state !in setOf(DownloadStage.FAILED, DownloadStage.CANCELLED)) {
                return@withLock
            }
            if (copy != null && current.sourceId != "plugin:youtube") return@withLock
            schedule(current.copy(
                url = copy?.page ?: current.url,
                token = UUID.randomUUID().toString(), stage = DownloadStage.QUEUED.name, trackKey = null,
                received = 0, total = -1, error = null, updatedAt = System.currentTimeMillis(),
            ))
        }
    }

    // Called on upgrade and on subsequent launches. Never restart a v1 transfer.
    internal suspend fun retireLegacyDownloads() = withContext(Dispatchers.IO) {
        gate.withLock {
            attemptRetirement {
                if (!orphanedWorkCancelled) {
                    work.cancelAllWorkByTag(AudioDownloadWorker::class.java.name).result.get()
                    orphanedWorkCancelled = true
                }
                for (task in dao.unfinishedLegacy()) {
                    attemptRetirement {
                        work.cancelUniqueWork(downloadWorkName(task.sourceId, task.trackId)).result.get()
                        val uri = task.pendingUri?.let(Uri::parse)
                        if (uri != null && audio.ownedDownloadState(uri) == SharedAudioState.PUBLISHED) {
                            val track = library.indexPublished(uri)
                            db.withTransaction {
                                dao.completeRetired(task.token, track.id, track.size)
                                db.organizing().savePublished(PublishedDownload(task.sourceId, task.trackId, track.id))
                            }
                        } else {
                            uri?.let(audio::deleteOwnedPendingDownload)
                            dao.cancelRetired(task.token)
                        }
                    }
                }
            }
        }
    }

    internal suspend fun reconcilePluginDownloads() = withContext(Dispatchers.IO) {
        gate.withLock {
            reconcilePublications()
            ResumableAudio.clean(java.io.File(context.cacheDir, "stream-parts"), dao.unfinished().map { it.token }.toSet())
            for (row in db.organizing().pendingCovers()) {
                attemptRetirement { CoverRepairWorker.schedule(context, row) }
            }
            for (task in dao.unfinished().filter { it.sourceId.startsWith("plugin:") }) {
                attemptRetirement {
                    val name = downloadWorkName(task.sourceId, task.trackId)
                    val running = work.getWorkInfosForUniqueWork(name).get()
                    if (running.none { !it.state.isFinished && task.token in it.tags }) {
                        enqueueWorker(task)
                    }
                }
            }
        }
    }

    private suspend fun reconcilePublications() {
        // Older builds removed the publication on local deletion but left a playable history row.
        for (task in dao.missingLibraryReferences()) {
            attemptRetirement {
                if (task.pendingUri == null || audio.ownedDownloadState(Uri.parse(task.pendingUri)) == SharedAudioState.MISSING)
                    dao.fileRemoved(requireNotNull(task.trackKey))
            }
        }
        for (task in dao.pendingPublication()) {
            attemptRetirement {
                val uri = Uri.parse(task.pendingUri)
                when (audio.ownedDownloadState(uri)) {
                    SharedAudioState.PUBLISHED -> {
                        val track = library.indexPublished(uri)
                        db.withTransaction {
                            dao.recoverPublished(task.token, track.id, track.size)
                            db.organizing().savePublished(task.publication(track.id))
                        }
                        attemptRetirement { CoverRepairWorker.schedule(context, task.publication(track.id)) }
                    }
                    SharedAudioState.UNAVAILABLE -> Unit // Keep the URI to reconcile on the next foreground entry.
                    SharedAudioState.MISSING -> dao.forgetMissing(task.token)
                    SharedAudioState.PENDING -> if (task.state in setOf(DownloadStage.FAILED, DownloadStage.CANCELLED)) {
                        audio.deleteOwnedPendingDownload(uri)
                        dao.forgetMissing(task.token)
                    }
                }
            }
        }
    }

    private inline fun attemptRetirement(action: () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SempliceDownloads", "Download cleanup will retry on the next foreground entry", e)
        }
    }

    private suspend fun schedule(task: DownloadTask) {
        dao.save(task)
        enqueueWorker(task)
    }

    private suspend fun enqueueWorker(task: DownloadTask) {
        try {
            val builder = if (task.sourceId.startsWith("plugin:")) OneTimeWorkRequestBuilder<PluginAudioDownloadWorker>()
                else OneTimeWorkRequestBuilder<AudioDownloadWorker>()
            val request = builder
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setInputData(workDataOf("source" to task.sourceId, "track" to task.trackId, "token" to task.token))
                .addTag(task.token)
                .build()
            work.enqueueUniqueWork(downloadWorkName(task.sourceId, task.trackId), ExistingWorkPolicy.REPLACE, request)
                .result.get()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The durable queued row lets reconciliation retry an interrupted scheduler.
            throw e
        }
    }

    internal suspend fun cancel(task: DownloadTask) = withContext(Dispatchers.IO) {
        gate.withLock {
            if (dao.cancel(task.token) == 0) return@withLock
            ResumableAudio(java.io.File(context.cacheDir, "stream-parts"), task.token).discard()
            val current = dao.get(task.sourceId, task.trackId)
            work.cancelUniqueWork(downloadWorkName(task.sourceId, task.trackId)).result.get()
            current?.pendingUri?.let { runCatching { audio.deleteOwnedPendingDownload(Uri.parse(it)) } }
            Unit
        }
    }

    internal suspend fun <T> serializePublication(block: suspend () -> T): T = gate.withLock { block() }

    private fun isPublished(uri: String, requireAccess: Boolean): Boolean {
        val state = audio.ownedDownloadState(Uri.parse(uri))
        if (requireAccess && state == SharedAudioState.UNAVAILABLE) throw DownloadFailure(DownloadError.STORAGE)
        return state == SharedAudioState.PUBLISHED
    }

    internal suspend fun published(source: String, id: String, requireAccess: Boolean = false): String? {
        val key = db.organizing().publishedTrack(source, id) ?: return null
        val track = db.library().track(key) ?: return null
        return key.takeIf { isPublished(track.uri, requireAccess) }
    }

    internal suspend fun clearHistory() = withContext(Dispatchers.IO) {
        // Never touches WorkManager, MediaStore, or the independent publication table.
        gate.withLock { reconcilePublications(); dao.clearHistory() }
    }

    internal suspend fun deleteRecords(tasks: List<DownloadTask>) = withContext(Dispatchers.IO + NonCancellable) {
        gate.withLock {
            for (entry in tasks.distinctBy { it.token }) {
                val current = dao.get(entry.sourceId, entry.trackId)?.takeIf { it.token == entry.token } ?: continue
                if (current.state in active) {
                    dao.interruptForRemoval(current.token)
                    work.cancelUniqueWork(downloadWorkName(current.sourceId, current.trackId)).result.get()
                }
                if (current.state != DownloadStage.COMPLETE) current.pendingUri?.let { value ->
                    val uri = Uri.parse(value)
                    when (audio.ownedDownloadState(uri)) {
                        SharedAudioState.PUBLISHED -> {
                            val indexed = library.indexPublished(uri)
                            val published = current.publication(indexed.id)
                            db.organizing().savePublished(published)
                            attemptRetirement { CoverRepairWorker.schedule(context, published) }
                        }
                        SharedAudioState.PENDING -> audio.deleteOwnedPendingDownload(uri)
                        SharedAudioState.UNAVAILABLE -> throw DownloadFailure(DownloadError.STORAGE)
                        SharedAudioState.MISSING -> Unit
                    }
                }
                dao.deleteRecord(current.token)
            }
        }
    }

    companion object {
        private val active = setOf(DownloadStage.QUEUED, DownloadStage.DOWNLOADING, DownloadStage.FINISHING)
    }
}
