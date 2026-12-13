package app.semplice.player.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import app.semplice.player.PlayerActivity

/** Android can finish a task rooted in a disabled alias even with DONT_KILL_APP. */
class LegacyLauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only the player reconciles aliases. It can start even when MainActivity
        // is disabled, and no external extras or URI permissions are forwarded.
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        finish()
    }
}
