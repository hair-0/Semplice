package app.semplice.player

import android.app.ActivityManager.TaskDescription
import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.semplice.player.design.SempliceApp
import app.semplice.player.library.TrackSelection
import app.semplice.player.playback.PlaybackService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class PlayerActivity : AppCompatActivity() {
    private val model: MainViewModel by viewModels()
    private val playerRequests = MutableStateFlow(0)
    private var voiceSearch: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // v1 saved UI state contains retired tab/category enum values. Do not restore
        // that transient state over v2 navigation. Room and DataStore are unchanged.
        val restored = savedInstanceState?.takeIf { it.getInt(UI_STATE_KEY) == UI_STATE_VERSION }
        super.onCreate(restored)
        @Suppress("DEPRECATION")
        setTaskDescription(TaskDescription(getString(R.string.app_name), R.mipmap.gram_light))
        enableEdgeToEdge()
        if (restored == null) {
            handleIntent(intent)
            model.checkStartupUpdate()
        } else if (model.sharedBiliLink.value == null && model.pendingBiliInput.value == null) {
            model.sharedBiliLink.value = restored.getString(PENDING_BILI_LINK)
        }
        setContent { SempliceApp(model, playerRequests) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(UI_STATE_KEY, UI_STATE_VERSION)
        outState.putString(PENDING_BILI_LINK, model.sharedBiliLink.value ?: model.pendingBiliInput.value)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        if (savedInstanceState.getInt(UI_STATE_KEY) == UI_STATE_VERSION) super.onRestoreInstanceState(savedInstanceState)
    }

    override fun onStart() {
        super.onStart()
        model.workflow.visible(true)
    }

    override fun onStop() {
        model.workflow.visible(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        model.onVisible()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Secondary intents are consumed here. Keep the activity's launch intent stable across recreation.
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        voiceSearch?.cancel()
        if (intent?.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
            // Only bounded text may cross the exported alias. Never accept a
            // caller-supplied media URI, identifier, playlist or playback extras.
            if (intent.data != null || intent.clipData != null) return
            fun text(key: String) = runCatching { intent.getStringExtra(key) }.getOrNull()
                ?.takeIf { it.length <= 200 && "://" !in it }?.trim()?.takeIf { it.isNotEmpty() }
            val artist = text(MediaStore.EXTRA_MEDIA_ARTIST)
            val album = text(MediaStore.EXTRA_MEDIA_ALBUM)
            val query = text(MediaStore.EXTRA_MEDIA_TITLE) ?: artist ?: album ?: text(SearchManager.QUERY)
            if (query == null) {
                model.showMessage(R.string.no_results)
                return
            }
            voiceSearch = lifecycleScope.launch {
                try {
                    val ids = model.library.selectionIds(TrackSelection(query = query)).take(80)
                    val rows = model.library.availableByIds(ids)
                    val track = ids.mapNotNull(rows::get)
                        .filter { it.uri.startsWith("content://") && !it.id.startsWith("plugin:") }
                        .maxByOrNull {
                            (if (it.title.equals(query, true)) 4 else 0) +
                                (if (it.artist.equals(artist, true)) 2 else 0) +
                                (if (it.album.equals(album, true)) 1 else 0)
                        }
                    if (track == null) model.showMessage(R.string.no_results)
                    else if (withTimeoutOrNull(8_000) { model.playback.now.first { it.connected } } == null)
                        model.showMessage(R.string.player_connecting)
                    else model.play(track)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    model.showMessage(R.string.failed_playback)
                }
            }
            return
        }
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
            val page = if (text != null && text.length <= 4096) app.semplice.player.plugins.biliSharedLink(text.toString()) else null
            if (page != null) model.sharedBiliLink.value = page.toString() else model.showMessage(R.string.bili_invalid)
        }
        if (intent?.action == PlaybackService.OPEN_PLAYER) playerRequests.value += 1
    }

    private companion object {
        const val PENDING_BILI_LINK = "app.semplice.player.pendingBiliLink"
        const val UI_STATE_KEY = "app.semplice.player.uiStateVersion"
        const val UI_STATE_VERSION = 2
    }
}
