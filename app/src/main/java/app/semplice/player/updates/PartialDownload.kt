package app.semplice.player.updates

import android.util.AtomicFile
import java.io.File
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Only the permanent release page asset is persisted. CDN redirects expire and may carry credentials. */
@Serializable
private data class ResumeRecord(val version: String, val asset: String, val size: Long, val sha: String)

internal class PartialDownload(private val directory: File) {
    private val marker = AtomicFile(File(directory, "pending.json"))
    private val partialName = Regex("update-[0-9a-fA-F]{64}\\.part\\.apk")
    private fun apk(sha: String) = File(directory, "update-$sha.part.apk")

    fun restore(version: String): UpdateState.Available? {
        val pending = runCatching {
            val r = requireNotNull(marker.readUpdateRecord<ResumeRecord>())
            val url = requireNotNull(r.asset.toHttpUrlOrNull())
            val candidate = requireNotNull(StableVersion.parse(r.version))
            require(InstalledVersion.parse(version)?.precedes(candidate) == true)
            require(sha256Hex.matches(r.sha) && r.size > 0 && officialReleaseAsset(url, url.pathSegments.last()))
            require(url.query == null && url.fragment == null)
            require(url.pathSegments[4] in setOf("apk", "v$candidate", candidate.toString()))
            require(url.pathSegments.last() in abiAssets(candidate, android.os.Build.SUPPORTED_ABIS.orEmpty().toList()))
            val completed = apk(r.sha).length()
            require(apk(r.sha).isFile && completed in 1..r.size)
            UpdateState.Available(UpdateOffer(candidate, url, r.size, r.sha, ""), partial = completed)
        }.getOrNull()
        clean(pending?.offer?.sha256)
        return pending
    }

    /** A failed space check or marker rewrite must not discard an earlier valid download. */
    fun retained(offer: UpdateOffer): Long {
        val record = marker.readUpdateRecord<ResumeRecord>() ?: return 0L
        if (record.sha != offer.sha256 || record.size != offer.size || record.version != offer.version.toString() ||
            !sha256Hex.matches(record.sha)) return 0L
        val file = apk(record.sha)
        return file.length().takeIf { file.isFile && it in 1..record.size } ?: 0L
    }

    fun prepare(offer: UpdateOffer): File {
        require(sha256Hex.matches(offer.sha256) && offer.size > 0)
        if (!directory.isDirectory && !directory.mkdirs()) throw UpdateFailure(UpdateIssue.STORAGE)
        clean(offer.sha256)
        val file = apk(offer.sha256)
        if (file.exists() && !file.isFile) throw UpdateFailure(UpdateIssue.STORAGE)
        if (file.length() > offer.size && !file.delete()) throw UpdateFailure(UpdateIssue.STORAGE)
        if (directory.usableSpace - 8192 < offer.size - file.length()) throw UpdateFailure(UpdateIssue.STORAGE)
        if (!file.exists() && !file.createNewFile()) throw UpdateFailure(UpdateIssue.STORAGE)
        val record = ResumeRecord(offer.version.toString(),
            offer.download.newBuilder().query(null).fragment(null).build().toString(), offer.size, offer.sha256)
        val stream = marker.startWrite()
        try {
            stream.write(Json.encodeToString(record).encodeToByteArray())
            marker.finishWrite(stream)
        } catch (e: Exception) {
            marker.failWrite(stream)
            throw e
        }
        return file
    }

    fun clean(keep: String? = null) {
        val retained = keep?.let(::apk)
        for (file in directory.listFiles().orEmpty()) {
            if (file != retained && file.isFile && partialName.matches(file.name) && !file.delete() && file.exists())
                throw IOException("Cannot discard partial update")
        }
        if (keep == null) {
            marker.delete()
            if (marker.baseFile.exists()) throw IOException("Cannot discard partial update marker")
        }
    }
}

internal fun validContinuation(offset: Long, size: Long, range: String?): Boolean =
    offset in 1 until size && range == "bytes $offset-" + (size - 1) + "/$size"
