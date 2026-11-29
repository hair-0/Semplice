package app.semplice.player.design

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.library.TrackFilter
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.flow.StateFlow

@Composable
fun SempliceApp(model: MainViewModel, playerRequests: StateFlow<Int>) {
    val preferences by model.settings.collectAsStateWithLifecycle()
    SempliceTheme(preferences.dynamicColor) {
        val context = LocalContext.current
        val resources = LocalResources.current
        val configuration = LocalConfiguration.current
        val density = LocalDensity.current
        val now by model.playback.now.collectAsStateWithLifecycle()
        val states = rememberSaveableStateHolder()
        val snackbar = remember { SnackbarHostState() }
        var tab by rememberSaveable { mutableStateOf(Tab.Library) }
        var page by rememberSaveable { mutableStateOf("") }
        var detailKey by rememberSaveable { mutableStateOf("") }
        var detailTitle by rememberSaveable { mutableStateOf("") }
        var group by rememberSaveable { mutableStateOf(TrackFilter.ALL) }
        var sourceMode by rememberSaveable { mutableStateOf(false) }
        var sourceFilter by rememberSaveable { mutableStateOf("") }
        var expandedPlayer by rememberSaveable { mutableStateOf(false) }
        var expandedQueue by rememberSaveable { mutableStateOf(false) }
        var requestedAudio by rememberSaveable { mutableStateOf(false) }
        val playerRequest by playerRequests.collectAsStateWithLifecycle()
        val keyboard = WindowInsets.ime.getBottom(density) > 0
        var chromePx by remember { mutableIntStateOf(0) }
        val showChrome = !expandedPlayer && !keyboard
        val bottomSpace = if (showChrome) with(density) { chromePx.toDp() }.coerceAtLeast(82.dp) else 0.dp
        val backdrop = if (showChrome && preferences.glass && Build.VERSION.SDK_INT >= 33) rememberLayerBackdrop() else null

        val chooseAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { model.importAudio(it) }
        }
        val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            model.library.requestScan()
        }
        val openSettings: () -> Unit = {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
        }
        val askPermission: () -> Unit = {
            val permission = model.library.audioPermission
            if (requestedAudio && context.activity()?.shouldShowRequestPermissionRationale(permission) == false) openSettings()
            else {
                requestedAudio = true
                grant.launch(permission)
            }
        }
        val onBack: () -> Unit = {
            when {
                expandedQueue -> expandedQueue = false
                expandedPlayer -> expandedPlayer = false
                page.isNotEmpty() -> page = ""
                else -> tab = Tab.Library
            }
        }
        BackHandler(expandedPlayer || page.isNotEmpty() || tab != Tab.Library, onBack)

        LaunchedEffect(playerRequest) {
            if (playerRequest > 0) { expandedQueue = false; expandedPlayer = true }
        }
        LaunchedEffect(model, resources, configuration) { model.messages.collect { snackbar.showSnackbar(resources.getString(it)) } }

        val capturedLayer = if (backdrop == null) Modifier else Modifier.layerBackdrop(backdrop)
        Box(Modifier.fillMaxSize().imePadding().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
            Column(Modifier.fillMaxSize().then(capturedLayer).background(MaterialTheme.colors.background).statusBarsPadding()) {
                if (expandedPlayer) {
                    FullPlayer(model, now, expandedQueue, { expandedQueue = it }, onBack)
                } else {
                    val screenKey = tab.name + ":" + page + ":" + if (page.isNotEmpty()) detailKey else ""
                    states.SaveableStateProvider(screenKey) {
                        when (page) {
                            "settings" -> SettingsScene(
                                model, preferences, bottomSpace, onBack, openSettings,
                                onImport = { chooseAudio.launch(arrayOf("audio/*", "application/ogg", "application/x-flac")) },
                            )
                            "downloads" -> DownloadsScene(model, bottomSpace, onBack)
                            "group" -> GroupDetailScene(model, group, detailKey, detailTitle, now.song?.id, bottomSpace, onBack)
                            "playlist" -> PlaylistDetailScene(model, detailKey.toLong(), detailTitle, now.song?.id, bottomSpace, onBack)
                            else -> when (tab) {
                                Tab.Library -> LibraryScene(
                                    model, now.song?.id, bottomSpace,
                                    onPermission = askPermission,
                                    onImport = { chooseAudio.launch(arrayOf("audio/*", "application/ogg", "application/x-flac")) },
                                    onSettings = { detailKey = ""; page = "settings" },
                                    onGroup = { filter, key, title ->
                                        group = filter; detailKey = key; detailTitle = title; page = "group"
                                    },
                                    onPlaylist = { id, name ->
                                        detailKey = id.toString(); detailTitle = name; page = "playlist"
                                    },
                                )
                                Tab.Search -> SearchScene(
                                    model, now.song?.id, sourceMode, sourceFilter, bottomSpace,
                                    onMode = { sourceMode = it }, onSource = { sourceFilter = it },
                                )
                                Tab.Sources -> SourcesScene(
                                    model, bottomSpace, onDownloads = { detailKey = ""; page = "downloads" },
                                    onBrowse = { id ->
                                        sourceMode = true; sourceFilter = id; page = ""; tab = Tab.Search
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (showChrome) {
                BottomChrome(
                    tab, now, backdrop, model,
                    onTab = { next -> page = ""; tab = next },
                    onOpenPlayer = { expandedQueue = false; expandedPlayer = true },
                    modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { chromePx = it.height },
                )
            }
            SnackbarHost(
                snackbar, Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = bottomSpace + if (showChrome) 4.dp else 32.dp),
            )
        }
    }
}
