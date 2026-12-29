package app.semplice.player.updates

import java.io.File
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import okhttp3.HttpUrl

internal data class StableVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<StableVersion> {
    override fun compareTo(other: StableVersion) = compareValuesBy(this, other, { it.major }, { it.minor }, { it.patch })
    override fun toString() = "$major.$minor.$patch"

    companion object {
        private val pattern = Regex("""(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)""")

        fun parse(value: String): StableVersion? {
            val (_, major, minor, patch) = pattern.matchEntire(value)?.groupValues ?: return null
            return StableVersion(major.toIntOrNull() ?: return null, minor.toIntOrNull() ?: return null, patch.toIntOrNull() ?: return null)
        }

        fun fromAsset(name: String): StableVersion? =
            if (name.startsWith("Semplice-") && name.endsWith(".apk")) parse(name.removePrefix("Semplice-").removeSuffix(".apk"))
            else null
    }
}

internal data class InstalledVersion(val number: StableVersion, val preview: Boolean = false) {
    fun precedes(release: StableVersion) = number < release || (preview && number == release)

    companion object {
        fun parse(value: String): InstalledVersion? =
            when {
                // Builds 22 and 23 follow the stable 1.0.2 (21). Offering that APK would be a downgrade.
                value == "1.0.2-alpha" || value == "1.0.2-beta" -> InstalledVersion(StableVersion(1, 0, 2))
                value.endsWith("-alpha") || value.endsWith("-beta") || value.endsWith("-gamma") || value.endsWith("-delta") || value.endsWith("-epsilon") || value.endsWith("-zeta") ->
                    StableVersion.parse(value.substringBeforeLast('-'))?.let { InstalledVersion(it, preview = true) }
                else -> StableVersion.parse(value)?.let { InstalledVersion(it) }
            }
    }
}

internal data class UpdateOffer(
    val version: StableVersion,
    val download: HttpUrl,
    val size: Long,
    val sha256: String,
    val notes: String,
)

internal sealed interface ReleaseCheck {
    data object Current : ReleaseCheck
    data object NoRelease : ReleaseCheck
    data class Available(val offer: UpdateOffer) : ReleaseCheck
}

internal interface UpdateSource {
    suspend fun check(installed: InstalledVersion): ReleaseCheck
    suspend fun download(offer: UpdateOffer, destination: File, progress: (Long) -> Unit)
}

@Serializable
internal data class StagedUpdate(
    val versionName: String,
    val versionCode: Long,
    val size: Long,
    val sha256: String,
    val sessionId: Int? = null,
    // Keep release text available during installation. The local marker stores identity only.
    @Transient val notes: String = "",
)

internal data class ApkIdentity(
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val minimumSdk: Int,
    val signers: Set<String>,
)

internal fun ApkIdentity.canUpdate(installed: ApkIdentity, expectedVersion: String, deviceSdk: Int): Boolean =
    packageName == installed.packageName && versionName == expectedVersion &&
        versionCode > installed.versionCode && minimumSdk <= deviceSdk &&
        signers.isNotEmpty() && signers == installed.signers

internal enum class UpdateIssue {
    NETWORK, RATE_LIMITED, INCOMPATIBLE, BAD_RELEASE, STORAGE, BAD_APK, DOWNLOAD_CANCELED, INSTALL_PERMISSION,
    INSTALL_BLOCKED, INSTALL_FAILED, INSTALL_CANCELED,
}

internal class UpdateFailure(val issue: UpdateIssue, cause: Exception? = null) : IOException(issue.name, cause)

internal sealed interface UpdateState {
    data object Loading : UpdateState
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data object NoRelease : UpdateState
    data class Available(val offer: UpdateOffer, val issue: UpdateIssue? = null, val partial: Long = 0) : UpdateState
    data class Downloading(
        val offer: UpdateOffer,
        val received: Long,
        val estimate: TransferEstimate? = null,
    ) : UpdateState
    data class Ready(val update: StagedUpdate, val issue: UpdateIssue? = null) : UpdateState
    data class Installing(val update: StagedUpdate) : UpdateState
    data class Failed(val issue: UpdateIssue) : UpdateState
}

/** A check can refresh the text without invalidating a newer verified download. */
internal fun UpdateOffer.reconcile(ready: StagedUpdate?, paused: UpdateState.Available?): UpdateState {
    if (ready != null && StableVersion.parse(ready.versionName)?.let { it >= version } == true) {
        val matches = ready.versionName == version.toString() && ready.sha256 == sha256 && ready.size == size
        return UpdateState.Ready(if (matches && notes.isNotBlank()) ready.copy(notes = notes) else ready)
    }
    val previous = paused?.takeIf { it.offer.version == version && it.offer.sha256 == sha256 && it.offer.size == size }
    return UpdateState.Available(if (previous != null && notes.isBlank()) copy(notes = previous.offer.notes) else this,
        partial = previous?.partial ?: 0)
}

internal val UpdateState.releaseNotes: String
    get() = when (this) {
        is UpdateState.Available -> offer.notes
        is UpdateState.Downloading -> offer.notes
        is UpdateState.Ready -> update.notes
        is UpdateState.Installing -> update.notes
        else -> ""
    }
