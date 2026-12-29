package app.semplice.player.data

import kotlinx.serialization.Serializable

internal enum class GlassQuality { ECO, BALANCED, HIGH }

// SPECTRUM is a decoding value for gamma presets and backups.
@Serializable enum class CoverPresentation { STATIC, VINYL, SPECTRUM }
@Serializable enum class PlayerLayout {
    CLASSIC, VINYL, IMMERSIVE, MINIMAL;

    // Keep VINYL decodable for epsilon backups. Record animation belongs to the cover.
    companion object { val choices = listOf(CLASSIC, IMMERSIVE, MINIMAL) }
}
@Serializable enum class SpectrumStyle { DOTS, WAVE, BARS }
@Serializable enum class ContrastMode { AUTO, BACKED, HIGH }
@Serializable enum class SurfaceMaterial { LIQUID, FROSTED, SOLID }
@Serializable enum class PlaylistHeader { SIDE, CENTER, BANNER }
enum class StylePage { GLOBAL, SONGS, LIBRARY, EXPLORE, SETTINGS, PLAYER, LYRICS, QUEUE, TOOLS }
enum class TextRole { ALL, TITLE, BODY, CONTROLS, LYRICS, TRANSLATION, PRONUNCIATION }
@Serializable data class TextTuning(val english: String? = null, val chinese: String? = null,
    val englishSize: Int = 100, val chineseSize: Int = 100, val weight: Int? = null)
enum class FontSlot { ENGLISH, CHINESE, NUMBERS }
enum class HomeCard { HISTORY, DOWNLOADS }
enum class DiscoverModule { BILIBILI, LYRICS, AI, YOUTUBE, BATCH, STATS, AI_STATS }

@Serializable
data class CardTuning(val radius: Int? = null, val opacity: Int? = null, val material: SurfaceMaterial? = null)

@Serializable
data class VisualStyle(
    val material: SurfaceMaterial? = null,
    val english: String = "system",
    val chinese: String = "system",
    val numbers: String = "script",
    val cards: CardTuning = CardTuning(),
    val history: CardTuning? = null,
    val downloads: CardTuning? = null,
    val globalWallpaper: Boolean = false,
    val playerBackgrounds: Map<String, PlayerBackground> = emptyMap(),
    val panelOpacity: Int = 92,
    val panelFrost: Int = 65,
    val wallpapers: Map<String, ThemeBackground> = emptyMap(),
    val typeOverrides: Map<String, TextTuning> = emptyMap(),
    val queueOpacity: Int = 85,
    val gridLibrary: Set<String> = emptySet(),
    val pinchSongRows: Boolean = true,
    val songRowHeight: Int = 65,
    val playlistHeader: PlaylistHeader = PlaylistHeader.SIDE,
    val pageMotion: Boolean = true,
    val showHeaderDivider: Boolean = true,
    val pinchSections: Boolean = true,
    val settingsDensity: Int = 2,
    val exploreDensity: Int = 2,
    val glassGravity: Boolean = true,
    val gravityPower: Int = 55,
    val dispersion: Int = 55,
    val rebound: Int = 45,
    // Keep the original boolean readable for older presets and archives.
    val efficientGlass: Boolean = false,
    val detailedGlass: Boolean = false,
    val contrastMode: ContrastMode = ContrastMode.AUTO,
    val inlineShortcuts: Boolean = true,
    val miniControls: Int = 52,
    val coverRadius: Int = 20,
    val roundCover: Boolean = false,
    val playerLayout: PlayerLayout = PlayerLayout.CLASSIC,
    val coverPresentation: CoverPresentation = CoverPresentation.STATIC,
    val playerRoundCover: Boolean? = null,
    val playerCoverRadius: Int? = null,
    val staticSpectrum: Boolean = false,
    val vinylSpectrum: Boolean = false,
    val spectrumStyle: SpectrumStyle = SpectrumStyle.DOTS,
    val spectrumOpacity: Int = 18,
    val artworkPalette: Boolean = false,
    val iconOnly: Boolean = false,
    val statisticsArtwork: Boolean = true,
    val lyricsScale: Int = 100,
    val translationScale: Int = 80,
    val lyricEffects: Set<String> = setOf("SMOOTH", "FADE", "SCALE"),
    val lyricMotionStrength: Int = 65,
    val lyricMotionSpeed: Int = 100,
    val lyricLeadMs: Int = 0,
    val lyricLineSpacing: Int = 10,
    val scrollThumb: Int = 3,
    val showScrollThumb: Boolean = true,
    val seekStyle: Int = 1,
    val seekThicknessDp: Int? = null,
    val tabHaptics: Boolean = true,
    val banner: PixelSceneOptions = PixelSceneOptions(),
    val pinchLibrary: Boolean = true,
    val libraryDensities: Map<String, Int> = emptyMap(),
    val pillColor: Int? = null,
    val miniHeight: Int = 60,
    val miniWidth: Int = 100,
) {
    internal val glassQuality: GlassQuality get() = when {
        efficientGlass -> GlassQuality.ECO
        detailedGlass -> GlassQuality.HIGH
        else -> GlassQuality.BALANCED
    }
    internal fun withGlassQuality(quality: GlassQuality) = copy(
        efficientGlass = quality == GlassQuality.ECO, detailedGlass = quality == GlassQuality.HIGH)

    val seekThickness: Int get() = seekThicknessDp?.coerceIn(2, 12) ?: if (seekStyle == 1) 9 else 3
    val vinylCover: Boolean get() = playerLayout == PlayerLayout.VINYL || coverPresentation == CoverPresentation.VINYL
    val spectrumEnabled: Boolean get() = if (vinylCover)
        vinylSpectrum else staticSpectrum
    val playerCoverIsRound: Boolean get() = playerRoundCover ?: roundCover
    val playerRadius: Int get() = (playerCoverRadius ?: coverRadius).coerceIn(0, 40)

    fun normalizedCoverStyle(): VisualStyle = when {
        playerLayout == PlayerLayout.VINYL -> copy(
            playerLayout = PlayerLayout.CLASSIC,
            coverPresentation = CoverPresentation.VINYL,
            staticSpectrum = staticSpectrum || coverPresentation == CoverPresentation.SPECTRUM,
        )
        coverPresentation == CoverPresentation.SPECTRUM ->
            copy(coverPresentation = CoverPresentation.STATIC, staticSpectrum = true)
        else -> this
    }

    fun font(slot: FontSlot) = when (slot) {
        FontSlot.ENGLISH -> english
        FontSlot.CHINESE -> chinese
        FontSlot.NUMBERS -> numbers
    }
    fun withFont(slot: FontSlot, value: String) = when (slot) {
        FontSlot.ENGLISH -> copy(english = value)
        FontSlot.CHINESE -> copy(chinese = value)
        FontSlot.NUMBERS -> copy(numbers = value)
    }
    fun card(home: HomeCard?, defaultRadius: Int, defaultOpacity: Int): CardTuning {
        val local = when (home) {
            HomeCard.HISTORY -> history
            HomeCard.DOWNLOADS -> downloads
            null -> null
        }
        return CardTuning((local?.radius ?: cards.radius ?: defaultRadius).coerceIn(0, 40),
            (local?.opacity ?: cards.opacity ?: defaultOpacity).coerceIn(0, 100),
            local?.material ?: cards.material ?: material ?: SurfaceMaterial.LIQUID)
    }
}

internal fun <T : Enum<T>> restoredOrder(raw: String?, all: List<T>) =
    (raw.orEmpty().split(',').mapNotNull { name -> all.firstOrNull { it.name == name } } + all).distinct()
