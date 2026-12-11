package app.semplice.player

import android.app.ActivityManager.TaskDescription
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import app.semplice.player.design.SempliceApp
import app.semplice.player.playback.PlaybackService
import kotlinx.coroutines.flow.MutableStateFlow

class PlayerActivity : AppCompatActivity() {
    private val model: MainViewModel by viewModels()
    private val playerRequests = MutableStateFlow(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        // v1 saved UI state contains retired tab/category enum values. Do not restore
        // that transient state over v2 navigation. Room and DataStore are unchanged.
        val restored = savedInstanceState?.takeIf { it.getInt(UI_STATE_KEY) == UI_STATE_VERSION }
        super.onCreate(restored)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        @Suppress("DEPRECATION")
        setTaskDescription(TaskDescription(getString(R.string.app_name), if (night) R.mipmap.ic_launcher_dark else R.mipmap.ic_launcher))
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
