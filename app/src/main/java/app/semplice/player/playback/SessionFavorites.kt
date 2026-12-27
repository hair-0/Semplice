package app.semplice.player.playback

import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.room.withTransaction
import app.semplice.player.R
import app.semplice.player.data.OnlineFavorite
import app.semplice.player.library.Favorite
import app.semplice.player.plugins.onlineMediaId
import app.semplice.player.sempliceGraph
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private const val ADD = "app.semplice.player.FAVORITE_ADD"
private const val REMOVE = "app.semplice.player.FAVORITE_REMOVE"
private const val ENTRY = "entry"

/** Only the app and its media notification receive these commands. An old notification cannot target another entry. */
@OptIn(UnstableApi::class)
internal class SessionFavorites(private val context: Context, private val scope: CoroutineScope) {
    private val db = context.sempliceGraph.db
    private val active = MutableStateFlow<MediaItem?>(null)
    fun update(item: MediaItem?) { active.value = item }

    val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
        .add(SessionCommand(ADD, Bundle.EMPTY)).add(SessionCommand(REMOVE, Bundle.EMPTY)).build()

    fun bind(session: MediaSession) {
        scope.launch {
            active.collectLatest { item ->
                if (item == null) {
                    session.setMediaButtonPreferences(emptyList())
                    return@collectLatest
                }
                val remote = onlineMediaId(item.mediaId)
                val star = if (remote == null) db.library().observeFavorite(item.mediaId)
                    else db.organizing().observeOnlineFavorite(remote.providerId, remote.sourceId, remote.trackId)
                star.distinctUntilChanged().catch { emit(false) }.collect { saved ->
                    val extras = Bundle().apply { putString(ENTRY, item.queueIdentity()) }
                    val button = CommandButton.Builder(if (saved) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                        .setSessionCommand(SessionCommand(if (saved) REMOVE else ADD, extras))
                        .setDisplayName(context.getString(if (saved) R.string.favorite_remove else R.string.favorite_add))
                        .build()
                    session.setMediaButtonPreferences(listOf(button))
                }
            }
        }
    }

    fun handle(command: SessionCommand, item: MediaItem?): ListenableFuture<SessionResult> {
        val future = SettableFuture.create<SessionResult>()
        val job = scope.launch {
            val result = try {
                when {
                    item == null || item.queueIdentity() != command.customExtras.getString(ENTRY) -> SessionError.ERROR_INVALID_STATE
                    command.customAction !in setOf(ADD, REMOVE) -> SessionError.ERROR_NOT_SUPPORTED
                    else -> {
                        val song = item.asQueueSong()
                        val remote = onlineMediaId(song.id)
                        val add = command.customAction == ADD
                        db.withTransaction {
                            if (remote == null) {
                                check(db.library().track(song.id)?.available == true)
                                val favorite = Favorite(song.id)
                                if (add) db.library().addFavorites(listOf(favorite))
                                else db.library().deleteFavorite(favorite)
                            } else if (add) {
                                db.organizing().saveOnlineFavorites(listOf(OnlineFavorite(remote.providerId,
                                    remote.sourceId, remote.trackId, song.title, song.artist, song.album, song.artwork)))
                            } else db.organizing().deleteOnlineFavorite(remote.providerId, remote.sourceId, remote.trackId)
                        }
                        SessionResult.RESULT_SUCCESS
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { SessionError.ERROR_IO }
            future.set(SessionResult(result))
        }
        job.invokeOnCompletion { if (!future.isDone) future.cancel(false) }
        return future
    }
}
