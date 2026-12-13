package app.semplice.player.design

import app.semplice.player.data.ShareMode
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.Surface
import app.semplice.player.design.ScriptText as Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.collectLatest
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.data.softwareBlur
import app.semplice.player.library.Track
import app.semplice.player.playback.LyricSheet
import app.semplice.player.playback.NowPlaying
import app.semplice.player.playback.PlaybackClient
import app.semplice.player.playback.QueueSong
import app.semplice.player.plugins.bilibiliPage
import app.semplice.player.plugins.parseBiliTrackKey
import app.semplice.player.plugins.onlineMediaId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PlayerPalette(val ink: Color, val secondary: Color, val accent: Color, val playFill: Color)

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
    val appearance = LocalStyleSettings.current.visual
    val slot = if (light) "LIGHT" else "DARK"
    val artBackdrop = cover != null && appearance.artworkPalette && "PLAYER/$slot" !in appearance.wallpapers
    SideEffect { updateSystemBars(context, !artBackdrop && light) }
    val baseInk = MaterialTheme.colors.onBackground
    val ink = if (artBackdrop) Color(0xFFF7F5F2) else baseInk
    val fallbackAccent = LocalDecorativeAccent.current
    val sampled = remember(cover, artBackdrop, fallbackAccent) {
        if (!artBackdrop) fallbackAccent else runCatching {
            val sample = Bitmap.createScaledBitmap(cover, 8, 8, true)
            val pixels = IntArray(64)
            sample.getPixels(pixels, 0, 8, 0, 0, 8, 8)
            val rgb = pixels.maxBy { value -> maxOf(android.graphics.Color.red(value), android.graphics.Color.green(value),
                android.graphics.Color.blue(value)) - minOf(android.graphics.Color.red(value), android.graphics.Color.green(value),
                    android.graphics.Color.blue(value)) }
            val hsv = FloatArray(3); android.graphics.Color.colorToHSV(rgb, hsv)
            hsv[1] = hsv[1].coerceIn(.25f, .72f); hsv[2] = hsv[2].coerceIn(.78f, 1f)
            Color(android.graphics.Color.HSVToColor(hsv))
        }.getOrDefault(fallbackAccent)
    }
    val palette = PlayerPalette(ink, ink.copy(alpha = .74f), sampled, sampled)
    val canComment = song.id.startsWith("plugin:bilibili:")
    val source = stringResource(when {
        song.id.startsWith("plugin:youtube:") -> R.string.youtube_name
        canComment -> R.string.bili_name
        else -> R.string.player_local_source
    })
    var lookup by rememberSaveable(song.id) { mutableStateOf(false) }
    val useLyrics = LocalStyleSettings.current.lyricsEnabled
    if (lookup && useLyrics) DirectLyricsDialog(model, song.id, song.title, song.artist, now.durationMs) { lookup = false }
    var showEffects by rememberSaveable { mutableStateOf(false) }
    var fallback by rememberSaveable { mutableStateOf<String?>(null) }
    val comments: () -> Unit = {
        parseBiliTrackKey(song.id.removePrefix("plugin:bilibili:"))?.let { id ->
            val page = android.net.Uri.parse(bilibiliPage(id.sourceId).toString()).buildUpon().apply {
                song.sourcePart?.let { appendQueryParameter("p", it.toString()) }
            }.build()
            if (!openOfficialBilibili(context, page)) fallback = page.toString()
        }
    }
    val chooseCover = coverPicker(model, song.id)
    val shareLabel = stringResource(R.string.player_share)
    val mode = LocalStyleSettings.current.shareMode
    var shareMenu by remember(song.id) { mutableStateOf(false) }
    val media = app.semplice.player.plugins.onlineMediaId(song.id)
    val url = when (media?.providerId) {
        "bilibili" -> bilibiliPage(media.sourceId).toString()
        "youtube" -> app.semplice.player.plugins.youtubePage(media.sourceId).toString()
        else -> null
    }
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
    if (shareMenu) GlassAlert({ shareMenu = false }, title = { Text(shareLabel) }, text = {
        Column { ShareMode.entries.filter { it == ShareMode.NAME || it == ShareMode.LINK && url != null || it == ShareMode.FILE && fileUri != null }
            .forEach { kind -> TextButton({ shareAs(kind) }) { Text(stringResource(kind.shareLabel)) } } }
    }, confirmButton = { TextButton({ shareMenu = false }) { Text(stringResource(R.string.cancel)) } })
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
    var timer by rememberSaveable { mutableStateOf(false) }
    var addPlaylist by rememberSaveable(song.entryId) { mutableStateOf(false) }
    var createPlaylist by rememberSaveable(song.entryId) { mutableStateOf(false) }
    if (timer) SleepDialog(model) { timer = false }
    if (addPlaylist) {
        val lists by model.playlists.collectAsStateWithLifecycle()
        PlaylistPicker(lists, { addPlaylist = false }, { addPlaylist = false; createPlaylist = true }) { id ->
            model.savePlayingToPlaylist(song, id, null); addPlaylist = false
        }
    }
    if (createPlaylist) InputDialog(stringResource(R.string.new_playlist), stringResource(R.string.playlist_name),
        stringResource(R.string.save), onClose = { createPlaylist = false }, onSubmit = { model.savePlayingToPlaylist(song, null, it); createPlaylist = false })
    val locateSong = LocalLocateSong.current
    val aiEnabled by model.aiEnabled.collectAsStateWithLifecycle()
    val openEditor: (LyricAction) -> Unit = { editor = it }
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val position = playerClock(model.playback, now)
    val animatePages = LocalStyleSettings.current.visual.pageMotion && miniMarqueeEnabled()
    val duration = now.durationMs.takeIf { it > 0 } ?: track?.durationMs ?: 0L
    val installControls: @Composable (Dp, Boolean) -> Unit = { size, hideMode ->
        PlayerTransport(model.playback, now, palette, size, hideMode) { onQueue() }
    }
    var preview by remember(song.entryId) { mutableStateOf<Long?>(null) }
    LaunchedEffect(pager.currentPage) { preview = null }
    val tools: @Composable (Boolean, Boolean) -> Unit = { compact, lyricPage ->
        PlayerTools(palette, compact, lyricPage, track != null, media != null, canComment, song.id in favoriteIds, lyrics.imported,
            favorite = { model.toggleFavorite(song.id) }, download = { model.downloadPlaying(song) },
            sleep = { timer = true }, addPlaylist = { addPlaylist = true }, locate = { locateSong(song.id) }, language = { choosingLanguage = true }, showInfo = { onMetadata(song) }, share = share, pick = chooseLyrics, reset = { model.clearLyrics(song.id) },
            effects = { showEffects = true }, comments = comments, changeCover = chooseCover,
            resetCover = { model.changeCover(song.id, null) }, lyricAction = openEditor,
            onlineLyrics = if (useLyrics) ({ lookup = true }) else null, lyricReady = loadedLyrics != null,
            languageButton = { BilingualButton(model, song.id, song.title, palette.ink) },
            desktopButton = { DesktopLyricButton(model, palette.ink) },
            extras = {
                PlaybackAdjustments(model, now, palette.ink)
                SongAI(model, song, palette.ink, aiEnabled, track?.id == song.id, loadedLyrics != null,
                    lyrics.lines.isNotEmpty(), { choosingLanguage = true }, openEditor)
            })
    }
    CompositionLocalProvider(LocalLyricPreview provides { preview = it }) {
        BoxWithConstraints(Modifier.fillMaxSize().testTag("full-player")) {
            if (artBackdrop) CoverBackdrop(cover, Modifier.matchParentSize())
            val availableWidth = maxWidth
            val availableHeight = maxHeight
            val wide = availableWidth > availableHeight && availableWidth >= 444.dp
            val compact = availableHeight < 534.dp
            val gutter = if (compact) 12.dp else 16.dp
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally) {
                PlayerNav(palette, if (wide) null else pager, compact, onClose, share,
                    switchPage = { page -> scope.launch {
                        if (animatePages) pager.animateScrollToPage(page, animationSpec = androidx.compose.animation.core.tween(150))
                        else pager.scrollToPage(page)
                    } })
                if (wide) {
                    Row(Modifier.weight(1f).widthIn(max = 1100.dp).fillMaxWidth().padding(horizontal = gutter),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            CoverSquare(model, now, cover, ink, Modifier.fillMaxWidth().weight(1f), wide = true)
                            PlayerSeek(model.playback, song.entryId, duration, position, palette, preview)
                        }
                        Column(Modifier.weight(1.15f).fillMaxHeight().testTag("player-controls")) {
                            PlayerIdentity(song, source, palette, compact = true)
                            LyricsPane(model, song, lyrics, position, palette, chooseLyrics, { model.playback.seekTo(it) }, Modifier.weight(1f))
                            tools(true, true)
                            installControls(if (availableHeight < 315.dp) 48.dp else 56.dp, availableWidth < 545.dp)
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                } else {
                    HorizontalPager(pager, Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth()
                        .padding(horizontal = gutter).testTag("player-pager"),
                        verticalAlignment = Alignment.Top) { page ->
                        Column(Modifier.fillMaxSize()) {
                            if (page == 0) {
                                CoverSquare(model, now, cover, ink, Modifier.fillMaxWidth().weight(1f), visible = pager.currentPage == 0)
                                PlayerIdentity(song, source, palette, compact)
                            } else {
                                LyricsPane(model, song, lyrics, position, palette, chooseLyrics, { model.playback.seekTo(it) }, Modifier.weight(1f))
                            }
                        }
                    }
                    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().testTag("player-controls")
                        .padding(bottom = if (compact) 8.dp else 24.dp)) {
                        val toolInset = ((availableWidth - 336.dp) / 2).coerceIn(0.dp, gutter)
                        Box(Modifier.padding(horizontal = toolInset)) { tools(compact, pager.currentPage == 1) }
                        Column(Modifier.padding(horizontal = gutter)) {
                            if (now.error) Text(stringResource(R.string.failed_playback), color = MaterialTheme.colors.error,
                                style = MaterialTheme.typography.caption)
                            PlayerSeek(model.playback, song.entryId, duration, position, palette, preview)
                            Spacer(Modifier.height(if (compact) 4.dp else 12.dp))
                            installControls(if (compact) 56.dp else 64.dp, availableWidth < 284.dp)
                        }
                    }
                }
            }
        }
        }
        if (showEffects) AudioEffectsDialog(model.effects) { showEffects = false }
        editor?.let { action -> loadedLyrics?.let {
            val localTrack = track
            if (action == LyricAction.EDIT || localTrack == null) {
                LyricsEditor(model, now, song, localTrack, it, position, duration, action) { editor = null }
            } else {
                ExploreLyricTool(model, localTrack, if (action == LyricAction.TRANSCRIBE) LibraryTask.TRANSCRIBE else LibraryTask.SEARCH,
                    formatOnly = action == LyricAction.FORMAT) { editor = null }
            }
        } }
        fallback?.let { BilibiliFallback(model, it) { fallback = null } }
    }

    @Composable
    internal fun playerArtwork(model: MainViewModel, song: QueueSong, track: Track?, pixels: Int = 640): Bitmap? {
        val local = track?.takeIf { it.id == song.id }
        val revision by remember(song.id) { model.covers.revision(song.id) }.collectAsStateWithLifecycle(0L)
        return key(song.id, song.artwork, local?.uri, local?.dateModified, local?.size, revision, pixels) {
            val cover by produceState<Bitmap?>(null) {
                value = local?.let { model.covers.load(it, pixels) } ?: song.artwork?.let { model.biliArtwork.load(it) }
            }
            cover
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
private fun CoverSquare(model: MainViewModel, now: NowPlaying, art: Bitmap?, ink: Color, modifier: Modifier, wide: Boolean = false, visible: Boolean = true) {
    BoxWithConstraints(modifier.padding(vertical = 3.dp), contentAlignment = Alignment.Center) {
        val size = minOf(if (wide) maxWidth else maxWidth * .9f, maxHeight, 560.dp)
        PlayerCoverPresentation(model, now, art, ink, visible, Modifier.size(size).testTag("player-cover"))
    }
}

@Composable
private fun PlayerIdentity(song: QueueSong, source: String, colors: PlayerPalette, compact: Boolean) {
    Column(Modifier.fillMaxWidth().heightIn(min = if (compact) 45.dp else 91.dp).padding(top = 4.dp)) {
        Text(songTitle(song.id, song.title).ifBlank { stringResource(R.string.unknown_title) }, color = colors.ink,
            style = if (compact) MaterialTheme.typography.h6 else MaterialTheme.typography.h5,
            fontWeight = FontWeight.Bold, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val routes = LocalInfoRoutes.current
            val info = LocalStyleSettings.current.infoEnabled
            Text(song.artist.ifBlank { stringResource(R.string.unknown_artist) }, Modifier.weight(1f, fill = false)
                .then(if (!info || song.artist.isBlank()) Modifier else Modifier.testTag("player-artist-info")
                    .clickable { routes.open(InfoRoute("ARTIST", song.artist, song.artist, trackId = song.id)) }),
                style = MaterialTheme.typography.body2, color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (info && song.album.isNotBlank()) {
                Text(" · ", color = colors.secondary)
                Text(song.album, Modifier.weight(1f, fill = false).testTag("player-album-info").clickable {
                    routes.open(InfoRoute("ALBUM", app.semplice.player.library.albumKey(song.album, song.artist),
                        song.album, song.artist, song.id))
                }, style = MaterialTheme.typography.body2, color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(source, Modifier.padding(start = 6.dp).clip(RoundedCornerShape(6.dp))
                .background(colors.ink.copy(alpha = .12f)).padding(horizontal = 6.dp, vertical = 1.dp),
                color = colors.ink, style = MaterialTheme.typography.caption, maxLines = 1)
        }
    }
}

@Composable
private fun PlayerNav(colors: PlayerPalette, pager: PagerState?, compact: Boolean, back: () -> Unit,
    share: () -> Unit, switchPage: (Int) -> Unit) {
    Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(min = if (compact) 44.dp else 52.dp)
        .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        GlyphButton(Glyph.Forward, stringResource(R.string.close_player), back,
            modifier = Modifier.rotate(180f).testTag("close-full-player"), tint = colors.ink)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (pager != null) {
                val form = if (compact) 54.dp else 58.dp
                val labels = listOf(R.string.player_cover, R.string.player_lyrics)
                Box(Modifier.width(form * 2 + 1.dp).height(44.dp)) {
                    Row(Modifier.fillMaxSize().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                        labels.forEachIndexed { index, label ->
                            if (index > 0) Box(Modifier.width(1.dp).height(12.dp).background(colors.secondary.copy(alpha = .4f)))
                            val selected = pager.currentPage == index
                            Box(Modifier.weight(1f).fillMaxHeight().selectable(selected, role = Role.Tab, onClick = { switchPage(index) })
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
        GlyphButton(Glyph.Share, stringResource(R.string.player_share), share, tint = colors.ink)
    }
}

@Composable
private fun PlayerTools(colors: PlayerPalette, compact: Boolean, lyric: Boolean, local: Boolean, online: Boolean, canComment: Boolean,
    starred: Boolean, imported: Boolean, favorite: () -> Unit, download: () -> Unit, sleep: () -> Unit, addPlaylist: () -> Unit, language: () -> Unit, locate: () -> Unit, showInfo: () -> Unit, share: () -> Unit,
    pick: () -> Unit, reset: () -> Unit, effects: () -> Unit, comments: () -> Unit, changeCover: () -> Unit,
    resetCover: () -> Unit, lyricAction: (LyricAction) -> Unit, onlineLyrics: (() -> Unit)?, lyricReady: Boolean,
    languageButton: @Composable () -> Unit, desktopButton: @Composable () -> Unit, extras: @Composable () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = if (compact) 48.dp else 58.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        // Keep volume, AI and overflow on screen even in a narrow landscape column.
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (lyric) GlyphButton(Glyph.Edit, stringResource(R.string.lyric_edit), { lyricAction(LyricAction.EDIT) },
                Modifier.testTag("player-edit-lyrics"), colors.ink, enabled = lyricReady)
            if (!lyric && local) PlayerToolButton(if (starred) Glyph.HeartOn else Glyph.Heart,
                stringResource(R.string.player_tool_favorite),
                stringResource(if (starred) R.string.favorite_remove else R.string.favorite_add),
                if (starred) Color(0xFFFF7286) else colors.ink, colors.secondary, favorite)
            if (!lyric && online) PlayerToolButton(Glyph.Download, stringResource(R.string.category_downloads),
                stringResource(R.string.bili_track_download), colors.ink, colors.secondary, download)
            if (lyric && onlineLyrics != null) GlyphButton(Glyph.Search, stringResource(R.string.online_lyrics), onlineLyrics, tint = colors.ink)
            if (lyric) languageButton()
            if (!lyric) PlayerToolButton(Glyph.Equalizer, stringResource(R.string.player_audio_effects_short),
                stringResource(R.string.player_audio_effects), colors.ink, colors.secondary, effects, Modifier.testTag("player-audio-effects"))
            if (!lyric && canComment) PlayerToolButton(Glyph.Comment, stringResource(R.string.player_comments_short),
                stringResource(R.string.player_comments), colors.ink, colors.secondary, comments, Modifier.testTag("player-comments"))
        }
        desktopButton()
        extras()
        Box {
            if (compact) GlyphButton(Glyph.More, stringResource(R.string.more), { menu = true },
                Modifier.testTag("player-more"), tint = colors.ink)
            else PlayerToolButton(Glyph.More, stringResource(R.string.player_tool_more), stringResource(R.string.more),
                colors.ink, colors.secondary, { menu = true }, Modifier.testTag("player-more"))
            GlassMenu(menu, { menu = false }) {
                if (compact) DropdownMenuItem({ menu = false; share() }) { Text(stringResource(R.string.player_share)) }
                if ((compact || lyric) && local) DropdownMenuItem({ menu = false; favorite() }) {
                    Text(stringResource(if (starred) R.string.favorite_remove else R.string.favorite_add))
                }
                DropdownMenuItem({ menu = false; addPlaylist() }) { Text(stringResource(R.string.add_to_playlist)) }
                DropdownMenuItem({ menu = false; sleep() }) { Text(stringResource(R.string.sleep_timer)) }
                if ((compact || lyric) && online) DropdownMenuItem({ menu = false; download() }) { Text(stringResource(R.string.bili_track_download)) }
                if (compact || lyric) {
                    DropdownMenuItem({ menu = false; effects() }, modifier = Modifier.testTag("player-audio-effects")) {
                        Text(stringResource(R.string.player_audio_effects))
                    }
                    if (canComment) DropdownMenuItem({ menu = false; comments() }, modifier = Modifier.testTag("player-comments")) {
                        Text(stringResource(R.string.player_comments))
                    }
                }
                if (local) {
                    DropdownMenuItem({ menu = false; locate() }) { Text(stringResource(R.string.locate_song)) }
                    DropdownMenuItem({ menu = false; changeCover() }) { Text(stringResource(R.string.cover_change)) }
                    DropdownMenuItem({ menu = false; resetCover() }) { Text(stringResource(R.string.cover_reset)) }
                }
                DropdownMenuItem({ menu = false; language() }) { Text(stringResource(R.string.song_language)) }
                DropdownMenuItem({ menu = false; showInfo() }, modifier = Modifier.testTag("show-metadata")) {
                    Text(stringResource(R.string.metadata_title))
                }
                if (onlineLyrics != null) DropdownMenuItem({ menu = false; onlineLyrics() }) { Text(stringResource(R.string.online_lyrics)) }
                DropdownMenuItem({ menu = false; pick() }) { Text(stringResource(R.string.player_pick_lyrics)) }
                DropdownMenuItem({ menu = false; lyricAction(LyricAction.EDIT) }, enabled = lyricReady,
                    modifier = Modifier.testTag("player-edit-lyrics-menu")) { Text(stringResource(R.string.lyric_edit)) }
                if (imported) DropdownMenuItem({ menu = false; reset() }) { Text(stringResource(R.string.player_reset_lyrics)) }
            }
        }
    }
}

@Composable
private fun PlayerToolButton(glyph: Glyph, label: String, description: String, tint: Color,
    caption: Color, click: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.width(48.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
        .clickable(onClickLabel = description, role = Role.Button, onClick = click),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        GlyphIcon(glyph, tint = tint, size = 22.dp)
        if (!LocalStyleSettings.current.visual.iconOnly) Text(label, Modifier.padding(top = 4.dp), color = caption, maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.caption)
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
        Box(modifier.fillMaxWidth()) {
            style.visual.wallpapers["$page/$pack"]?.let { Wallpaper(model.themeImages, it, dark, Modifier.matchParentSize()) }
            key(song.entryId) {
                LyricPanel(model, song.id, song.title, lyrics, position, palette.secondary, palette.accent, pick, seek)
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
    LaunchedEffect(clock.value) { localPosition = -1L }
    val position = if (dragging) target.toLong() else localPosition.takeIf { it >= 0 } ?: clock.value
    val displayed = if (duration > 0) position.coerceIn(0, duration) else position.coerceAtLeast(0)
    val seekStyle = LocalStyleSettings.current.visual.seekStyle
    val label = stringResource(R.string.seek)
    Box(Modifier.fillMaxWidth()) {
        Canvas(Modifier.matchParentSize()) {
            val fraction = if (duration > 0) displayed.toFloat() / duration else 0f
            val y = size.height / 2
            val cap = 6.dp.toPx().coerceAtMost(size.width / 2)
            val start = Offset(cap, y)
            val end = Offset((size.width - cap).coerceAtLeast(cap), y)
            val cursor = Offset(start.x + (end.x - start.x) * fraction, y)
            val stroke = if (seekStyle == 1) 9.dp.toPx() else 3.dp.toPx()
            drawLine(colors.ink.copy(alpha = .34f), start, end, strokeWidth = stroke, cap = StrokeCap.Round)
            if (displayed > 0 && seekStyle == 2) {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(start.x, y)
                    var x = start.x
                    while (x < cursor.x) {
                        x = (x + 2.dp.toPx()).coerceAtMost(cursor.x)
                        lineTo(x, y + kotlin.math.sin((x - start.x) / 3.dp.toPx()) * 2.5.dp.toPx())
                    }
                }
                drawPath(path, colors.accent, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            } else if (displayed > 0) drawLine(colors.accent, start, cursor, strokeWidth = stroke, cap = StrokeCap.Round)
            if (!dragging && preview != null && duration > 0) {
                val x = start.x + (end.x - start.x) * (preview.toFloat() / duration).coerceIn(0f, 1f)
                val marker = androidx.compose.ui.graphics.lerp(colors.accent, Color.White, .50f)
                drawLine(marker, Offset(x, y - 8.dp.toPx()), Offset(x, y + 8.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
            }
            if (duration > 0) drawCircle(colors.ink, radius = 6.dp.toPx(),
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
                val left = seekBubbleLeft(constraints.maxWidth, bubble, displayed, duration)
                Text(formatTime(displayed), modifier = Modifier.offset {
                    IntOffset(left, -24.dp.roundToPx())
                }.onSizeChanged { bubble = it.width }.testTag("seek-bubble")
                    .glassMaterial(CircleShape, LocalStyleSettings.current.material, .90f, LocalWallpaperLayers.current)
                    .background(MaterialTheme.colors.surface.copy(alpha = .65f), CircleShape)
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
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (!hideMode) ModeButton(playback, now, colors.secondary, colors.accent)
        GlyphButton(Glyph.Previous, stringResource(R.string.previous), playback::previous, tint = colors.ink)
        val foreground = if (colors.playFill.luminance() > .43f) Color(0xFF211712) else Color.White
        Button(onClick = playback::toggle, modifier = Modifier.size(size).testTag("play-toggle"), shape = CircleShape,
            colors = ButtonDefaults.buttonColors(backgroundColor = colors.playFill, contentColor = foreground),
            contentPadding = PaddingValues(0.dp), elevation = ButtonDefaults.elevation(defaultElevation = 4.dp)) {
            val label = stringResource(if (now.showPause) R.string.pause else R.string.play)
            if (now.buffering) CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = label },
                color = foreground, strokeWidth = 2.dp)
            else GlyphIcon(if (now.showPause) Glyph.Pause else Glyph.Play, label, tint = foreground, size = 28.dp)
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
    val label = when {
        now.shuffle -> R.string.player_shuffle_mode
        now.repeat == Player.REPEAT_MODE_ONE -> R.string.repeat_one
        now.repeat == Player.REPEAT_MODE_ALL -> R.string.repeat_all
        else -> R.string.player_queue_mode
    }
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
