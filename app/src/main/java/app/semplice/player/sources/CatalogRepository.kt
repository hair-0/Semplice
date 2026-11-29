package app.semplice.player.sources

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.room.withTransaction
import app.semplice.player.data.SempliceDatabase
import app.semplice.player.library.searchPattern
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class CatalogRepository(
    private val context: Context,
    private val db: SempliceDatabase,
    private val http: OkHttpClient,
) {
    private val dao = db.catalog()
    val sources = dao.sources()

    fun search(sourceId: String, query: String) =
        Pager(PagingConfig(pageSize = 40, maxSize = 200, enablePlaceholders = false)) {
            dao.search(sourceId, searchPattern(query))
        }.flow

    suspend fun fromFile(uri: Uri): SourceManifest = withContext(Dispatchers.IO) {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open source file")
        stream.use { SourceManifestParser.parse(readManifest(it)) }
    }

    suspend fun fromUrl(url: String): SourceManifest = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(requireHttps(url)).build()
        http.newCall(request).execute().use { response ->
            if (response.code != 200 || !response.request.url.isHttps) throw IOException("Source server returned HTTP " + response.code)
            if (response.body.contentLength() > SourceManifestParser.MAX_BYTES) {
                throw SourceFormatException(ManifestError.TOO_LARGE)
            }
            response.body.byteStream().use { SourceManifestParser.parse(readManifest(it)) }
        }
    }

    suspend fun demo(): SourceManifest = withContext(Dispatchers.IO) {
        context.assets.open("example-source.json").use { SourceManifestParser.parse(readManifest(it)) }
    }

    suspend fun install(manifest: SourceManifest) {
        db.withTransaction {
            dao.saveSource(MusicSource(manifest.id, manifest.name, System.currentTimeMillis()))
            dao.clearTracks(manifest.id)
            manifest.tracks.chunked(256).forEach { tracks ->
                dao.saveTracks(tracks.map {
                    CatalogTrack(manifest.id, it.id, it.title, it.artist.orEmpty(), it.downloadUrl, it.mimeType)
                })
            }
        }
    }

    suspend fun remove(id: String) = dao.remove(id)

    private suspend fun readManifest(stream: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = stream.read(buffer)
            if (n < 0) break
            if (out.size() + n > SourceManifestParser.MAX_BYTES) throw SourceFormatException(ManifestError.TOO_LARGE)
            out.write(buffer, 0, n)
        }
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString()
        } catch (_: CharacterCodingException) {
            throw SourceFormatException(ManifestError.INVALID_JSON)
        }
    }
}
