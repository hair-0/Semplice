package app.semplice.player.design

import app.semplice.player.R

internal enum class LibraryTask(val label: Int) {
    METADATA(R.string.ai_fix_metadata), TRANSCRIBE(R.string.lyric_ai_transcribe), SEARCH(R.string.ai_find_lyrics),
    LANGUAGE(R.string.song_language), COVER(R.string.ai_find_covers)
}
