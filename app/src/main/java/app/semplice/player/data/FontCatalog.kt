package app.semplice.player.data

import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import app.semplice.player.plugins.consume

internal data class CatalogFont(val label: String, val slot: FontSlot, val url: String, val digest: String, val entry: String? = null)

private const val legacyNoto = "https://raw.githubusercontent.com/hair-0/Semplice/89cdd564724c5b54f8bf2b6d6f3b6c3a7c9be699/app/src/main/assets/fonts/"

internal val catalogFonts = listOf(
    CatalogFont("Roboto", FontSlot.ENGLISH,
        "https://raw.githubusercontent.com/google/fonts/1179807583d55291a13604e30b6affd988d08bb4/ofl/roboto/Roboto%5Bwdth%2Cwght%5D.ttf",
        "d7598e12c5dbef095ff8272cfc55da0250bd07fbdecbac8a530b9b277872a134"),
    CatalogFont("Lora", FontSlot.ENGLISH,
        "https://raw.githubusercontent.com/google/fonts/1179807583d55291a13604e30b6affd988d08bb4/ofl/lora/Lora%5Bwght%5D.ttf",
        "822a6621ccbe8d97d20ac88c1c41f5615c9c2c202eaa75f272cd452aac6475a7"),
    CatalogFont("Source Sans 3", FontSlot.ENGLISH,
        "https://raw.githubusercontent.com/google/fonts/1179807583d55291a13604e30b6affd988d08bb4/ofl/sourcesans3/SourceSans3%5Bwght%5D.ttf",
        "042fe2cc0b933e328410d7acbd0aa6a1873dca5aef81875f4bc214b08825c7b9"),
    CatalogFont("Noto Sans SC", FontSlot.CHINESE, legacyNoto + "noto_sans_sc.xz",
        "faa6c9df652116dde789d351359f3d7e5d2285a2b2a1f04a2d7244df706d5ea9"),
    CatalogFont("Noto Serif SC", FontSlot.CHINESE, legacyNoto + "noto_serif_sc.xz",
        "e8f396decc1f0963a016a989c3d8852e863d1350996f573860a80767c83a1cd3"),
    CatalogFont("得意黑", FontSlot.CHINESE,
        "https://github.com/atelier-anchor/smiley-sans/releases/download/v2.0.1/smiley-sans-v2.0.1.zip",
        "b447d7e781f08bc95c4c9f23ba71ed2b8ebb639aa7184485c71c4ca5afcd25c4", "SmileySans-Oblique.ttf"),
)

private val client = OkHttpClient.Builder().readTimeout(40, TimeUnit.SECONDS)
    .callTimeout(8, TimeUnit.MINUTES).build()

internal suspend fun CatalogFont.download(copy: (InputStream) -> Unit) {
    client.consume(Request.Builder().url(url).build()) { response ->
        check(response.isSuccessful)
        response.body.byteStream().use { input ->
            if (url.endsWith(".xz")) org.tukaani.xz.XZInputStream(input, 16384).use(copy)
            else if (entry == null) copy(input) else ZipInputStream(input).use { zip ->
                var scanned = 0L
                val buffer = ByteArray(65536)
                while (true) {
                    val next = zip.nextEntry ?: error("Font missing from release")
                    if (!next.isDirectory && next.name.substringAfterLast('/') == entry) {
                        copy(zip)
                        break
                    }
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        scanned += read
                        check(scanned <= 96L * 1024 * 1024)
                    }
                }
            }
        }
    }
}
