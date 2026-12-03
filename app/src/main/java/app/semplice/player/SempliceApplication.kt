package app.semplice.player

import android.app.Application
import android.content.Context
import androidx.room.Room
import app.semplice.player.ai.AiPlaylistAdvisor
import app.semplice.player.ai.AiProfiles
import app.semplice.player.ai.PublicMusicLookup
import app.semplice.player.ai.AiChange
import app.semplice.player.ai.MusicCandidate
import app.semplice.player.ai.deleteInterruptedTranscriptions
import app.semplice.player.library.TrackTags
import app.semplice.player.plugins.NeteaseProvider
import app.semplice.player.plugins.neteaseMediaClient
import app.semplice.player.plugins.neteasePage
import app.semplice.player.ai.AiLibraryTools
import app.semplice.player.ai.UnavailableAiPlaylistAdvisor
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.data.LibraryMigration
import app.semplice.player.data.HistoryAndFavoritesMigration
import app.semplice.player.data.ManualLibraryMigration
import app.semplice.player.data.RecordingDetailsMigration
import app.semplice.player.data.SettingsRepository
import app.semplice.player.data.ThemeImages
import app.semplice.player.downloads.DownloadRepository
import app.semplice.player.launcher.LauncherIcons
import app.semplice.player.library.CoverCache
import app.semplice.player.library.FileTags
import app.semplice.player.library.LibraryRepository
import app.semplice.player.playback.ResumeStore
import app.semplice.player.playback.SessionAudioEffects
import app.semplice.player.playback.PlaybackHistory
import app.semplice.player.playback.LyricsStore
import app.semplice.player.plugins.PluginSearchRegistry
import app.semplice.player.plugins.BilibiliProvider
import app.semplice.player.plugins.BiliArtwork
import app.semplice.player.plugins.BiliSearchPacer
import app.semplice.player.plugins.biliMediaClient
import app.semplice.player.sources.CatalogRepository
import app.semplice.player.updates.AppUpdateCoordinator
import app.semplice.player.updates.GitHubReleases
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class SempliceApplication : Application() {
    val graph by lazy { AppGraph(this) }
}

val Context.sempliceGraph: AppGraph get() = (applicationContext as SempliceApplication).graph

class AppGraph(app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    init {
        val processStartMs = System.currentTimeMillis()
        scope.launch { deleteInterruptedTranscriptions(app, processStartMs) }
    }
    val db = Room.databaseBuilder(app, SempliceDatabase::class.java, "semplice.db")
        .addMigrations(LibraryMigration, HistoryAndFavoritesMigration, ManualLibraryMigration, RecordingDetailsMigration).build()
    val settings = SettingsRepository(app)
    internal val themeImages = ThemeImages(app, settings)
    internal val launcherIcons = LauncherIcons(app, settings)
    internal val updates by lazy {
        AppUpdateCoordinator(app, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), GitHubReleases())
    }
    val library = LibraryRepository(app, db)
    internal val fileTags = FileTags(app)
    val covers = CoverCache(app)
    internal val effects by lazy { SessionAudioEffects(app) }
    val resume = ResumeStore(db.resume(), scope)
    internal val history by lazy { PlaybackHistory(db.history(), scope) }
    internal val lyrics = LyricsStore(app)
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
    val downloads by lazy { DownloadRepository(app, db, library) }
    internal val biliPacer = BiliSearchPacer()
    internal val bilibili = BilibiliProvider(isEnabled = { settings.settings.first().bilibiliEnabled })
    internal val biliArtwork by lazy { BiliArtwork() }
    internal val pluginHttp by lazy { biliMediaClient() }
    internal val netease = NeteaseProvider(isEnabled = { settings.settings.first().neteaseEnabled })
    internal val neteaseHttp by lazy { neteaseMediaClient() }
    val pluginSearch = PluginSearchRegistry(listOf(bilibili, netease))
    internal val aiTools by lazy {
        AiLibraryTools(AiProfiles(app), PublicMusicLookup(secondaryMetadata = { track ->
            if (!settings.settings.first().neteaseEnabled) emptyList()
            else netease.search(track.title, 1).results.map {
                val tags = TrackTags(it.title, it.artist, it.album)
                MusicCandidate(tags, it.durationMs, neteasePage(it.sourceId).toString(),
                    AiChange.Metadata(tags, it.releaseYear, it.trackNumber), it.album)
            }
        }))
    }
    val ai: AiPlaylistAdvisor = UnavailableAiPlaylistAdvisor
}
