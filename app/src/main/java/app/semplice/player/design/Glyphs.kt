package app.semplice.player.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.R

internal enum class Glyph(@DrawableRes val image: Int) {
    AiStats(R.drawable.smp_ai_stats),
    Help(R.drawable.smp_help),
    ArchiveMusic(R.drawable.smp_archive_music),
    Locate(R.drawable.lucide_locate),
    Grid(R.drawable.lucide_grid),
    Wallpaper(R.drawable.lucide_wallpaper),
    Layers(R.drawable.lucide_layers),
    Drop(R.drawable.lucide_drop),
    Book(R.drawable.lucide_book),
    Tag(R.drawable.lucide_tag),
    GitHub(R.drawable.lucide_github),
    Folder(R.drawable.lucide_folder),
    Library(R.drawable.lucide_library),
    Search(R.drawable.lucide_search),
    Source(R.drawable.lucide_source),
    Settings(R.drawable.lucide_settings),
    Back(R.drawable.lucide_back),
    Down(R.drawable.lucide_down),
    Forward(R.drawable.lucide_forward),
    Import(R.drawable.lucide_import),
    Reload(R.drawable.lucide_reload),
    Play(R.drawable.lucide_play),
    Pause(R.drawable.lucide_pause),
    Previous(R.drawable.lucide_previous),
    Next(R.drawable.lucide_next),
    Shuffle(R.drawable.lucide_shuffle),
    Repeat(R.drawable.lucide_repeat),
    RepeatOne(R.drawable.lucide_repeatone),
    Queue(R.drawable.lucide_queue),
    Music(R.drawable.lucide_music),
    Heart(R.drawable.lucide_heart),
    HeartOn(R.drawable.lucide_hearton),
    More(R.drawable.lucide_more),
    Sort(R.drawable.lucide_sort),
    Close(R.drawable.lucide_close),
    Plus(R.drawable.lucide_plus),
    Minus(R.drawable.lucide_minus),
    Download(R.drawable.lucide_download),
    Check(R.drawable.lucide_check),
    Up(R.drawable.lucide_up),
    Trash(R.drawable.lucide_trash),
    ArrowDown(R.drawable.lucide_arrowdown),
    Brightness(R.drawable.lucide_brightness),
    Moon(R.drawable.lucide_moon),
    Language(R.drawable.lucide_language),
    Info(R.drawable.lucide_info),
    Clock(R.drawable.lucide_clock),
    Edit(R.drawable.lucide_edit),
    Reorder(R.drawable.lucide_reorder),
    Share(R.drawable.lucide_share),
    Star(R.drawable.lucide_star),
    StarOn(R.drawable.lucide_staron),
    Comment(R.drawable.lucide_comment),
    Equalizer(R.drawable.lucide_equalizer),
    MultiSelect(R.drawable.lucide_multiselect),
    Puzzle(R.drawable.lucide_puzzle),
    Palette(R.drawable.lucide_palette),
    Translate(R.drawable.smp_translate),
    AudioAI(R.drawable.smp_audioai),
    Volume(R.drawable.smp_volume),
    PlaybackControls(R.drawable.smp_playback_controls),
    Speed(R.drawable.smp_speed),
    Batch(R.drawable.smp_batch),
    Chart(R.drawable.smp_chart),
    Pages(R.drawable.smp_pages),
    Storage(R.drawable.smp_storage),
    Update(R.drawable.smp_update),
    Log(R.drawable.smp_log),
    Mini(R.drawable.smp_mini),
    Controls(R.drawable.smp_controls),
    Permission(R.drawable.smp_permission),
    Archive(R.drawable.smp_archive),
    Youtube(R.drawable.smp_youtube),
    Bili(R.drawable.smp_bili),
    Overlay(R.drawable.smp_overlay),
    Pixel(R.drawable.smp_pixel),
    Density(R.drawable.smp_density),
    Restore(R.drawable.smp_restore),
    Timer(R.drawable.smp_timer),
    Install(R.drawable.smp_install),
    Pin(R.drawable.smp_pin),
    DownloadManager(R.drawable.smp_download_manager),
    ListView(R.drawable.smp_list_view),
    Font(R.drawable.smp_font),
    LyricStyle(R.drawable.smp_lyric_style),
    Launcher(R.drawable.smp_launcher),
    Preferences(R.drawable.smp_preferences),
    MediaAccess(R.drawable.smp_media_access),
    Cards(R.drawable.smp_cards),
    PlaylistAdd(R.drawable.smp_playlist_add),
    PlaylistRemove(R.drawable.smp_playlist_remove),
    Playlist(R.drawable.smp_playlist),
    Artist(R.drawable.smp_artist),
    ExportConfig(R.drawable.smp_export_config),
    SongLanguage(R.drawable.smp_song_language),
    External(R.drawable.smp_external),
    Discover(R.drawable.lucide_discover),
    Sequential(R.drawable.lucide_sequential),
    Lyrics(R.drawable.lucide_lyrics)
}

@Composable
internal fun GlyphIcon(glyph: Glyph, description: String? = null, tint: Color = LocalContentColor.current, size: Dp = 24.dp) {
    val painter = painterResource(glyph.image)
    val shape = Modifier.size(size)
    val ink = if (LocalPlayerPhotoHalo.current && tint != Color.Unspecified) {
        val halo = if (tint.luminance() > .179f) Color.Black else Color.White
        val filter = ColorFilter.tint(halo.copy(alpha = .48f * tint.alpha))
        shape.drawBehind {
            val shift = .8.dp.toPx()
            translate(shift, shift) { with(painter) { draw(this@drawBehind.size, colorFilter = filter) } }
            translate(-shift, -shift) { with(painter) { draw(this@drawBehind.size, colorFilter = filter) } }
        }
    } else shape
    Icon(painter, description, ink, tint)
}

@Composable
internal fun GlyphButton(
    glyph: Glyph,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    enabled: Boolean = true,
) {
    IconButton(onClick, modifier = modifier, enabled = enabled) {
        GlyphIcon(glyph, description, if (enabled) controlInk(tint) else tint.copy(alpha = .37f))
    }
}
