package app.semplice.player.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.semplice.player.R

internal enum class Glyph(@DrawableRes val image: Int) {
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
    Lightbulb(R.drawable.lucide_lightbulb),
    Discover(R.drawable.lucide_discover),
    Sequential(R.drawable.lucide_sequential),
    Lyrics(R.drawable.lucide_lyrics)
}

@Composable
internal fun GlyphIcon(glyph: Glyph, description: String? = null, tint: Color = LocalContentColor.current, size: Dp = 24.dp) {
    Icon(painterResource(glyph.image), description, Modifier.size(size), tint)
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
        GlyphIcon(glyph, description, if (enabled) tint else tint.copy(alpha = .37f))
    }
}
