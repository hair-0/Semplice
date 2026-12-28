package app.semplice.player.updates

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Local markers contain only a version, identity and permanent release URL. */
internal inline fun <reified T> AtomicFile.readUpdateRecord(): T? = try {
    openRead().use { input ->
        if (input.channel.size() !in 1..8192L) null
        else Json.decodeFromString<T>(input.bufferedReader().readText())
    }
} catch (_: FileNotFoundException) { null } catch (_: SerializationException) { null }

internal class UpdateFiles(private val directory: File) {
    private val legacy = File(directory, "ready.apk")
    private val metadata = AtomicFile(File(directory, "ready.json"))
    private val readyName = Regex("ready-[0-9a-fA-F]{64}\\.apk")
    private fun named(sha: String) = File(directory, "ready-$sha.apk")
    private fun packageFile(record: StagedUpdate?) =
        record?.sha256?.takeIf(sha256Hex::matches)?.let(::named)?.takeIf { it.exists() } ?: legacy
    val apk: File get() = packageFile(metadata.readUpdateRecord<StagedUpdate>())

    fun recover(installedCode: Long): StagedUpdate? {
        val saved = metadata.readUpdateRecord<StagedUpdate>()
        val retained = packageFile(saved)
        if (saved != null && saved.versionCode > installedCode && StableVersion.parse(saved.versionName) != null &&
            retained.isFile && saved.size > 0 && retained.length() == saved.size && sha256Hex.matches(saved.sha256)
        ) {
            clearOrphans(retained)
            return saved
        }
        discard()
        return null
    }

    /** An interrupted promotion can leave an APK with no readable marker. Never touch unrelated files. */
    private fun clearOrphans(keep: File? = null) {
        directory.listFiles().orEmpty().filter {
            it != keep && it.isFile && (it == legacy || readyName.matches(it.name))
        }.forEach { if (!it.delete() && it.exists()) throw IOException("Cannot discard downloaded APK") }
    }

    fun promote(temporary: File, verified: StagedUpdate) = diskOperation {
        require(sha256Hex.matches(verified.sha256))
        val old = apk
        val next = named(verified.sha256)
        Files.move(temporary.toPath(), next.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        try { record(verified) } catch (error: Exception) {
            if (next != old) next.delete()
            throw error
        }
        if (old != next) old.delete()
    }

    fun record(update: StagedUpdate) = diskOperation {
        val output = metadata.startWrite()
        try {
            output.write(Json.encodeToString(update).toByteArray(Charsets.UTF_8))
            metadata.finishWrite(output)
        } catch (error: Exception) {
            metadata.failWrite(output)
            throw error
        }
    }

    fun discard() = diskOperation {
        clearOrphans()
        metadata.delete()
    }

    private inline fun <T> diskOperation(action: () -> T): T = try {
        action()
    } catch (error: IOException) {
        throw UpdateFailure(UpdateIssue.STORAGE, error)
    }
}

/** Android 10 PackageManager collects archive certificates only when GET_SIGNATURES
 * is present. Request both flags, but compare only the current signers in SigningInfo. */
@Suppress("DEPRECATION")
internal fun PackageManager.signedArchive(file: File): PackageInfo? =
    getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES)

internal class UpdateArchiveVerifier(private val context: Context) {
    fun verify(file: File, versionName: String, size: Long, sha256: String): StagedUpdate {
        if (!file.isFile || file.length() != size) throw UpdateFailure(UpdateIssue.BAD_APK)
        val actual = try {
            file.sha256()
        } catch (error: IOException) {
            throw UpdateFailure(UpdateIssue.STORAGE, error)
        }
        if (actual != sha256) throw UpdateFailure(UpdateIssue.BAD_APK)
        return verifyPackage(file, versionName, size, sha256)
    }

    @Suppress("DEPRECATION") // The int flag overload is needed on API 29–32.
    private fun verifyPackage(file: File, versionName: String, size: Long, sha256: String): StagedUpdate {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val candidate = try {
            pm.signedArchive(file)
        } catch (error: RuntimeException) {
            throw UpdateFailure(UpdateIssue.BAD_APK, error)
        } ?: throw UpdateFailure(UpdateIssue.BAD_APK)
        if (!candidate.identity().canUpdate(installed.identity(), versionName, Build.VERSION.SDK_INT)) {
            throw UpdateFailure(UpdateIssue.BAD_APK)
        }
        return StagedUpdate(versionName, candidate.longVersionCode, size, sha256)
    }
}

private fun PackageInfo.identity() = ApkIdentity(
    packageName, versionName, longVersionCode, applicationInfo?.minSdkVersion ?: Int.MAX_VALUE,
    signingInfo?.apkContentsSigners.orEmpty().map { it.toByteArray().sha256() }.toSet(),
)

private fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256").digest(this).toHexString()

internal fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().toHexString()
}
