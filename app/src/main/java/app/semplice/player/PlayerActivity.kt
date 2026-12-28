package app.semplice.player

import android.app.ActivityManager.TaskDescription
import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.MediaStore
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.semplice.player.design.LaunchIcon
import app.semplice.player.design.SempliceApp
import app.semplice.player.library.TrackSelection
import app.semplice.player.playback.PlaybackService
import app.semplice.player.script.MAX_IMPORT_FILES
import app.semplice.player.script.PLUGIN_FILE_TYPES
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class PlayerActivity : AppCompatActivity() {
    private val model: MainViewModel by viewModels()
    private val playerRequests = MutableStateFlow(0)
    private var voiceSearch: Job? = null
    private var launchIcon: LaunchIcon? = null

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
        } else if (model.sharedBiliLink.value == null && model.pendingBiliInput.value == null) {
            model.sharedBiliLink.value = restored.getString(PENDING_BILI_LINK)
        }
        // Check even on task restoration after process death. The coordinator
        // deduplicates configuration changes within the same process.
        model.checkStartupUpdate()
        setContent { SempliceApp(model, playerRequests) }
        if (savedInstanceState == null && intent?.action == Intent.ACTION_MAIN &&
            intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            launchIcon = LaunchIcon(this, model).also { it.attach() }
        }
        // Binding a media session starts a service with its own startup deadline. Let the
        // first frame finish first. An external plugin review may never need a player.
        // Explicit playback commands can still connect immediately through PlaybackClient.
        window.decorView.doOnPreDraw { root ->
            root.post {
                lifecycleScope.launch {
                    repeatOnLifecycle(Lifecycle.State.RESUMED) {
                        model.pluginImport.state.first { it == null }
                        model.playback.connect()
                    }
                }
            }
        }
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
        launchIcon?.dismiss()
        model.workflow.visible(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        model.onVisible()
    }

    override fun onNewIntent(intent: Intent) {
        launchIcon?.dismiss()
        super.onNewIntent(intent)
        // Secondary intents are consumed here. Keep the activity's launch intent stable across recreation.
        handleIntent(intent)
    }

    @Suppress("DEPRECATION")
    private fun pluginFiles(intent: Intent): List<Uri>? {
        // Exported aliases may read only explicitly granted documents, never our own providers.
        if (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) return null
        if (intent.type?.lowercase() !in PLUGIN_FILE_TYPES &&
            !(intent.action == Intent.ACTION_VIEW && intent.type == null)) return null
        val multi = intent.action == Intent.ACTION_SEND_MULTIPLE
        val limit = if (multi) MAX_IMPORT_FILES else 1
        val clips = intent.clipData?.let { clip ->
            if (clip.itemCount !in 1..limit) return null
            List(clip.itemCount) { clip.getItemAt(it).uri ?: return null }
        }
        val files = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { listOf(it) } ?: clips
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: clips
            else -> null
        } ?: return null
        if (files.size !in 1..limit || (clips != null && clips != files)) return null
        for (uri in files) {
            val authority = uri.authority ?: return null
            if (uri.scheme != "content" || authority.isBlank() || '@' in authority ||
                authority.startsWith(packageName)) return null
            val provider = packageManager.resolveContentProvider(authority, 0)
            if (provider?.applicationInfo?.uid == Process.myUid()) return null
            if (checkUriPermission(uri, Process.myPid(), Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED) return null
        }
        return files
    }

    private fun handleIntent(intent: Intent?) {
        voiceSearch?.cancel()
        if (intent?.component?.className == "$packageName.ImportPlugin") {
            val files = runCatching { pluginFiles(intent) }.getOrNull()
            model.pluginImport.receive(files.orEmpty(), inferType = files != null && intent.type == null)
            return
        }
        if (intent?.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
            // Only bounded text may cross the exported alias. Never accept a
            // caller-supplied media URI, identifier or playback extras.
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
                    val ids = model.library.selectionIds(TrackSelection(query = query), limit = 80)
                    val rows = model.library.availableByIds(ids)
                    val track = ids.mapNotNull(rows::get)
                        .filter { it.uri.startsWith("content://") && !it.id.startsWith("plugin:") }
                        .maxByOrNull {
                            (if (it.title.equals(query, true)) 4 else 0) +
                                (if (it.artist.equals(artist, true)) 2 else 0) +
                                (if (it.album.equals(album, true)) 1 else 0)
                        }
                    if (track == null) model.showMessage(R.string.no_results)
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
        const val UI_STATE_VERSION = 3
    }
}
