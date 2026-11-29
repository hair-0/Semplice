package app.semplice.player

import android.app.Application
import android.content.Context
import androidx.room.Room
import app.semplice.player.ai.AiPlaylistAdvisor
import app.semplice.player.ai.UnavailableAiPlaylistAdvisor
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.data.SettingsRepository
import app.semplice.player.downloads.DownloadRepository
import app.semplice.player.library.CoverCache
import app.semplice.player.library.LibraryRepository
import app.semplice.player.playback.ResumeStore
import app.semplice.player.sources.CatalogRepository
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

class SempliceApplication : Application() {
    val graph by lazy { AppGraph(this) }
}

val Context.sempliceGraph: AppGraph get() = (applicationContext as SempliceApplication).graph

class AppGraph(app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val db = Room.databaseBuilder(app, SempliceDatabase::class.java, "semplice.db").build()
    val settings = SettingsRepository(app)
    val library = LibraryRepository(app, db, scope)
    val covers = CoverCache(app)
    val resume = ResumeStore(db.resume(), scope)
    val http by lazy {
        OkHttpClient.Builder()
            .followSslRedirects(false)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.MINUTES)
            .addNetworkInterceptor { chain ->
                val original = chain.request()
                if (!original.url.isHttps || original.url.username.isNotEmpty() || original.url.password.isNotEmpty()) {
                    throw IOException("Only HTTPS without URL credentials is supported")
                }
                chain.proceed(original.newBuilder()
                    .header("User-Agent", "SempliceAndroid/0.1 (local music player)")
                    .build())
            }
            .build()
    }
    val catalog by lazy { CatalogRepository(app, db, http) }
    val downloads by lazy { DownloadRepository(app, db) }
    val ai: AiPlaylistAdvisor = UnavailableAiPlaylistAdvisor
}
