package app.semplice.player.design

import app.semplice.player.data.ShareMode
import app.semplice.player.data.BackgroundSource
import app.semplice.player.data.resolvePage
import app.semplice.player.data.ThemePack
import app.semplice.player.data.StylePage
import androidx.compose.ui.graphics.luminance
import app.semplice.player.data.DiscoverModule
import app.semplice.player.data.PlayerLayout
import androidx.compose.animation.animateColorAsState
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import app.semplice.player.design.ScriptText as Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.State
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.softwareBlur
import app.semplice.player.library.CoverCache
import app.semplice.player.library.Track
import app.semplice.player.plugins.onlineMediaId
import app.semplice.player.script.ScriptRegistry
import kotlinx.coroutines.CancellationException
import app.semplice.player.playback.LyricSheet
import app.semplice.player.playback.NowPlaying
import app.semplice.player.playback.PlaybackClient
import app.semplice.player.playback.QueueSong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PlayerPalette(val ink: Color, val secondary: Color, val accent: Color) {
    fun forRegion(light: Boolean?): PlayerPalette {
        if (light == null || light == (ink == Color.Black)) return this
        val contrast = if (light) Color.Black else Color.White
        return PlayerPalette(contrast, contrast, contrast)
    }
}

@Composable
internal fun FullPlayer(model: MainViewModel, now: NowPlaying, onQueue: () -> Unit,
    onClose: () -> Unit, onMetadata: (QueueSong) -> Unit) {
    val context = LocalContext.current
    val light = MaterialTheme.colors.isLight
    val song = now.song
    if (song == null) {
        SideEffect { updateSystemBars(context, light) }
        Column(Modifier.statusBarsPadding()) {
            TopLine(stringResource(R.string.now_playing), onClose)
            EmptyScene(Glyph.Music, stringResource(R.string.empty_queue))
        }
        return
    }
    val trackFlow = remember(song.id) { if (song.id.startsWith("plugin:")) flowOf<Track?>(null) else model.library.observeTrack(song.id) }
    val observedTrack by trackFlow.collectAsStateWithLifecycle(initialValue = null)
    // A new Flow can be collected a frame after the queue moves. Never share or edit the previous URI.
    val track = observedTrack?.takeIf { it.id == song.id }
    val favoriteIds by model.favorites.collectAsStateWithLifecycle()
    val rev by model.lyricRevision.collectAsStateWithLifecycle()
    val cover = playerArtwork(model, song, track)
    val settings = LocalStyleSettings.current
    val appearance = settings.visual
    val pack = if (light) ThemePack.LIGHT else ThemePack.DARK
    val backdrop = settings.snapshot().resolvePage(StylePage.PLAYER, pack)
    val immersive = appearance.playerLayout == PlayerLayout.IMMERSIVE
    val minimal = appearance.playerLayout == PlayerLayout.MINIMAL
    val artBackdrop = cover != null && backdrop.source == BackgroundSource.COVER
    // A delayed or absent cover must not change the chosen source or reveal the global photo.
    val solid = when {
        backdrop.source == BackgroundSource.SOLID -> backdrop.solid?.let(::Color) ?: MaterialTheme.colors.background
        backdrop.source == BackgroundSource.COVER && cover == null -> MaterialTheme.colors.background
        else -> null
    }
    val photo = photoInk(model.themeImages, backdrop.wallpaper, MaterialTheme.colors.background)
    val lightSurface = when {
        photo != null -> photo.light
        artBackdrop -> false
        solid != null -> solid.luminance() > .179f
        else -> light
    }
    SideEffect { updateSystemBars(context, photo?.topLight ?: lightSurface) }
    val ink = when {
        artBackdrop -> Color(0xFFF7F5F2)
        lightSurface -> Color.Black
        else -> Color.White
    }
    val accent = artworkAccent(cover, lightSurface)
    val worst = photo?.worst ?: solid?.luminance()
    val sampled = if (worst == null || contrastRatio(accent.luminance(), worst) >= 4.5f &&
        (accent.luminance() < worst) == lightSurface) accent else ink
    val palette = PlayerPalette(ink, if (worst == null) ink.copy(alpha = .74f) else ink, sampled)
    val navigation = palette.forRegion(photo?.topLight)
    val controls = palette.forRegion(photo?.bottomLight)
    val media = remember(song.id, song.sourcePart, settings) { settings.playerSource(song) }
    val source = stringResource(media?.entry?.id?.label ?:
        if (song.id.startsWith("plugin:")) R.string.zeta_stream else R.string.player_local_source)
    val useLyrics = settings.supports(DiscoverModule.LYRICS, Capability.LYRICS)
    var lookup by rememberSaveable(song.id, useLyrics) { mutableStateOf(false) }
    if (lookup && useLyrics) extensionPanels.DirectLyricsDialog(model, song.id, song.title, song.artist, now.durationMs) { lookup = false }
    var showEffects by rememberSaveable { mutableStateOf(false) }
    var openComments by rememberSaveable(song.entryId, media?.url) { mutableStateOf(false) }
    if (openComments && media != null) media.comments?.invoke(model, media.url) { openComments = false }
    val chooseCover = coverPicker(model, song.id)
    // Switching layouts can remove the immersive lyrics thumbnail while its settings are open.
    var choosingAppearance by rememberSaveable { mutableStateOf(false) }
    val configureCover: () -> Unit = { choosingAppearance = true }
    if (choosingAppearance) CoverAppearancePanel(model) { choosingAppearance = false }
    val shareLabel = stringResource(R.string.player_share)
    val mode = LocalStyleSettings.current.shareMode
    var shareMenu by remember(song.id) { mutableStateOf(false) }
    val url = media?.url
    val fileUri = track?.uri?.let(android.net.Uri::parse)?.takeIf { it.scheme == "content" }
    fun shareAs(kind: ShareMode) {
        try {
            val intent = Intent(Intent.ACTION_SEND)
            when (kind) {
                ShareMode.FILE -> {
                    val file = fileUri ?: return
                    intent.type = context.contentResolver.getType(file) ?: "audio/*"
                    intent.putExtra(Intent.EXTRA_STREAM, file)
                    intent.clipData = android.content.ClipData.newRawUri("audio", file)
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ShareMode.LINK -> intent.setType("text/plain").putExtra(Intent.EXTRA_TEXT, url ?: return)
                ShareMode.NAME -> intent.setType("text/plain").putExtra(Intent.EXTRA_TEXT, listOf(model.languages.title(song.id, song.title), song.artist)
                    .filter(String::isNotBlank).joinToString(" · "))
            }
            context.startActivity(Intent.createChooser(intent, shareLabel))
        } catch (_: SecurityException) {
            model.showMessage(if (kind == ShareMode.FILE) R.string.files_access_lost else R.string.action_failed)
        } catch (_: Exception) {
            model.showMessage(R.string.action_failed)
        } finally {
            shareMenu = false
        }
    }
    val share: () -> Unit = {
        if (mode == ShareMode.LINK && url == null || mode == ShareMode.FILE && fileUri == null) shareMenu = true else shareAs(mode)
    }
    if (shareMenu) DetailPanel(shareLabel, { shareMenu = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            PanelRow(stringResource(R.string.share_name), glyph = Glyph.Tag) { shareAs(ShareMode.NAME) }
            if (url != null) PanelRow(stringResource(R.string.share_link), glyph = Glyph.External) { shareAs(ShareMode.LINK) }
            if (fileUri != null) PanelRow(stringResource(R.string.share_file), glyph = Glyph.Music) { shareAs(ShareMode.FILE) }
        }
    }
    var lyricTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = lyricTarget
        lyricTarget = null
        if (id != null && uri != null) model.importLyrics(id, uri)
    }
    val chooseLyrics: () -> Unit = { lyricTarget = song.id; pick.launch(arrayOf("*/*")) }
    val loadedLyrics = key(song.id, track?.uri, rev) {
        val loaded by produceState<LyricSheet?>(null) {
            value = model.lyrics.load(song.id, model.library.grantedTreeDocument(song.id))
        }
        loaded
    }
    val originalLyrics = loadedLyrics ?: LyricSheet()
    val languageRevision by model.languages.revision.collectAsStateWithLifecycle()
    val lyrics = key(song.entryId) {
        produceState(originalLyrics, originalLyrics, song.id, song.title, languageRevision) {
            value = model.languages.sheet(song.id, song.title, originalLyrics)
        }.value
    }
    var choosingLanguage by rememberSaveable(song.id) { mutableStateOf(false) }
    if (choosingLanguage) SongLanguageDialog(model, song.id, song.title) { choosingLanguage = false }
    var editor by remember(song.entryId) { mutableStateOf<LyricAction?>(null) }
    var addPlaylist by rememberSaveable(song.entryId) { mutableStateOf(false) }
    var createPlaylist by rememberSaveable(song.entryId) { mutableStateOf(false) }
    if (addPlaylist) {
        val lists by model.playlists.collectAsStateWithLifecycle()
        PlaylistPicker(lists, { addPlaylist = false }, { addPlaylist = false; createPlaylist = true }) { id ->
            model.savePlayingToPlaylist(song, id, null); addPlaylist = false
        }
    }
    if (createPlaylist) InputDialog(stringResource(R.string.new_playlist), stringResource(R.string.playlist_name),
        stringResource(R.string.save), onClose = { createPlaylist = false }, onSubmit = { model.savePlayingToPlaylist(song, null, it); createPlaylist = false })
    val locateSong = LocalLocateSong.current
    val ai by model.aiEnabled.collectAsStateWithLifecycle()
    val aiEnabled = settings.supports(DiscoverModule.AI, Capability.MODEL, ai)
    LaunchedEffect(aiEnabled) {
        if (!aiEnabled && editor != LyricAction.EDIT) editor = null
    }
    val openEditor: (LyricAction) -> Unit = { editor = it }
    // Page position belongs to this player session, independent of the track and layout.
    val pager = rememberPagerState(initialPage = 0) { 2 }
    val scope = rememberCoroutineScope()
    val position = playerClock(model.playback, now)
    val animatePages = LocalStyleSettings.current.visual.pageMotion && miniMarqueeEnabled()
    val duration = now.durationMs.takeIf { it > 0 } ?: track?.durationMs ?: 0L
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val movement = lifecycle == androidx.lifecycle.Lifecycle.State.RESUMED &&
        appearance.pageMotion && (appearance.vinylCover || appearance.spectrumEnabled) &&
        allowWallpaperMotion()
    val playing = now.showPause && !now.buffering && !now.error
    val installControls: @Composable (Dp, Boolean) -> Unit = { size, hideMode ->
        PlayerTransport(model.playback, now, controls, size, hideMode) { onQueue() }
    }
    var preview by remember(song.entryId) { mutableStateOf<Long?>(null) }
    LaunchedEffect(pager.currentPage) { preview = null }
    val tools: @Composable () -> Unit = {
        PlayerTools(model, now, song, controls, local = track != null, online = media?.download == true,
            starred = song.id in favoriteIds, imported = lyrics.imported,
            aiEnabled = aiEnabled, lyricReady = loadedLyrics != null, hasLyrics = lyrics.lines.isNotEmpty(),
            addPlaylist = { addPlaylist = true }, locate = { locateSong(song.id) },
            language = { choosingLanguage = true }, showInfo = { onMetadata(song) },
            pick = chooseLyrics,
            effects = { showEffects = true }, comments = if (media?.comments != null) ({ openComments = true }) else null,
            changeCover = chooseCover, lyricAction = openEditor,
            onlineLyrics = if (useLyrics) ({ lookup = true }) else null)
    }
    CompositionLocalProvider(LocalLyricPreview provides { preview = it }, LocalDecorativeAccent provides sampled,
        LocalPlayerPhotoHalo provides (photo?.mixed == true)) {
        Box(Modifier.fillMaxSize().testTag("full-player")) {
            when {
                artBackdrop -> key(cover) {
                    CoverBackdrop(cover, Modifier.matchParentSize().testTag("player-artwork-background"))
                }
                solid != null -> Box(Modifier.matchParentSize().background(solid).testTag(
                    if (backdrop.source == BackgroundSource.COVER) "player-cover-fallback" else "player-solid"))
            }
            BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                val availableWidth = maxWidth
                val availableHeight = maxHeight
                val wide = availableWidth > availableHeight && availableWidth >= 444.dp
                // A short landscape window cannot fit identity, the tools,
                // transport and lyrics in the right column. Reuse the empty header
                // and let the tools span both columns while retaining 48dp targets.
                val shortLandscape = wide && (availableHeight < 370.dp || availableWidth < 510.dp)
                val compact = availableHeight < 534.dp || minimal
                val gutter = if (compact) 12.dp else 16.dp
                Column(Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    PlayerNav(navigation, if (wide) null else pager, compact, gutter, onClose, share,
                        header = {
                            if (shortLandscape) PlayerIdentity(song, source, navigation, true, movement, playing && now.volume > 0f)
                        },
                        switchPage = { page -> scope.launch {
                            if (animatePages) pager.animateScrollToPage(page, animationSpec = pagerSpring())
                            else pager.scrollToPage(page)
                        } })
                    if (wide) {
                        Row(Modifier.weight(1f).widthIn(max = 1100.dp).fillMaxWidth().padding(horizontal = gutter),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.weight(1f).fillMaxHeight()) {
                                CoverSquare(configureCover, song.entryId, cover, ink, movement, playing, position, duration,
                                    Modifier.fillMaxWidth().weight(1f), wide = true)
                                PlayerSeek(model.playback, song.entryId, duration, position, controls, preview)
                            }
                            Column(Modifier.weight(1.15f).fillMaxHeight().testTag("player-controls")) {
                                if (!shortLandscape) PlayerIdentity(song, source, navigation, true, movement, playing && now.volume > 0f)
                                LyricsPane(model, song, lyrics, position, palette, chooseLyrics, { model.playback.seekTo(it) }, Modifier.weight(1f))
                                if (!shortLandscape) tools()
                                installControls(if (availableHeight < 315.dp) 48.dp else 56.dp, availableWidth < 545.dp)
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        if (shortLandscape) Box(Modifier.widthIn(max = 680.dp).padding(horizontal = gutter, vertical = 2.dp)) {
                            tools()
                        }
                    } else {
                        HorizontalPager(pager, Modifier.weight(1f).widthIn(max = if (immersive) 680.dp else 560.dp).fillMaxWidth()
                            .padding(horizontal = if (immersive) 8.dp else gutter).testTag("player-pager")
                            .deferEmptyPagerMeasure(),
                            verticalAlignment = Alignment.Top) { page ->
                            Column(Modifier.fillMaxSize()) {
                                if (page == 0) {
                                    val visible = movement && pager.currentPage == 0
                                    CoverSquare(configureCover, song.entryId, cover, ink, visible, playing, position, duration, Modifier.fillMaxWidth().weight(1f))
                                    Box(Modifier.padding(horizontal = if (immersive) gutter else 0.dp)) {
                                        PlayerIdentity(song, source, controls, compact, visible, playing && now.volume > 0f)
                                    }
                                } else {
                                    if (immersive && !compact) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        PlayerCoverPresentation(configureCover, song.entryId, cover, ink, movement, playing, position, duration,
                                            Modifier.size(48.dp).testTag("lyrics-cover"))
                                        Spacer(Modifier.width(12.dp))
                                        PlayerIdentity(song, source, navigation, true, false, false)
                                    }
                                    LyricsPane(model, song, lyrics, position, palette, chooseLyrics, { model.playback.seekTo(it) },
                                        Modifier.weight(1f).padding(horizontal = if (immersive) (gutter - 8.dp) else 0.dp))
                                }
                            }
                        }
                        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().testTag("player-controls")
                            .padding(bottom = if (compact) 8.dp else 24.dp)) {
                            Box(Modifier.padding(horizontal = gutter)) { tools() }
                            Column(Modifier.padding(horizontal = gutter)) {
                                if (now.error) PlayerErrorMessage(media, now.problem, model.playback::retry)
                                PlayerSeek(model.playback, song.entryId, duration, position, controls, preview)
                                Spacer(Modifier.height(if (compact) 4.dp else 12.dp))
                                installControls(if (compact) 56.dp else 64.dp, availableWidth < 284.dp)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showEffects) AudioEffectsDialog(model.effects) { showEffects = false }
    editor?.takeIf { it == LyricAction.EDIT || aiEnabled }?.let { action -> loadedLyrics?.let {
        val localTrack = track
        if (action == LyricAction.EDIT || localTrack == null) {
            LyricsEditor(model, now, song, localTrack, it, position, duration, action) { editor = null }
        } else {
            extensionPanels.ExploreLyricTool(model, localTrack, if (action == LyricAction.TRANSCRIBE) LibraryTask.TRANSCRIBE else LibraryTask.SEARCH,
                formatOnly = action == LyricAction.FORMAT) { editor = null }
        }
    } }
}

@Composable
internal fun playerArtwork(model: MainViewModel, song: QueueSong, track: Track?, pixels: Int = 640): Bitmap? {
    val local = track?.takeIf { it.id == song.id }
    val provider = remember(song.id) { onlineMediaId(song.id)?.providerId }
    val digest = if (provider != null) {
        val packages by ScriptRegistry.packages.collectAsStateWithLifecycle()
        packages.firstOrNull { it.manifest.id == provider && it.readyToRun && "network" in it.permissions }?.digest
    } else null
    val settings = LocalStyleSettings.current
    val artwork = remember(song.id, song.artwork, song.sourcePart, digest, settings) {
        song.artwork?.takeIf { digest != null && settings.playerSource(song) != null }
    }
    if (local == null && artwork == null) return null
    val owner = LocalLifecycleOwner.current
    val revision = key(song.id) {
        remember { model.covers.revision(song.id) }.collectAsStateWithLifecycle(0L).value
    }
    // A different entry, permission grant or file must never show the previous request's bitmap.
    return key(song.id, song.entryId, artwork, digest, local?.uri, local?.documentUri, local?.available,
        local?.dateModified, local?.size, revision, pixels) {
        produceState<Bitmap?>(null, owner) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                if (value != null) return@repeatOnLifecycle
                // One bounded retry for transient errors. A readable, untagged file only
                // needs another probe after a revision, an explicit Apply, or a resume.
                for (attempt in 0..1) {
                    val result = try {
                        when {
                            local != null && pixels >= 640 -> model.covers.loadPlayer(local, pixels)
                            local != null -> CoverCache.Read(model.covers.load(local, pixels))
                            artwork != null -> withContext(Dispatchers.IO) {
                                val bitmap = model.biliArtwork.load(artwork)
                                CoverCache.Read(bitmap, retryable = bitmap == null)
                            }
                            else -> CoverCache.Read(null)
                        }
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { CoverCache.Read(null, retryable = true) }
                    value = result.bitmap
                    if (!result.retryable || attempt > 0 || pixels < 640) break
                    delay(1_500)
                }
            }
        }.value
    }
}

@Composable
private fun CoverBackdrop(cover: Bitmap, modifier: Modifier) {
    val dark = Color(0xFF171417)
    val softened by produceState<Bitmap?>(null, cover) {
        value = if (Build.VERSION.SDK_INT < 31) withContext(Dispatchers.Default) { softwareBlur(cover, 32) } else cover
    }
    Box(modifier.background(dark)) {
        softened?.let {
            Image(it.asImageBitmap(), null, Modifier.matchParentSize().graphicsLayer {
                alpha = .65f
                scaleX = 1.15f
                scaleY = 1.15f
                clip = true
            }.then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(32.dp) else Modifier), contentScale = ContentScale.Crop)
        }
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to dark.copy(alpha = .43f), .28f to dark.copy(alpha = .24f),
            .62f to dark.copy(alpha = .59f), 1f to dark.copy(alpha = .96f))))
    }
}

@Composable
private fun CoverSquare(configure: () -> Unit, entry: String, art: Bitmap?, ink: Color, visible: Boolean,
    playing: Boolean, position: State<Long>, durationMs: Long, modifier: Modifier, wide: Boolean = false) {
    BoxWithConstraints(modifier.padding(vertical = 3.dp), contentAlignment = Alignment.Center) {
        val size = when (LocalStyleSettings.current.visual.playerLayout) {
            PlayerLayout.CLASSIC, PlayerLayout.VINYL -> minOf(if (wide) maxWidth else maxWidth * .9f, maxHeight, 560.dp)
            PlayerLayout.MINIMAL -> minOf(maxWidth * .60f, maxHeight * .83f, 320.dp)
            PlayerLayout.IMMERSIVE -> minOf(maxWidth, maxHeight, 680.dp)
        }
        PlayerCoverPresentation(configure, entry, art, ink, visible, playing, position, durationMs, Modifier.size(size).testTag("player-cover"))
    }
}

@Composable
private fun PlayerIdentity(song: QueueSong, source: String, colors: PlayerPalette, compact: Boolean,
    visible: Boolean, audible: Boolean) {
    val style = LocalStyleSettings.current.visual
    val minimal = style.playerLayout == PlayerLayout.MINIMAL
    Box(Modifier.fillMaxWidth().testTag("player-heading")) {
        if (visible && style.spectrumEnabled) key(song.entryId) {
            SpectrumBackdrop(audible, style.spectrumStyle, style.spectrumOpacity, colors.ink, colors.accent, Modifier.matchParentSize())
        }
        Column(Modifier.fillMaxWidth().heightIn(min = if (compact) 45.dp else 91.dp).padding(top = 4.dp),
            horizontalAlignment = if (minimal) Alignment.CenterHorizontally else Alignment.Start) {
            Text(songTitle(song.id, song.title).ifBlank { stringResource(R.string.unknown_title) }, color = colors.ink,
                style = if (compact) MaterialTheme.typography.h6 else MaterialTheme.typography.h5,
                fontWeight = FontWeight.Bold, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (minimal) Arrangement.Center else Arrangement.Start) {
                Text(song.artist.ifBlank { stringResource(R.string.unknown_artist) }, Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.body2, color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (song.album.isNotBlank()) {
                    Text(" · ", color = colors.secondary)
                    Text(song.album, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.body2, color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!minimal) Text(source, Modifier.padding(start = 6.dp).clip(RoundedCornerShape(6.dp))
                    .background(colors.ink.copy(alpha = .12f)).padding(horizontal = 6.dp, vertical = 1.dp),
                    color = colors.ink, style = MaterialTheme.typography.caption, maxLines = 1)
            }
        }
    }
}

@Composable
private fun PlayerNav(colors: PlayerPalette, pager: PagerState?, compact: Boolean, gutter: Dp, back: () -> Unit,
    share: () -> Unit, header: @Composable () -> Unit, switchPage: (Int) -> Unit) {
    Row(Modifier.widthIn(max = if (pager == null) 1100.dp else 560.dp).fillMaxWidth().heightIn(min = if (compact) 44.dp else 52.dp)
        .padding(horizontal = gutter).testTag("player-nav"),
        verticalAlignment = Alignment.CenterVertically) {
        GlyphButton(Glyph.Forward, stringResource(R.string.close_player), back,
            modifier = Modifier.rotate(180f).testTag("close-full-player"), tint = colors.ink)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (pager == null) header() else {
                val form = if (compact) 54.dp else 58.dp
                val labels = listOf(R.string.player_cover, R.string.player_lyrics)
                Box(Modifier.width(form * 2 + 1.dp).height(44.dp)) {
                    Row(Modifier.fillMaxSize().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                        labels.forEachIndexed { index, label ->
                            if (index > 0) Box(Modifier.width(1.dp).height(12.dp).background(colors.secondary.copy(alpha = .4f)))
                            val selected = pager.currentPage == index
                            Box(Modifier.weight(1f).fillMaxHeight().glassTab(selected) { switchPage(index) }
                                .testTag(if (index == 0) "player-tab-cover" else "player-tab-lyrics"), contentAlignment = Alignment.Center) {
                                Text(stringResource(label), color = if (selected) colors.ink else colors.secondary,
                                    style = MaterialTheme.typography.body2, fontWeight = FontWeight.Medium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Box(Modifier.align(Alignment.BottomStart).offset {
                        val fraction = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                        IntOffset(((form - 20.dp) / 2 + (form + 1.dp) * fraction).roundToPx(), 0)
                    }
                        .padding(bottom = 3.dp).size(20.dp, 2.5.dp).background(colors.accent, CircleShape))
                }
            }
        }
        GlyphButton(Glyph.Share, stringResource(R.string.player_share), share, Modifier.size(48.dp).testTag("player-share"), tint = colors.ink)
    }
}

@Composable
private fun LyricsPane(model: MainViewModel, song: QueueSong, lyrics: LyricSheet, position: State<Long>, palette: PlayerPalette,
    pick: () -> Unit, seek: (Long) -> Unit, modifier: Modifier) {
    val page = app.semplice.player.data.StylePage.LYRICS
    val style = LocalStyleSettings.current
    val dark = !MaterialTheme.colors.isLight
    val pack = if (dark) app.semplice.player.data.ThemePack.DARK else app.semplice.player.data.ThemePack.LIGHT
    androidx.compose.runtime.CompositionLocalProvider(LocalStylePage provides page) {
        Box(modifier.fillMaxWidth().testTag("player-lyrics-pane")) {
            val lyricsBackground = style.snapshot().resolvePage(page, pack)
            val separate = !lyricsBackground.inherited
            if (separate) Wallpaper(model.themeImages, lyricsBackground.wallpaper, dark, Modifier.matchParentSize())
            val photo = if (separate) photoInk(model.themeImages, lyricsBackground.wallpaper,
                MaterialTheme.colors.background) else null
            val ink = when {
                !separate -> palette.secondary
                photo != null -> if (photo.light) Color.Black else Color.White
                else -> MaterialTheme.colors.onBackground.copy(alpha = .74f)
            }
            val accent = if (separate) readableGlyph(palette.accent, photo?.light ?: !dark,
                style.visual.contrastMode) else palette.accent
            val halo = if (separate) photo?.mixed == true else LocalPlayerPhotoHalo.current
            CompositionLocalProvider(LocalPlayerPhotoHalo provides halo) {
                key(song.entryId) {
                    LyricPanel(model, song.id, song.title, lyrics, position, ink, accent, pick, seek)
                }
            }
        }
    }
}

@Composable
internal fun playerClock(playback: PlaybackClient, now: NowPlaying): State<Long> {
    val owner = LocalLifecycleOwner.current
    return produceState(playback.positionMs(), playback, now.song?.entryId, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            playback.positionChanges.collectLatest {
                value = playback.positionMs()
                while (playback.isAdvancing) {
                    delay(100L)
                    value = playback.positionMs()
                }
            }
        }
    }
}

@Composable
private fun PlayerSeek(playback: PlaybackClient, id: String, duration: Long, clock: State<Long>, colors: PlayerPalette, preview: Long?) {
    var dragging by remember(id) { mutableStateOf(false) }
    var target by remember(id) { mutableFloatStateOf(0f) }
    var localPosition by remember(id) { mutableLongStateOf(-1) }
    // Ignore stale position samples arriving between a user seek and its acknowledgement.
    LaunchedEffect(localPosition) {
        val expected = localPosition
        if (expected >= 0L) {
            kotlinx.coroutines.withTimeoutOrNull(900L) {
                androidx.compose.runtime.snapshotFlow { clock.value }.first { kotlin.math.abs(it - expected) <= 600L }
            }
            if (localPosition == expected) localPosition = -1L
        }
    }
    val position = if (dragging) target.toLong() else localPosition.takeIf { it >= 0 } ?: clock.value
    val displayed = if (duration > 0) position.coerceIn(0, duration) else position.coerceAtLeast(0)
    val style = LocalStyleSettings.current.visual
    val seekStyle = style.seekStyle
    val label = stringResource(R.string.seek)
    val halo = LocalPlayerPhotoHalo.current
    Box(Modifier.fillMaxWidth().testTag("player-seek-container")) {
        Canvas(Modifier.matchParentSize()) {
            val fraction = if (duration > 0) displayed.toFloat() / duration else 0f
            val y = size.height / 2
            val cap = 10.dp.toPx().coerceAtMost(size.width / 2)
            val start = Offset(cap, y)
            val end = Offset((size.width - cap).coerceAtLeast(cap), y)
            val cursor = Offset(start.x + (end.x - start.x) * fraction, y)
            val stroke = style.seekThickness.dp.toPx()
            if (halo) {
                val edge = if (colors.ink == Color.Black) Color.White else Color.Black
                drawLine(edge.copy(alpha = .48f), start, end, stroke + 1.5.dp.toPx(), StrokeCap.Round)
            }
            if (cursor.x < end.x) {
                drawLine(colors.ink.copy(alpha = if (halo) .54f else .34f), cursor, end, strokeWidth = stroke, cap = StrokeCap.Round)
            }
            if (displayed > 0 && seekStyle == 2) {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(start.x, y)
                    var x = start.x
                    while (x < cursor.x) {
                        x = (x + 2.dp.toPx()).coerceAtMost(cursor.x)
                        val envelope = ((cursor.x - x) / 6.dp.toPx()).coerceIn(0f, 1f)
                        lineTo(x, y + kotlin.math.sin((x - start.x) / 3.dp.toPx()) * 2.5.dp.toPx() * envelope)
                    }
                }
                drawPath(path, colors.accent, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            } else if (displayed > 0) drawLine(colors.accent, start, cursor, strokeWidth = stroke, cap = StrokeCap.Round)
            if (!dragging && preview != null && duration > 0) {
                val x = start.x + (end.x - start.x) * (preview.toFloat() / duration).coerceIn(0f, 1f)
                val marker = androidx.compose.ui.graphics.lerp(colors.accent, Color.White, .50f)
                drawLine(marker, Offset(x, y - 8.dp.toPx()), Offset(x, y + 8.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
            }
            if (duration > 0) drawCircle(colors.ink, radius = maxOf(6.dp.toPx(), stroke * .5f + 1.dp.toPx()),
                center = cursor)
        }
        Slider(displayed.toFloat().coerceIn(0f, duration.coerceAtLeast(1L).toFloat()),
        onValueChange = { dragging = true; target = it },
        onValueChangeFinished = {
            if (dragging) {
                localPosition = target.toLong()
                playback.seekTo(localPosition)
                dragging = false
            }
        }, valueRange = 0f..duration.coerceAtLeast(1L).toFloat(), enabled = duration > 0,
            // The canvas owns all pixels. Slider supplies touch, keyboard and accessibility actions.
            modifier = Modifier.fillMaxWidth().height(48.dp).drawWithContent { }.testTag("seek").semantics { contentDescription = label })
        if (dragging && duration > 0) {
            var bubble by remember { mutableIntStateOf(0) }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val inset = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.roundToPx() }
                val left = ((constraints.maxWidth - 2 * inset).coerceAtLeast(0) * playbackFraction(displayed, duration) +
                    inset - bubble / 2f).toInt().coerceIn(0, (constraints.maxWidth - bubble).coerceAtLeast(0))
                Text(formatTime(displayed), modifier = Modifier.offset {
                    IntOffset(left, -24.dp.roundToPx())
                }.onSizeChanged { bubble = it.width }.testTag("seek-bubble")
                    .glassMaterial(CircleShape, LocalStyleSettings.current.material, .90f, LocalWallpaperLayers.current)
                    .padding(horizontal = 14.dp, vertical = 5.dp), color = MaterialTheme.colors.onSurface,
                    style = MaterialTheme.typography.subtitle2)
            }
        }
    }
    val timeStyle = MaterialTheme.typography.caption.let { it.copy(fontSize = it.fontSize * (14f / 12f)) }
    Row(Modifier.fillMaxWidth().offset(y = (-4).dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime(displayed), Modifier.testTag("elapsed-time"), color = colors.secondary,
            style = timeStyle)
        Text(formatTime(duration).padStart(5, '0'), color = colors.secondary, style = timeStyle)
    }
}

@Composable
private fun PlayerTransport(playback: PlaybackClient, now: NowPlaying, colors: PlayerPalette, size: Dp, hideMode: Boolean, queue: () -> Unit) {
    Row(Modifier.fillMaxWidth().testTag("player-transport"), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (!hideMode) ModeButton(playback, now, colors.secondary, colors.accent)
        GlyphButton(Glyph.Previous, stringResource(R.string.previous), playback::previous, tint = colors.ink)
        androidx.compose.material.IconButton(playback::toggle,
            Modifier.size(size.coerceAtLeast(48.dp)).testTag("play-toggle")) {
            val foreground = colors.ink
            val label = stringResource(if (now.showPause) R.string.pause else R.string.play)
            if (now.buffering) CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = label },
                color = foreground, strokeWidth = 2.dp)
            else GlyphIcon(if (now.showPause) Glyph.Pause else Glyph.Play, label, tint = foreground, size = 38.dp)
        }
        GlyphButton(Glyph.Next, stringResource(R.string.next), playback::next, tint = colors.ink, enabled = now.hasNext)
        GlyphButton(Glyph.Queue, stringResource(R.string.queue), queue, Modifier.testTag("show-queue"), tint = colors.secondary)
    }
}

@Composable
internal fun ModeButton(playback: PlaybackClient, now: NowPlaying, normal: Color, accent: Color, tag: String = "player-repeat") {
    val glyph = when {
        now.shuffle -> Glyph.Shuffle
        now.repeat == Player.REPEAT_MODE_ONE -> Glyph.RepeatOne
        now.repeat == Player.REPEAT_MODE_ALL -> Glyph.Repeat
        else -> Glyph.Sequential
    }
    val label = app.semplice.player.playback.playbackMode(now.shuffle, now.repeat).label
    androidx.compose.material.IconButton(playback::switchMode, Modifier.testTag(tag)) {
        val active = now.repeat != Player.REPEAT_MODE_OFF || now.shuffle
        GlyphIcon(glyph, stringResource(label), if (active) accent else normal)
    }
}

internal val ShareMode.shareLabel: Int get() = when (this) {
    ShareMode.NAME -> R.string.share_name
    ShareMode.LINK -> R.string.share_link
    ShareMode.FILE -> R.string.share_file
}

@Composable
internal fun artworkAccent(cover: Bitmap?, light: Boolean): Color {
    val style = LocalStyleSettings.current.visual
    val fallback = if (MaterialTheme.colors.isLight == light) LocalDecorativeAccent.current
        else readableGlyph(LocalDecorativeAccent.current, light, style.contrastMode)
    if (!style.artworkPalette) return fallback
    val target = remember(cover, light, fallback, style.contrastMode) {
        if (cover == null) fallback else runCatching {
            val sample = Bitmap.createScaledBitmap(cover, 12, 12, true)
            val pixels = IntArray(144)
            sample.getPixels(pixels, 0, 12, 0, 0, 12, 12)
            if (sample !== cover) sample.recycle()
            val rgb = pixels.maxBy { value ->
                val r = android.graphics.Color.red(value)
                val g = android.graphics.Color.green(value)
                val b = android.graphics.Color.blue(value)
                (maxOf(r, g, b) - minOf(r, g, b)) * android.graphics.Color.alpha(value)
            }
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(rgb, hsv)
            if (hsv[1] < .09f) fallback else {
                hsv[1] = hsv[1].coerceIn(.32f, if (light) .94f else .58f)
                hsv[2] = if (light) .54f else .98f
                readableGlyph(Color(android.graphics.Color.HSVToColor(hsv)), light, style.contrastMode)
            }
        }.getOrDefault(fallback)
    }
    return animateColorAsState(target, androidx.compose.animation.core.tween(
        if (style.pageMotion) 380 else 0), label = "cover-accent").value
}
