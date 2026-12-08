package app.semplice.player.data

import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import app.semplice.player.plugins.consume

internal data class CatalogFont(val label: String, val slot: FontSlot, val url: String, val digest: String, val entry: String? = null)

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
    CatalogFont("霞鹜文楷", FontSlot.CHINESE,
        "https://raw.githubusercontent.com/lxgw/LxgwWenKai/f4cc16fa07f7d115135d203065e711d43c3076d3/fonts/TTF/LXGWWenKai-Regular.ttf",
        "2d73eea94ad808999d90c0000c239a84a33b09d4bc6ab6c5b8bbf1eda8a7fc8b"),
    CatalogFont("得意黑", FontSlot.CHINESE,
        "https://github.com/atelier-anchor/smiley-sans/releases/download/v2.0.1/smiley-sans-v2.0.1.zip",
        "b447d7e781f08bc95c4c9f23ba71ed2b8ebb639aa7184485c71c4ca5afcd25c4", "SmileySans-Oblique.ttf"),
)

private val client = OkHttpClient.Builder().callTimeout(100, TimeUnit.SECONDS).build()

internal suspend fun CatalogFont.download(copy: (InputStream) -> Unit) {
    client.consume(Request.Builder().url(url).build()) { response ->
        check(response.isSuccessful)
        response.body.byteStream().use { input ->
            if (entry == null) copy(input) else ZipInputStream(input).use { zip ->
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
