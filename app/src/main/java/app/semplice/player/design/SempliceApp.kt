package app.semplice.player.design

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.MaterialTheme
import androidx.compose.material.SnackbarHost
import androidx.compose.material.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import androidx.compose.runtime.CompositionLocalProvider
import app.semplice.player.data.StylePage
import app.semplice.player.data.ThemePack
import app.semplice.player.library.TrackFilter
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.MutatePriority
import app.semplice.player.data.StartPage
import kotlin.math.abs

internal fun initialTab(start: StartPage, last: String?): Tab = when (start) {
    StartPage.SONGS -> Tab.Songs
    StartPage.LIBRARY -> Tab.Library
    StartPage.EXPLORE -> Tab.Search
    StartPage.SETTINGS -> Tab.Settings
    StartPage.LAST -> Tab.entries.firstOrNull { it.name == last } ?: Tab.Songs
}

private class TabNavigation(private val pager: PagerState) {
    private var pending: Job? = null
    fun go(scope: kotlinx.coroutines.CoroutineScope, next: Tab, animate: Boolean) {
        pending?.cancel()
        pending = scope.launch {
            // A tab tap takes precedence over a fling. A new finger drag may override the animation.
            pager.stopScroll(MutatePriority.PreventUserInput)
            if (animate) pager.animateScrollToPage(next.ordinal, animationSpec = tween(165))
            else pager.scrollToPage(next.ordinal)
        }
    }
}

@Composable
internal fun SempliceApp(model: MainViewModel, playerRequests: StateFlow<Int>) {
    val preferences by model.settings.collectAsStateWithLifecycle()
    // Wait for the preference migration before constructing the pager. Restored pager
    // state wins on process recreation, external intents explicitly navigate below.
    if (!preferences.loaded) {
        // Match the system launch surface while DataStore loads. No fake page or
        // transient navigation state is created before the saved tab is known.
        val context = LocalContext.current
        val edge = with(LocalDensity.current) { 160.dp.roundToPx() }
        val icon = remember(context, edge, LocalConfiguration.current) {
            try {
                androidx.appcompat.content.res.AppCompatResources.getDrawable(context, R.mipmap.gram_light)
                    ?.toBitmap(edge, edge)?.asImageBitmap()
            } catch (_: android.content.res.Resources.NotFoundException) {
                null
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (icon != null) Image(icon, null, Modifier.size(160.dp))
            else androidx.compose.material.Text(stringResource(R.string.app_name))
        }
        return
    }
    val authorizeWorkflowWrite = rememberAiWriteAuthorization()
    androidx.compose.runtime.DisposableEffect(model, authorizeWorkflowWrite) {
        model.workflow.authorize = authorizeWorkflowWrite
        onDispose { model.workflow.authorize = null }
    }
    var expandedPlayer by rememberSaveable { mutableStateOf(false) }
    var metadataId by rememberSaveable { mutableStateOf<String?>(null) }
    val infoRoutes = rememberInfoRoutes()
    val infoRoute = infoRoutes.current?.takeIf { preferences.infoEnabled }
    val infoVisible = infoRoute != null
    val immersivePlayer = expandedPlayer && metadataId == null && !infoVisible
    LaunchedEffect(preferences.infoEnabled) { if (!preferences.infoEnabled) infoRoutes.clear() }
    SempliceTheme(preferences, normalSystemBars = !immersivePlayer) {
        val context = LocalContext.current
        val resources = LocalResources.current
        val configuration = LocalConfiguration.current
        val density = LocalDensity.current
        val now by model.playback.now.collectAsStateWithLifecycle()
        val states = rememberSaveableStateHolder()
        val snackbar = remember { SnackbarHostState() }
        val history = remember(context) { context.getSharedPreferences("navigation", android.content.Context.MODE_PRIVATE) }
        val initial = remember { initialTab(preferences.startPage, history.getString("main_tab", null)) }
        val pager = rememberPagerState(initialPage = initial.ordinal) { Tab.entries.size }
        val navigation = remember(pager) { TabNavigation(pager) }
        LaunchedEffect(pager) {
            snapshotFlow { if (pager.isScrollInProgress) null else pager.currentPage to pager.currentPageOffsetFraction }
                .collect { resting ->
                    if (resting != null) {
                        androidx.compose.runtime.withFrameNanos { }
                        if (!pager.isScrollInProgress && pager.currentPage == resting.first) {
                            if (abs(pager.currentPageOffsetFraction) * pager.layoutInfo.pageSize > 1f)
                                pager.scrollToPage(resting.first)
                            history.edit().putString("main_tab", Tab.entries[resting.first].name).apply()
                        }
                    }
                }
        }
        val scope = rememberCoroutineScope()
        val motion = preferences.visual.pageMotion && miniMarqueeEnabled()
        val tab = Tab.entries[pager.settledPage]
        fun selectTab(next: Tab, animate: Boolean = true) {
            navigation.go(scope, next, motion && animate)
        }
        var searchDownloads by rememberSaveable { mutableStateOf(false) }
        var discoverPage by rememberSaveable { mutableStateOf<String?>(null) }
        var songsPage by rememberSaveable { mutableStateOf<SongsPage?>(null) }
        var libraryCategory by rememberSaveable { mutableStateOf<app.semplice.player.library.LibraryCategory?>(null) }
        var libraryPage by rememberSaveable { mutableStateOf<LibraryPage?>(null) }
        var settingsPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
        var returnToExplore by rememberSaveable { mutableStateOf(false) }
        var detailKey by rememberSaveable { mutableStateOf("") }
        var detailTitle by rememberSaveable { mutableStateOf("") }
        var group by rememberSaveable { mutableStateOf(TrackFilter.ALL) }
        var expandedQueue by rememberSaveable { mutableStateOf(false) }
        var locateId by rememberSaveable { mutableStateOf<String?>(null) }
        val locate: (String) -> Unit = { id ->
            expandedQueue = false
            expandedPlayer = false
            metadataId = null
            songsPage = null
            selectTab(Tab.Songs)
            locateId = id
        }
        val hasAudioPermission by model.library.hasPermission.collectAsStateWithLifecycle()
        val playerRequest by playerRequests.collectAsStateWithLifecycle()
        val keyboard = WindowInsets.ime.getBottom(density) > 0
        var chromePx by remember { mutableIntStateOf(0) }
        val showChrome = !expandedPlayer && !infoVisible && metadataId == null && !keyboard
        val bottomSpace = if (showChrome) with(density) { chromePx.toDp() }.coerceAtLeast(82.dp) else 0.dp
        val pageLayers = rememberGlassLayers(if (showChrome) setOf(preferences.material) else emptySet())
        val dark = !MaterialTheme.colors.isLight
        val stylePage = when {
            infoVisible || metadataId != null -> StylePage.TOOLS
            expandedPlayer -> StylePage.PLAYER
            tab == Tab.Search && discoverPage != null -> StylePage.TOOLS
            else -> when (tab) { Tab.Songs -> StylePage.SONGS; Tab.Library -> StylePage.LIBRARY; Tab.Search -> StylePage.EXPLORE; Tab.Settings -> StylePage.SETTINGS }
        }
        val pack = if (dark) ThemePack.DARK else ThemePack.LIGHT
        val wallpaper = preferences.background(pack, stylePage)
        val pageWallpapers = remember(pack, preferences.lightBackground, preferences.darkBackground,
            preferences.visual.wallpapers, preferences.visual.globalWallpaper, discoverPage != null) {
            Tab.entries.map { destination ->
                preferences.background(pack, when (destination) {
                    Tab.Songs -> StylePage.SONGS
                    Tab.Library -> StylePage.LIBRARY
                    Tab.Search -> if (discoverPage == null) StylePage.EXPLORE else StylePage.TOOLS
                    Tab.Settings -> StylePage.SETTINGS
                })
            }
        }
        val wallpaperLayers = rememberWallpaperLayers(wallpaper ?: pageWallpapers.firstOrNull { it != null }, setOfNotNull(app.semplice.player.data.SurfaceMaterial.LIQUID, preferences.material, preferences.visual.cards.material,
            preferences.visual.history?.material, preferences.visual.downloads?.material))
        // Android can deliver an external share while a full-screen route is open.
        fun showPluginDestination() {
            infoRoutes.clear()
            expandedPlayer = false
            metadataId = null
            expandedQueue = false
        }
        val managePlugins = {
            showPluginDestination()
            returnToExplore = true
            settingsPage = SettingsPage.PLUGINS
            selectTab(Tab.Settings)
        }

        val chooseAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isNotEmpty()) model.importAudio(uris)
        }
        val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), model::onAudioPermissionResult)
        val openSystemAppSettings: () -> Unit = {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
            }.onFailure { model.showMessage(R.string.action_failed) }
        }
        val askPermission: () -> Unit = {
            val permission = model.library.audioPermission
            val rationale = context.activity()?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, permission) } == true
            if (hasAudioPermission || (preferences.audioPermissionDeniedBefore && !rationale)) openSystemAppSettings()
            else grant.launch(permission)
        }
        val onBack: () -> Unit = {
            when {
                infoVisible -> infoRoutes.back()
                metadataId != null -> metadataId = null
                expandedQueue -> expandedQueue = false
                expandedPlayer -> expandedPlayer = false
                tab == Tab.Songs && songsPage != null -> songsPage = null
                tab == Tab.Settings && settingsPage in setOf(SettingsPage.UPDATE, SettingsPage.LICENSES, SettingsPage.LOGS) -> settingsPage = SettingsPage.ABOUT
                tab == Tab.Settings && settingsPage == SettingsPage.AI -> settingsPage = SettingsPage.PLUGINS
                tab == Tab.Settings && settingsPage == SettingsPage.FOLDERS && !returnToExplore -> settingsPage = SettingsPage.PERMISSIONS
                tab == Tab.Settings && settingsPage in visualPages + listOf(SettingsPage.BACKGROUND, SettingsPage.PRESETS, SettingsPage.PIXEL, SettingsPage.DESKTOP, SettingsPage.LIST_DENSITY, SettingsPage.LYRICS_STYLE) ->
                    settingsPage = SettingsPage.THEME
                tab == Tab.Settings && settingsPage != null -> {
                    if (returnToExplore) selectTab(Tab.Search)
                    settingsPage = null
                    returnToExplore = false
                }
                tab == Tab.Library && libraryPage != null -> libraryPage = null
                tab == Tab.Search && searchDownloads -> searchDownloads = false
                tab == Tab.Search && discoverPage == "bilibili" && model.biliBrowser.back() -> Unit
                tab == Tab.Search && discoverPage != null -> discoverPage = null
                else -> selectTab(Tab.Songs)
            }
        }
        BackHandler(infoVisible || metadataId != null || expandedQueue || expandedPlayer || tab != Tab.Songs || songsPage != null, onBack)

        val sharedBiliLink by model.sharedBiliLink.collectAsStateWithLifecycle()
        LaunchedEffect(sharedBiliLink, preferences.bilibiliEnabled) {
            val link = sharedBiliLink
            if (link != null && preferences.bilibiliEnabled && model.sharedBiliLink.compareAndSet(link, null)) {
                infoRoutes.clear()
                expandedQueue = false
                expandedPlayer = false
                metadataId = null
                searchDownloads = false
                discoverPage = "bilibili"
                selectTab(Tab.Search, false)
                model.pendingBiliInput.value = link
            }
        }
        LaunchedEffect(playerRequest) {
            if (playerRequest > 0) { infoRoutes.clear(); expandedQueue = false; metadataId = null; expandedPlayer = true }
        }
        LaunchedEffect(model, resources, configuration) { model.messages.collect { snackbar.showSnackbar(resources.getString(it)) } }

        LaunchedEffect(model) { model.textMessages.collect { snackbar.showSnackbar(it) } }

        val capturedLayer = Modifier.glassSource(pageLayers)
        val nestedPage = if (infoVisible) true else if (expandedPlayer) metadataId != null else when (tab) {
            Tab.Library -> libraryPage != null
            Tab.Settings -> settingsPage != null
            Tab.Search -> searchDownloads || discoverPage != null
            Tab.Songs -> songsPage != null
        }
        val importing by model.pluginImport.state.collectAsStateWithLifecycle()
        var updateDetails by rememberSaveable { mutableStateOf(false) }
        val viewingUpdate = !infoVisible && !expandedPlayer && metadataId == null &&
            tab == Tab.Settings && settingsPage == SettingsPage.UPDATE
        val installUpdate = rememberUpdateInstaller(model.updates)
        CompositionLocalProvider(LocalUpdateInstall provides installUpdate, LocalInfoRoutes provides infoRoutes, LocalLocateSong provides locate, LocalStylePage provides stylePage, LocalPageLayers provides pageLayers, LocalWallpaperLayers provides wallpaperLayers,
            LocalEditTrack provides { id -> metadataId = id; expandedQueue = false }) {
            Box(Modifier.fillMaxSize().imePadding().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
                Box(Modifier.fillMaxSize().then(capturedLayer)) {
                    ScreenWallpaper(model.themeImages, wallpaper, pageWallpapers, dark, pager,
                        !expandedPlayer && !infoVisible && metadataId == null, motion,
                        Modifier.matchParentSize().glassSource(wallpaperLayers))
                    if (nestedPage && LocalGlassEnabled.current) {
                        Box(Modifier.matchParentSize().background(MaterialTheme.colors.surface.copy(alpha = .17f)))
                    }
                    PageColumn(infoVisible || metadataId != null, Modifier.fillMaxSize().then(if (immersivePlayer) Modifier else Modifier.statusBarsPadding())) {
                        if (infoRoute != null) {
                            extensionPanels.InfoDetailScene(model, infoRoute)
                        } else if (expandedPlayer || metadataId != null) {
                            val focused = metadataId
                            if (focused == null) FullPlayer(model, now, { expandedQueue = true }, onBack) { metadataId = it.id }
                            else TrackMetadataScene(model, focused, now.song?.takeIf { it.id == focused }, onBack)
                        } else {
                            HorizontalPager(pager, Modifier.fillMaxSize(), key = { Tab.entries[it].name },
                                userScrollEnabled = !nestedPage && !expandedQueue) { position ->
                            val shown = Tab.entries[position]
                            val pageStyle = when (shown) {
                                Tab.Songs -> StylePage.SONGS
                                Tab.Library -> StylePage.LIBRARY
                                Tab.Search -> if (discoverPage == null) StylePage.EXPLORE else StylePage.TOOLS
                                Tab.Settings -> StylePage.SETTINGS
                            }
                            val pageNested = when (shown) {
                                Tab.Library -> libraryPage != null
                                Tab.Settings -> settingsPage != null
                                Tab.Search -> searchDownloads || discoverPage != null
                                Tab.Songs -> songsPage != null
                            }
                            val screenKey = when (shown) {
                                Tab.Library -> if (libraryPage == null) "Library" else "Library:$libraryPage:$group:$detailKey"
                                Tab.Settings -> "Settings:$settingsPage"
                                Tab.Songs -> "Songs:$songsPage"
                                Tab.Search -> if (searchDownloads) "Search:Downloads" else "Discover:$discoverPage"
                            }
                            val entrance = remember(shown) { androidx.compose.animation.core.Animatable(1f) }
                            var previous by remember(shown) { mutableStateOf(screenKey) }
                            var direction by remember(shown) { mutableIntStateOf(1) }
                            LaunchedEffect(screenKey, motion) {
                                val changed = previous != screenKey
                                // A quick back gesture can cancel the animation at either suspension point.
                                previous = screenKey
                                if (motion && changed) {
                                    direction = if (pageNested) 1 else -1
                                    entrance.snapTo(0f)
                                    entrance.animateTo(1f, tween(130))
                                } else entrance.snapTo(1f)
                            }
                            PageColumn(pageNested, Modifier.fillMaxSize().graphicsLayer {
                                translationX = (1f - entrance.value) * 24.dp.toPx() * direction
                                alpha = .55f + .45f * entrance.value
                            }) {
                            states.SaveableStateProvider(screenKey) {
                                CompositionLocalProvider(LocalStylePage provides pageStyle,
                                    LocalStageActive provides (shown == tab && !expandedQueue)) {
                                SectionDensity(shown, model) {
                                when (shown) {
                                    Tab.Songs -> when (songsPage) {
                                        SongsPage.HISTORY -> HistoryScene(model, bottomSpace, onBack)
                                        SongsPage.DOWNLOADS -> {
                                            BackOnly(onBack)
                                            DownloadsScene(model, bottomSpace)
                                        }
                                        null -> SongsScene(model, now.song?.id, bottomSpace,
                                            onHistory = { songsPage = SongsPage.HISTORY },
                                            onDownloads = { songsPage = SongsPage.DOWNLOADS },
                                            onFolders = {
                                                returnToExplore = false
                                                settingsPage = SettingsPage.FOLDERS
                                                selectTab(Tab.Settings)
                                            }, locateId = locateId, onLocated = { locateId = null })
                                    }
                                    Tab.Settings -> SettingsScene(
                                        settingsPage, model, preferences, bottomSpace,
                                        onOpen = {
                                            if (it == SettingsPage.UPDATE && settingsPage == SettingsPage.PLUGINS) updateDetails = true
                                            else settingsPage = it
                                        }, onBack = onBack, onPermissions = askPermission,
                                        onImport = { chooseAudio.launch(arrayOf("audio/*", "application/ogg", "application/x-flac")) },
                                    )
                                    Tab.Library -> when (libraryPage) {
                                        LibraryPage.GROUP -> GroupDetailScene(model, group, detailKey, detailTitle, now.song?.id, bottomSpace, onBack)
                                        LibraryPage.PLAYLIST -> PlaylistDetailScene(model, detailKey.toLong(), detailTitle, now.song?.id, bottomSpace, onBack)
                                        null -> LibraryScene(
                                            model, now.song?.id, bottomSpace, libraryCategory, { libraryCategory = it },
                                            onGroup = { filter, key, title ->
                                                group = filter; detailKey = key; detailTitle = title; libraryPage = LibraryPage.GROUP
                                            },
                                            onPlaylist = { id, name ->
                                                detailKey = id.toString(); detailTitle = name; libraryPage = LibraryPage.PLAYLIST
                                            },
                                        )
                                    }
                                    Tab.Search -> if (searchDownloads) {
                                        BackOnly(onBack)
                                        DownloadsScene(model, bottomSpace)
                                    } else when (val module = discoverPage) {
                                        null -> DiscoverScene(model, bottomSpace, { discoverPage = it }, { searchDownloads = true }, managePlugins)
                                        else -> ExtensionPage(module, model, now, bottomSpace, onBack, managePlugins,
                                            onFolders = {
                                                returnToExplore = true
                                                settingsPage = SettingsPage.FOLDERS
                                                selectTab(Tab.Settings)
                                            }, downloads = { searchDownloads = true })
                                    }
                                }
                                }
                                }
                            }
                            }
                            }
                        }
                    }
                }
                if (showChrome) {
                    BottomChrome(
                        tab, now, pageLayers.liquid, model,
                        pagePosition = { pager.currentPage + pager.currentPageOffsetFraction }, animate = motion,
                        onTab = { next, animatePage ->
                            if (next == Tab.Songs) songsPage = null
                            if (next == Tab.Search && tab == Tab.Search) { discoverPage = null; searchDownloads = false }
                            if (next == Tab.Library) {
                                libraryPage = null
                                if (tab != Tab.Library) libraryCategory = null
                            }
                            if (next == Tab.Settings || tab == Tab.Settings) {
                                settingsPage = null
                                returnToExplore = false
                            }
                            selectTab(next, animatePage)
                        },
                        onOpenPlayer = { expandedQueue = false; metadataId = null; expandedPlayer = true },
                        onOpenQueue = { expandedQueue = true },
                        modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { chromePx = it.height },
                    )
                }
                if (expandedQueue) QueueSheet(model, now) { expandedQueue = false }
                // Keep the underlying edit or plugin session mounted while reviewing release details.
                if (updateDetails) GlassAlert({ updateDetails = false }, title = { ScriptText(stringResource(R.string.update_title)) },
                    text = { UpdateScene(model.updates, 0.dp) },
                    confirmButton = { PillAction({ updateDetails = false }) { ScriptText(stringResource(android.R.string.ok)) } })
                UpdateOverlay(model.updates, bottomSpace, viewingUpdate || updateDetails,
                    importing != null || expandedQueue || keyboard || sharedBiliLink != null) {
                    if (metadataId != null || infoVisible || expandedPlayer || discoverPage != null || nestedPage &&
                        !(tab == Tab.Settings && settingsPage == SettingsPage.ABOUT)) updateDetails = true
                    else {
                        settingsPage = SettingsPage.UPDATE
                        returnToExplore = false
                        selectTab(Tab.Settings, false)
                    }
                }
                PluginImportSheet(model, open = { pluginId ->
                    showPluginDestination()
                    searchDownloads = false
                    discoverPage = pluginId
                    selectTab(Tab.Search)
                }, manage = managePlugins)
                SnackbarHost(
                    snackbar, Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = bottomSpace + if (showChrome) 4.dp else 32.dp),
                )
            }
        }
    }
}

private enum class LibraryPage { GROUP, PLAYLIST }
private enum class SongsPage { HISTORY, DOWNLOADS }
