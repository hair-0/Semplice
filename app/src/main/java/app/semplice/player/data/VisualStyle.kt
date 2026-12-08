package app.semplice.player.data

import kotlinx.serialization.Serializable

@Serializable enum class SurfaceMaterial { LIQUID, FROSTED, SOLID }
enum class FontSlot { ENGLISH, CHINESE, NUMBERS }
enum class HomeCard { HISTORY, DOWNLOADS }
enum class DiscoverModule { BILIBILI, LYRICS, AI, DOWNLOADS }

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
    val miniHeight: Int = 60,
    val miniWidth: Int = 100,
) {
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
            local?.material ?: cards.material ?: SurfaceMaterial.SOLID)
    }
}

internal fun <T : Enum<T>> restoredOrder(raw: String?, all: List<T>) =
    (raw.orEmpty().split(',').mapNotNull { name -> all.firstOrNull { it.name == name } } + all).distinct()
