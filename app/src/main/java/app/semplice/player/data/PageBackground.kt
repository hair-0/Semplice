package app.semplice.player.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

@Serializable(with = BackgroundSourceCodec::class)
enum class BackgroundSource { GLOBAL, COVER, CUSTOM, SOLID }

internal object BackgroundSourceCodec : KSerializer<BackgroundSource> {
    override val descriptor = PrimitiveSerialDescriptor("PlayerBackgroundSource", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: BackgroundSource) = encoder.encodeString(value.name)
    override fun deserialize(decoder: Decoder): BackgroundSource {
        val name = decoder.decodeString()
        return BackgroundSource.entries.find { it.name == name } ?: BackgroundSource.GLOBAL
    }
}

@Serializable
data class PlayerBackground(val source: BackgroundSource = BackgroundSource.GLOBAL, val color: Int? = null)

internal data class PageBackground(
    val source: BackgroundSource,
    val wallpaper: ThemeBackground? = null,
    val solid: Int? = null,
    val inherited: Boolean = false,
)

// Freeze the beta decision before the layout, global switch or artwork tint can change it.
// Stored, inactive wallpapers remain ordinary assets referenced by presets and backups.
internal fun VisualStyle.withPlayerDefaults(): VisualStyle {
    if (ThemePack.entries.all { it.name in playerBackgrounds } &&
        panelOpacity in 50..100 && panelFrost in 0..100) return this
    val choices = ThemePack.entries.associate { pack ->
        pack.name to (playerBackgrounds[pack.name] ?: PlayerBackground(when {
            globalWallpaper -> BackgroundSource.GLOBAL
            "PLAYER/$pack" in wallpapers -> BackgroundSource.CUSTOM
            playerLayout == PlayerLayout.IMMERSIVE || artworkPalette -> BackgroundSource.COVER
            else -> BackgroundSource.GLOBAL
        }))
    }
    return copy(playerBackgrounds = choices, panelOpacity = panelOpacity.coerceIn(50, 100),
        panelFrost = panelFrost.coerceIn(0, 100))
}

internal fun ThemeAppearance.resolvePage(page: StylePage, pack: ThemePack): PageBackground {
    val global = if (pack == ThemePack.LIGHT) lightBackground else darkBackground
    val own = visual.wallpapers["$page/$pack"]
    if (page == StylePage.PLAYER) {
        val selected = visual.withPlayerDefaults().playerBackgrounds.getValue(pack.name)
        when (selected.source) {
            BackgroundSource.SOLID -> return PageBackground(selected.source, solid = selected.color?.or(0xff000000.toInt()))
            BackgroundSource.COVER -> return PageBackground(selected.source)
            BackgroundSource.CUSTOM -> if (own != null) return PageBackground(selected.source, own)
            BackgroundSource.GLOBAL -> Unit
        }
    } else if (page != StylePage.GLOBAL && !visual.globalWallpaper && own != null) {
        return PageBackground(BackgroundSource.CUSTOM, own)
    } else if (page == StylePage.LYRICS) {
        return resolvePage(StylePage.PLAYER, pack).copy(inherited = true)
    }
    return PageBackground(BackgroundSource.GLOBAL, global, inherited = page != StylePage.GLOBAL)
}

// Only the editable fields for one page travel through saved instance state. An editor
// must never restore an old copy of unrelated settings when it commits.
@Serializable
internal data class PageEdit(
    val light: ThemeBackground?,
    val dark: ThemeBackground?,
    val player: Map<String, PlayerBackground> = emptyMap(),
    val fonts: Map<String, TextTuning> = emptyMap(),
    val queueOpacity: Int? = null,
) {
    fun image(pack: ThemePack) = if (pack == ThemePack.LIGHT) light else dark

    fun withSource(pack: ThemePack, source: BackgroundSource, color: Int? = player[pack.name]?.color): PageEdit =
        copy(player = player + (pack.name to PlayerBackground(source, color)))

    fun withImage(pack: ThemePack, image: ThemeBackground?): PageEdit {
        val next = if (pack == ThemePack.LIGHT) copy(light = image) else copy(dark = image)
        return if (player.isEmpty()) next else next.withSource(pack,
            if (image == null) BackgroundSource.GLOBAL else BackgroundSource.CUSTOM)
    }

    fun applyTo(style: ThemeAppearance, page: StylePage): ThemeAppearance {
        val old = style.visual.withPlayerDefaults()
        val walls = old.wallpapers.toMutableMap()
        if (page != StylePage.GLOBAL) for (pack in ThemePack.entries) {
            val value = image(pack)
            if (value == null) walls.remove("$page/$pack") else walls["$page/$pack"] = value
        }
        val next = old.copy(wallpapers = walls,
            typeOverrides = old.typeOverrides.filterKeys { !it.startsWith("$page/") } + fonts.filterKeys { it.startsWith("$page/") },
            playerBackgrounds = if (page == StylePage.PLAYER) player else old.playerBackgrounds,
            queueOpacity = queueOpacity?.takeIf { page == StylePage.QUEUE }?.coerceIn(0, 100) ?: old.queueOpacity)
        return if (page == StylePage.GLOBAL) style.copy(lightBackground = light, darkBackground = dark, visual = next)
            else style.copy(visual = next)
    }
}

internal fun ThemeAppearance.editPage(page: StylePage): PageEdit {
    fun asset(pack: ThemePack) = if (page != StylePage.GLOBAL) visual.wallpapers["$page/$pack"]
        else if (pack == ThemePack.LIGHT) lightBackground else darkBackground
    return PageEdit(asset(ThemePack.LIGHT), asset(ThemePack.DARK),
        if (page == StylePage.PLAYER) visual.withPlayerDefaults().playerBackgrounds else emptyMap(),
        visual.typeOverrides.filterKeys { it.startsWith("$page/") },
        visual.queueOpacity.takeIf { page == StylePage.QUEUE })
}
