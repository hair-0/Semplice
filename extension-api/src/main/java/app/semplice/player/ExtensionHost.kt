package app.semplice.player

import android.app.Application
import android.net.Uri
import app.semplice.player.ai.*
import app.semplice.player.data.*
import app.semplice.player.downloads.DownloadTask
import app.semplice.player.info.MusicInfoRepository
import app.semplice.player.library.*
import app.semplice.player.playback.*
import app.semplice.player.plugins.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*

internal data class WriteGrant(val uri: Uri? = null)
internal enum class AiApplied { LOCAL, FILE, LOCAL_ONLY }
@kotlinx.serialization.Serializable
internal data class CoverTarget(val id: String, val uri: String?, val revision: Long, val artwork: String?)

/** Services exposed to bundled, reviewed extensions. No activity or database handle. */
internal interface ExtensionHost {
    val applicationContext: Application
    val storage: ExtensionStorage
    val library: LibraryRepository
    val covers: CoverCache
    val biliArtwork: BiliArtwork
    val lyrics: LyricsStore
    val musicInfo: MusicInfoRepository
    val aiTools: AiLibraryTools
    val changeJournal: ChangeJournal
    val aiEnabled: StateFlow<Boolean>
    val workflow: WorkflowRunner
    val settings: StateFlow<AppSettings>
    val pluginDownloads: StateFlow<List<DownloadTask>>
    val youtube: PluginSearchProvider
    val youtubeBrowser: SourceBrowser
    val biliBrowser: SourceBrowser
    val pendingBiliInput: MutableStateFlow<String?>
    val searchHistoryCount: Flow<Int>
    val languages: SongLanguages
    val lyricLookup: DirectLyrics

    fun setInfoEnabled(value: Boolean): Job
    fun allowInfoNetwork(value: Boolean): Job
    fun clearInfoCache(): Job
    fun setAiEnabled(enabled: Boolean): Job
    suspend fun coverTarget(id: String): CoverTarget
    suspend fun savePickedCover(target: CoverTarget, image: ByteArray, write: Boolean,
        authorize: suspend (MetadataResult) -> WriteGrant?, automatic: Boolean = false,
        validate: suspend () -> Unit = {}): AiApplied
    suspend fun applyAiChange(original: Track, candidate: MusicCandidate, writeBack: Boolean = false,
        authorize: suspend (MetadataResult) -> WriteGrant? = { null },
        coverBytes: (suspend (String) -> ByteArray)? = null, textFields: Set<String>? = null,
        validate: suspend () -> Unit = {}, replacement: CoverTarget? = null): AiApplied
    fun rememberYoutubeQuery(query: String): Job
    fun searchHistory(source: String): Flow<List<SearchRecord>>
    suspend fun clearSearchHistory()
    fun searchBilibili(input: String)
    fun deleteSearchHistory(provider: String, keys: Set<String>): Job
    fun groups(filter: TrackFilter): StateFlow<List<LibraryGroup>>
    fun play(track: Track, selection: TrackSelection? = null)
    fun biliAction(track: PluginTrack, action: BiliAction)
    suspend fun findTrackLyrics(track: Track): List<LyricLine>?
    suspend fun directLyricMatch(track: Track): MatchedLyrics?
    suspend fun findTrackLyricMatch(track: Track): MatchedLyrics?
    suspend fun saveTrackDraft(id: String, lines: List<LyricLine>, baseline: LyricBaseline? = null,
        localOnly: Boolean = false): Boolean
    suspend fun transcribeTrack(track: Track, destination: String): List<LyricLine>
    suspend fun publishedLyrics(id: String, title: String, source: List<LyricLine>, track: Track? = null): PublishedResult
    suspend fun applyDirectLyrics(id: String, text: String)
    fun editVisual(change: (VisualStyle) -> VisualStyle): Job
    fun setLyricSource(source: String, enabled: Boolean): Job
    fun recordingDetails(id: String): Flow<RecordingDetails?>
    fun showMessage(message: Int)
    suspend fun exportSongLanguage(id: String, title: String, mode: SongTextMode, out: Uri? = null): Boolean
    suspend fun applyPublishedTranslation(id: String, title: String, source: List<LyricLine>,
        existing: List<String>, candidate: PublishedTranslation, replace: Set<Int>): List<String>
    suspend fun translateSong(id: String, title: String, target: TextLanguage, destination: String,
        includeTitle: Boolean, original: List<LyricLine>, existing: List<String>, includeLyrics: Boolean = true)
    suspend fun createReviewedPlaylist(name: String, preview: List<Track>)
}
