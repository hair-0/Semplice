package app.semplice.player

import app.semplice.player.info.MusicInfoRepository
import android.app.Application
import app.semplice.player.plugins.*
import app.semplice.player.script.ScriptHost
import app.semplice.player.playback.DesktopLyricPreferences
import android.content.Context
import androidx.room.Room
import app.semplice.player.ai.AiProfiles
import app.semplice.player.ai.PublicMusicLookup
import app.semplice.player.ai.deleteInterruptedTranscriptions
import app.semplice.player.ai.AiLibraryTools
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.data.LibraryMigration
import app.semplice.player.data.HistoryAndFavoritesMigration
import app.semplice.player.data.ManualLibraryMigration
import app.semplice.player.data.ReliabilityMigration
import app.semplice.player.data.InfoMigration
import app.semplice.player.data.LanguageMigration
import app.semplice.player.library.LanguageIndex
import app.semplice.player.data.WorkflowMigration
import app.semplice.player.data.RecordingDetailsMigration
import app.semplice.player.data.ConfigArchive
import app.semplice.player.data.LocalLog
import app.semplice.player.data.SettingsRepository
import app.semplice.player.data.ThemeImages
import app.semplice.player.downloads.DownloadRepository
import app.semplice.player.library.LibraryHealth
import app.semplice.player.data.LibraryFeaturesMigration
import app.semplice.player.data.PreservePlaylistsMigration
import app.semplice.player.data.RestorePlaylistTablesMigration
import app.semplice.player.data.EpsilonMigration
import app.semplice.player.launcher.LauncherIcons
import app.semplice.player.library.CoverCache
import app.semplice.player.library.FileTags
import app.semplice.player.library.OriginalBackups
import app.semplice.player.data.LocalInsights
import app.semplice.player.data.ListeningDay
import app.semplice.player.library.LibraryRepository
import app.semplice.player.playback.AlarmPlan
import app.semplice.player.playback.ResumeStore
import app.semplice.player.playback.SessionAudioEffects
import app.semplice.player.playback.PlaybackHistory
import app.semplice.player.playback.SleepTimer
import app.semplice.player.playback.SongLanguages
import app.semplice.player.playback.LyricsStore
import app.semplice.player.plugins.PluginSearchRegistry
import app.semplice.player.plugins.PublicSabr
import app.semplice.player.downloads.CommonsAudio
import app.semplice.player.plugins.DirectLyrics
import app.semplice.player.plugins.BiliArtwork
import app.semplice.player.plugins.SearchPageCache
import app.semplice.player.plugins.SavedSearchPages
import app.semplice.player.sources.CatalogRepository
import app.semplice.player.updates.AppUpdateCoordinator
import app.semplice.player.updates.GitHubReleases
import app.semplice.player.widget.WidgetPlayback
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class SempliceApplication : Application(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder().build()

    private val lazyGraph = lazy { AppGraph(this) }
    val graph by lazyGraph

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && lazyGraph.isInitialized()) {
            graph.themeImages.trimMemory()
            graph.covers.trimMemory()
            graph.scripts.trimMemory()
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(app.semplice.player.playback.DesktopVisibility)
    }
}

val Context.sempliceGraph: AppGraph get() = (applicationContext as SempliceApplication).graph

class AppGraph(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    init {
        val processStartMs = System.currentTimeMillis()
        scope.launch { deleteInterruptedTranscriptions(app, processStartMs) }
    }
    val db = Room.databaseBuilder(app, SempliceDatabase::class.java, "semplice.db")
        .addMigrations(LibraryMigration, HistoryAndFavoritesMigration, ManualLibraryMigration, RecordingDetailsMigration, WorkflowMigration, ReliabilityMigration, InfoMigration, LanguageMigration, EpsilonMigration,
            LibraryFeaturesMigration, PreservePlaylistsMigration, RestorePlaylistTablesMigration).build()
    internal val diagnostics = LocalLog(app)
    @Volatile internal var lastStreamFailure: app.semplice.player.playback.StreamFailure? = null
    internal val scripts = ScriptHost(app)
    val settings = SettingsRepository(app)
    internal val themeImages = ThemeImages(app, settings)
    internal val launcherIcons = LauncherIcons(app, settings)
    internal val updates by lazy {
        AppUpdateCoordinator(app, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), GitHubReleases())
    }
    val library = LibraryRepository(app, db)
    internal val health by lazy { LibraryHealth(app, this, scope) }
    internal val originalBackups = OriginalBackups(app)
    val covers = CoverCache(app)
    internal val fileTags = FileTags(app, originalBackups::audio).also { tags ->
        tags.onCommitted = { state ->
            library.commitFile(state)
            // On restart finish the file commit, but never remove a more recent local image.
            if (state.coverStamp != null && covers.localStamp(state.id) == state.coverStamp) {
                covers.clearOverride(state.id)
                covers.updateSource(state.id, null)
            }
            covers.invalidate(state.id)
        }
    }
    internal val effects by lazy { SessionAudioEffects(app) }
    internal val sleep = SleepTimer(app)
    internal val insights = LocalInsights(app, db)
    init { scope.launch { insights.consume { diagnostics.event("statistics", "storage") } } }
    internal fun recordListening(row: ListeningDay, start: Long, end: Long, zone: java.time.ZoneId) {
        insights.record(row, start, end, zone, scripts.has("listening-statistics", "statistics"))
    }
    val resume = ResumeStore(db.resume(), scope)
    internal val history by lazy { PlaybackHistory(db.history(), scope) { settings.settings.first().recordHistory } }
    internal val desktopLyrics = DesktopLyricPreferences(app)
    internal val lyrics = LyricsStore(app, library::grantedTreeDocument, originalBackups::sidecar) { id ->
        library.track(id)?.uri?.let(android.net.Uri::parse)
    }
    internal val languages = SongLanguages(app, lyrics::companionLanguage)
    internal val languageIndex = LanguageIndex(db, library, languages, lyrics).also { it.start(scope) }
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
    private val searchCacheDir = java.io.File(app.cacheDir, "search-previews")
    internal val biliPacer = SearchPageCache(SavedSearchPages(searchCacheDir, "bilibili"))
    internal val youtubePacer = SearchPageCache(SavedSearchPages(searchCacheDir, "youtube"))
    internal val bilibili = ScriptSource(BILI_ID, scripts)
    internal val biliArtwork by lazy { BiliArtwork(scripts) }
    internal val commonsAudio = CommonsAudio()
    internal val publicAudio = PublicSabr(app)
    internal val youtube = ScriptSource(YOUTUBE_ID, scripts)
    internal fun pluginHttp(audio: PluginAudio, grant: String) = scripts.mediaClient(audio, grant)
    val pluginSearch = PluginSearchRegistry(dynamicIds = {
        scripts.store.installed.value.mapNotNullTo(mutableSetOf()) { p ->
            p.manifest.id.takeIf { "stream" in p.manifest.capabilities && scripts.store.allowed(it, p.digest, "network") }
        }
    }, dynamic = scripts::provider)
    internal val lyricLookup by lazy { DirectLyrics(scripts) }
    internal val aiTools by lazy { AiLibraryTools(AiProfiles(app), PublicMusicLookup()) }
    internal val musicInfo by lazy { MusicInfoRepository(app, db, settings) }
    internal val archive by lazy { ConfigArchive(app, settings, themeImages, aiTools.profiles, effects, musicInfo) }
    private val recoveryGate = kotlinx.coroutines.sync.Mutex()
    internal fun recoverPendingWrites() {
        scope.launch {
            if (!recoveryGate.tryLock()) return@launch
            try {
                val tasks = listOf<Pair<String, suspend () -> Unit>>(
                    "metadata" to { fileTags.discardPreparations() },
                    "lyrics" to { lyrics.recoverWrites() },
                    "configuration" to { archive.recover() },
                )
                for ((module, action) in tasks) try { action() }
                catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                catch (_: Exception) { diagnostics.event(module, "recovery_pending") }
            } finally { recoveryGate.unlock() }
        }
    }
    init {
        AlarmPlan.discardRemovedTarget(app)
        recoverPendingWrites()
        scope.launch { WidgetPlayback.watchShortcuts(app) }
    }
}
