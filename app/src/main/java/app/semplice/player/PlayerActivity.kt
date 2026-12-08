package app.semplice.player

import android.content.Intent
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
        enableEdgeToEdge()
        if (restored == null) {
            handleIntent(intent)
            model.checkStartupUpdate()
        }
        setContent { SempliceApp(model, playerRequests) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(UI_STATE_KEY, UI_STATE_VERSION)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        if (savedInstanceState.getInt(UI_STATE_KEY) == UI_STATE_VERSION) super.onRestoreInstanceState(savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        model.onVisible()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == PlaybackService.OPEN_PLAYER) playerRequests.value += 1
    }

    private companion object {
        const val UI_STATE_KEY = "app.semplice.player.uiStateVersion"
        const val UI_STATE_VERSION = 2
    }
}
