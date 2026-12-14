package app.semplice.player.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.semplice.player.MainViewModel
import app.semplice.player.R
import app.semplice.player.ai.AiTask
import app.semplice.player.data.DiscoverModule
import app.semplice.player.data.PlayerLayout
import app.semplice.player.playback.AlarmPlan
import app.semplice.player.playback.NowPlaying
import app.semplice.player.playback.QueueSong
import kotlin.math.roundToInt

private enum class SongPanel(val title: Int) {
    LYRICS(R.string.zeta_title_lyrics),
    DISPLAY(R.string.zeta_lyrics_style),
    MOTION(R.string.lyric_animation),
    DESKTOP(R.string.desktop_lyrics),
    CLEAR(R.string.player_reset_lyrics),
    MORE(R.string.zeta_track_actions),
    AI(R.string.ai_tools);

    fun back(): SongPanel? = when (this) {
        DISPLAY, MOTION, DESKTOP, CLEAR -> LYRICS
        else -> null
    }
}

/** Both pager pages share these actions. Changing track closes only track-specific sheets. */
@Composable
internal fun PlayerTools(model: MainViewModel, now: NowPlaying, song: QueueSong, colors: PlayerPalette,
    local: Boolean, online: Boolean, starred: Boolean, imported: Boolean, aiEnabled: Boolean,
    lyricReady: Boolean, hasLyrics: Boolean,
    addPlaylist: () -> Unit, locate: () -> Unit, language: () -> Unit, showInfo: () -> Unit,
    pick: () -> Unit, effects: () -> Unit, comments: (() -> Unit)?,
    changeCover: () -> Unit, lyricAction: (LyricAction) -> Unit,
    onlineLyrics: (() -> Unit)?) {
    var panel by rememberSaveable(song.entryId) { mutableStateOf<SongPanel?>(null) }
    var playback by rememberSaveable { mutableStateOf(false) }
    var task by remember(song.entryId) { mutableStateOf<AiTask?>(null) }
    val settings = LocalStyleSettings.current
    val metadata = local && settings.supports(DiscoverModule.AI, Capability.METADATA, aiEnabled)
    val covers = local && settings.supports(DiscoverModule.AI, Capability.COVER, aiEnabled)
    val showAI = metadata || covers
    val context = LocalContext.current.applicationContext
    val alarm by remember(context) { AlarmPlan.observe(context) }.collectAsStateWithLifecycle(null)
    val deadline by model.sleep.deadline.collectAsStateWithLifecycle()
    val timer = sleepStatus(deadline)
    val alarmLabel = alarm?.let { stringResource(R.string.zeta_alarm_label, alarmText(it.hour, it.minute)) }
    val count = 3 + (if (online || local) 1 else 0) + (if (showAI) 1 else 0)

    BoxWithConstraints(Modifier.fillMaxWidth().testTag("player-tool-row")) {
        val minimum = 48.dp * count
        val available = maxWidth
        // Only ultra-narrow split windows need horizontal scrolling.
        Row(Modifier.then(if (available < minimum) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
            .width(maxOf(available, minimum)), verticalAlignment = Alignment.CenterVertically) {
            if (online) PlayerToolButton(Glyph.Download, stringResource(R.string.player_tool_download),
                stringResource(R.string.zeta_download_audio), colors, "player-download", { model.downloadPlaying(song) })
            else if (local) PlayerToolButton(if (starred) Glyph.HeartOn else Glyph.Heart,
                stringResource(R.string.player_tool_favorite),
                stringResource(if (starred) R.string.favorite_remove else R.string.favorite_add), colors,
                "player-favorite", { model.toggleFavorite(song.id) }, tint = if (starred) Color(0xFFFF526F) else colors.ink)
            PlayerToolButton(Glyph.Lyrics, stringResource(R.string.player_lyrics), stringResource(R.string.zeta_title_lyrics),
                colors, "player-lyrics-tools", { panel = SongPanel.LYRICS })
            PlayerToolButton(Glyph.PlaybackControls, stringResource(R.string.player_tool_volume),
                listOfNotNull(stringResource(R.string.zeta_audio_controls), timer, alarmLabel).joinToString(" · "),
                colors, "volume-speed", { playback = true }, marked = timer != null || alarm != null)
            if (showAI) PlayerToolButton(Glyph.AudioAI, stringResource(R.string.player_tool_ai),
                stringResource(R.string.ai_tools), colors, "player-ai", { panel = SongPanel.AI })
            PlayerToolButton(Glyph.More, stringResource(R.string.player_tool_more), stringResource(R.string.more),
                colors, "player-more", { panel = SongPanel.MORE })
        }
    }
    if (playback) PlaybackPanel(model, now, timer, alarm, { playback = false }) {
        playback = false
        effects()
    }

    if (showAI) task?.let { action -> extensionPanels.AiBatchDialog(model, setOf(song.id), action, true) { task = null } }
    else LaunchedEffect(showAI) {
        if (panel == SongPanel.AI) panel = null
        task = null
    }

    val page = panel ?: return
    fun closeThen(action: () -> Unit) { panel = null; action() }
    val rootScroll = rememberScrollState()
    DetailPanel(stringResource(page.title), { panel = page.back() }, Modifier.testTag("player-panel-" + page.name)) {
        key(page) {
            val scroll = if (page.back() == null) rootScroll else rememberScrollState()
            Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 10.dp)) {
                when (page) {
                    SongPanel.MORE -> {
                        PanelRow(stringResource(R.string.add_to_playlist), glyph = Glyph.PlaylistAdd,
                            modifier = Modifier.testTag("player-playlist")) { closeThen(addPlaylist) }
                        if (local) PanelRow(stringResource(R.string.locate_song), glyph = Glyph.Locate,
                            modifier = Modifier.testTag("player-locate")) { closeThen(locate) }
                        PanelRow(stringResource(R.string.metadata_title), glyph = Glyph.Info,
                            modifier = Modifier.testTag("show-metadata")) { closeThen(showInfo) }
                        if (local) {
                            val custom by produceState(false, song.id) { value = model.covers.hasOverride(song.id) }
                            SectionHeader(stringResource(R.string.player_cover))
                            PanelRow(stringResource(R.string.cover_change), glyph = Glyph.Wallpaper) { closeThen(changeCover) }
                            if (custom) PanelRow(stringResource(R.string.cover_reset), glyph = Glyph.Restore) {
                                closeThen { model.changeCover(song.id, null) }
                            }
                        }
                        if (comments != null) PanelRow(stringResource(R.string.player_comments), glyph = Glyph.Comment,
                            modifier = Modifier.testTag("player-comments")) { closeThen(comments) }
                    }
                    SongPanel.LYRICS -> {
                        PanelRow(stringResource(R.string.song_language), glyph = Glyph.Translate,
                            modifier = Modifier.testTag("lyric-bilingual")) { closeThen(language) }
                        PanelRow(stringResource(R.string.zeta_edit_lyrics), glyph = Glyph.Edit,
                            modifier = Modifier.testTag("player-edit-lyrics"), enabled = lyricReady) {
                            closeThen { lyricAction(LyricAction.EDIT) }
                        }
                        if (onlineLyrics != null) PanelRow(stringResource(R.string.online_lyrics), glyph = Glyph.Search,
                            modifier = Modifier.testTag("player-search-lyrics")) { closeThen(onlineLyrics) }
                        PanelRow(stringResource(R.string.desktop_lyrics), glyph = Glyph.Overlay,
                            modifier = Modifier.testTag("player-desktop-lyrics")) { panel = SongPanel.DESKTOP }
                        SectionHeader(stringResource(R.string.zeta_lyrics_style))
                        PanelRow(stringResource(R.string.zeta_lyric_layers), glyph = Glyph.Layers) { panel = SongPanel.DISPLAY }
                        PanelRow(stringResource(R.string.lyric_animation), glyph = Glyph.LyricStyle) { panel = SongPanel.MOTION }
                        if (hasLyrics) ScriptText(stringResource(R.string.lyric_line_hint),
                            Modifier.padding(vertical = 8.dp), color = supportingColor(), style = MaterialTheme.typography.body2)
                        if (aiEnabled && (local || hasLyrics)) {
                            SectionHeader(stringResource(R.string.zeta_lyrics_ai))
                            if (local) {
                                PanelRow(stringResource(R.string.ai_find_lyrics), glyph = Glyph.AudioAI, enabled = lyricReady) {
                                    closeThen { lyricAction(LyricAction.FIND) }
                                }
                                PanelRow(stringResource(R.string.lyric_ai_transcribe), glyph = Glyph.Music,
                                    modifier = Modifier.testTag("player-ai-transcribe"), enabled = lyricReady) {
                                    closeThen { lyricAction(LyricAction.TRANSCRIBE) }
                                }
                            }
                            if (hasLyrics) PanelRow(stringResource(R.string.lyric_ai_format), glyph = Glyph.Reorder,
                                enabled = lyricReady) { closeThen { lyricAction(LyricAction.FORMAT) } }
                        }
                        SectionHeader(stringResource(R.string.zeta_manage_lyrics))
                        PanelRow(stringResource(R.string.zeta_import_lyrics), glyph = Glyph.Import) { closeThen(pick) }
                        if (imported) PanelRow(stringResource(R.string.player_reset_lyrics), glyph = Glyph.Trash) {
                            panel = SongPanel.CLEAR
                        }
                    }
                    SongPanel.DISPLAY -> {
                        ValueSlider(stringResource(R.string.lyrics_scale), LocalStyleSettings.current.visual.lyricsScale,
                            70..180, "%", { value -> model.editVisual { it.copy(lyricsScale = value) } }, "player-lyrics-scale")
                        LyricTranslationSize(model)
                        LyricLayerOptions()
                    }
                    SongPanel.MOTION -> LyricDisplayOptions(model, effectsOnly = true)
                    SongPanel.DESKTOP -> DesktopLyricsOptions(model)
                    SongPanel.CLEAR -> {
                        ScriptText(stringResource(R.string.zeta_remove_lyrics_hint), Modifier.padding(vertical = 12.dp))
                        PillAction({ closeThen { model.clearLyrics(song.id) } }, enabled = imported) {
                            ScriptText(stringResource(R.string.player_reset_lyrics), color = MaterialTheme.colors.error)
                        }
                    }
                    SongPanel.AI -> if (showAI) {
                        if (metadata) PanelRow(stringResource(R.string.ai_fix_metadata), glyph = Glyph.Tag,
                            modifier = Modifier.testTag("player-ai-tags")) { closeThen { task = AiTask.METADATA } }
                        if (covers) PanelRow(stringResource(R.string.ai_find_covers), glyph = Glyph.Wallpaper,
                            modifier = Modifier.testTag("player-ai-cover")) { closeThen { task = AiTask.COVER } }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.PlayerToolButton(glyph: Glyph, label: String, description: String, colors: PlayerPalette,
    tag: String, click: () -> Unit, tint: Color = colors.ink, marked: Boolean = false) {
    val style = LocalStyleSettings.current.visual
    Column(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
        .semantics { contentDescription = description }.testTag(tag)
        .clickable(role = Role.Button, onClick = click).padding(vertical = 5.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            GlyphIcon(glyph, tint = tint, size = 23.dp)
            if (marked) Box(Modifier.align(Alignment.TopEnd).offset(x = 5.dp).size(7.dp)
                .background(colors.accent, CircleShape).testTag("playback-timer-indicator"))
        }
        if (!style.iconOnly && style.playerLayout != PlayerLayout.MINIMAL) {
            ScriptText(label, Modifier.padding(top = 4.dp), color = colors.secondary, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.caption)
        }
    }
}

internal fun seekBubbleLeft(width: Int, bubble: Int, position: Long, duration: Long): Int {
    val center = ((position.coerceAtLeast(0).toDouble() / duration.coerceAtLeast(1)).coerceAtMost(1.0) * width).roundToInt()
    return (center - bubble / 2).coerceIn(0, (width - bubble).coerceAtLeast(0))
}
