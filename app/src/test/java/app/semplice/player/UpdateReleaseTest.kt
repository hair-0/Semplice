package app.semplice.player

import app.semplice.player.updates.ApkIdentity
import app.semplice.player.updates.InstalledVersion
import app.semplice.player.updates.ReleaseCheck
import app.semplice.player.updates.StableVersion
import app.semplice.player.updates.StagedUpdate
import app.semplice.player.updates.UpdateState
import app.semplice.player.updates.reconcile
import app.semplice.player.updates.releaseExcerpt
import app.semplice.player.updates.releaseNotes
import kotlinx.serialization.json.Json
import app.semplice.player.updates.UpdateFailure
import app.semplice.player.updates.UpdateIssue
import app.semplice.player.updates.canUpdate
import app.semplice.player.updates.officialReleaseCdn
import app.semplice.player.updates.readRelease
import app.semplice.player.updates.updateSnoozed
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateReleaseTest {
    @Test fun previewBuildsAfterStableDoNotOfferOlderBuild21() {
        for (version in listOf("1.0.2-alpha", "1.0.2-beta")) {
            val local = requireNotNull(InstalledVersion.parse(version))
            assertEquals(ReleaseCheck.Current, readRelease(release(asset("Semplice-1.0.2.apk")), local))
            assertTrue(readRelease(release(asset("Semplice-1.0.3.apk")), local) is ReleaseCheck.Available)
        }
        assertTrue(requireNotNull(InstalledVersion.parse("1.1.0-alpha")).precedes(StableVersion(1, 1, 0)))
    }

    @Test fun laterDefersOnlyTheSameReleaseForOneDayAndHandlesClockChanges() {
        val now = 100_000_000L
        assertTrue(updateSnoozed("1.2.3", "1.2.3", now - 86_399_999, now))
        assertFalse(updateSnoozed("1.2.3", "1.2.3", now - 86_400_000, now))
        assertFalse(updateSnoozed("1.2.4", "1.2.3", now, now))
        assertFalse(updateSnoozed("1.2.3", "1.2.3", now + 1, now))
        assertFalse(updateSnoozed("1.2.3", null, now, now))
    }

    private val digest = "ab".repeat(32)
    private val installed = checkNotNull(InstalledVersion.parse("0.9.1"))

    private fun asset(name: String = "Semplice-0.10.0.apk", host: String = "github.com", hash: String = digest, tag: String = "apk") =
        """{"name":"$name","state":"uploaded","size":35795041,"digest":"sha256:$hash",
          "browser_download_url":"https://$host/hair-0/Semplice/releases/download/$tag/$name"}"""

    private fun release(vararg assets: String, draft: Boolean = false, preview: Boolean = false, tag: String = "apk") =
        """{"tag_name":"$tag","draft":$draft,"prerelease":$preview,"body":"Release notes",
          "assets":[${assets.joinToString(",")}]}"""

    @Test fun releaseDescriptionsRemainReadableThroughResumeAndInstallationWithoutPersistingText() {
        val offer = (readRelease(release(asset()), installed) as ReleaseCheck.Available).offer
        val record = StagedUpdate(offer.version.toString(), 10, offer.size, digest)
        val ready = offer.reconcile(record, null) as UpdateState.Ready
        val paused = UpdateState.Available(offer, partial = 1_234)
        val resume = offer.copy(notes = "").reconcile(null, paused) as UpdateState.Available
        assertEquals(1_234L, resume.partial)
        listOf(paused, resume, UpdateState.Downloading(offer, 1_234L), ready, UpdateState.Installing(ready.update))
            .forEach { assertEquals("Release notes", it.releaseNotes) }
        val marker = Json.encodeToString(ready.update)
        assertFalse(marker.contains("notes"))
        assertEquals(record, Json.decodeFromString<StagedUpdate>(marker))
        val older = offer.copy(version = StableVersion(0, 9, 2), notes = "Other")
        assertEquals("Release notes", older.reconcile(ready.update, null).releaseNotes)
        assertEquals(0L, (older.reconcile(null, paused) as UpdateState.Available).partial)
        assertEquals("", offer.copy(sha256 = "ff".repeat(32)).reconcile(record, null).releaseNotes)
    }

    @Test fun unusuallyLongReleaseNotesDoNotSplitEmojiOrExpandWithoutBound() {
        assertEquals("", releaseExcerpt(null))
        assertEquals("a\nb\nc", releaseExcerpt(" a\r\nb\rc "))
        val prefix = "文".repeat(4_095)
        val body = prefix + "🎧Listening"
        val release = readRelease(release(asset()).replace("Release notes", body), installed) as ReleaseCheck.Available
        assertEquals(prefix + "…", release.offer.notes)
        assertEquals(prefix + "X", releaseExcerpt(prefix + "X"))
    }

    @Test fun selectsByNumericAssetVersionNotTheLegacyTag() {
        val result = readRelease(release(asset(), asset("Semplice-0.10.0.apk.sha256")), installed)
            as ReleaseCheck.Available
        assertEquals(StableVersion(0, 10, 0), result.offer.version)
        assertEquals("Release notes", result.offer.notes)
        assertEquals(digest, result.offer.sha256)
        assertEquals(35_795_041L, result.offer.size)
        assertNull(StableVersion.fromAsset("Semplice-0.10.0-beta.apk"))
    }

    @Test fun stableOlderAndEqualVersionsAreAlreadyCurrent() {
        assertEquals(ReleaseCheck.Current, readRelease(release(asset("Semplice-0.1.0.apk")), installed))
        assertEquals(ReleaseCheck.Current, readRelease(release(asset("Semplice-0.9.1.apk")), installed))
    }

    @Test fun installedBetaCanMoveToItsStableReleaseOrLater() {
        val beta = checkNotNull(InstalledVersion.parse("0.1.6-beta"))
        fun tagged(version: String, preview: Boolean = false) =
            release(asset("Semplice-$version.apk", tag = "v$version"), preview = preview, tag = "v$version")

        assertEquals(ReleaseCheck.Current, readRelease(tagged("0.1.5"), beta))
        assertTrue(readRelease(tagged("0.1.6"), beta) is ReleaseCheck.Available)
        assertTrue(readRelease(tagged("0.1.7"), beta) is ReleaseCheck.Available)
        assertEquals(ReleaseCheck.NoRelease, readRelease(tagged("0.1.7-beta", preview = true), beta))
        assertEquals(ReleaseCheck.NoRelease, readRelease(tagged("0.1.7-beta"), beta))
        assertNull(InstalledVersion.parse("0.1.6-beta-extra"))
    }

    @Test fun onlyTheUniversalApkIsOfferedWhenAReleaseIncludesAbiBuilds() {
        val universal = "Semplice-0.1.1.apk"
        val variants = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64").map { asset("Semplice-0.1.1-$it.apk") }
        val restarted = checkNotNull(InstalledVersion.parse("0.1.0"))
        assertEquals(ReleaseCheck.NoRelease, readRelease(release(*variants.toTypedArray()), restarted))
        val offer = readRelease(release(asset(universal), *variants.toTypedArray()), restarted) as ReleaseCheck.Available
        assertEquals(universal, offer.offer.download.pathSegments.last())
    }

    @Test fun ignoresDraftsPreviewsAndNonApkAssets() {
        assertEquals(ReleaseCheck.NoRelease, readRelease(release(asset(), draft = true), installed))
        assertEquals(ReleaseCheck.NoRelease, readRelease(release(asset(), preview = true), installed))
        assertEquals(ReleaseCheck.NoRelease, readRelease(release(asset("Semplice-0.10.0.apk.sha256")), installed))
    }

    @Test fun rejectsAmbiguousReleasesInvalidDigestsAndOffRepositoryDownloads() {
        listOf(
            release(asset(), asset("Semplice-0.11.0.apk")),
            release(asset(hash = "not-a-hash")),
            release(asset(host = "not-github.example")),
            release(asset().replace("/hair-0/Semplice/", "/other/Semplice/")),
            release(asset().replace("https:", "http:")),
        ).forEach { document ->
            val failure = assertThrows(UpdateFailure::class.java) { readRelease(document, installed) }
            assertEquals(UpdateIssue.BAD_RELEASE, failure.issue)
        }
        assertTrue(officialReleaseCdn("https://release-assets.githubusercontent.com/github-production-release-asset/1".toHttpUrl()))
        assertFalse(officialReleaseCdn("https://release-assets.githubusercontent.com.example/1".toHttpUrl()))
        assertFalse(officialReleaseCdn("http://release-assets.githubusercontent.com/1".toHttpUrl()))
    }

    @Test fun packageNameSignerAndActualVersionCodeAllHaveToMatchTheUpdatePolicy() {
        val before = ApkIdentity("app.semplice.player", "0.3.0", 3, 29, setOf("existing"))
        val after = before.copy(versionName = "0.3.1", versionCode = 4)
        fun accepted(candidate: ApkIdentity) = candidate.canUpdate(before, "0.3.1", 31)
        assertTrue(accepted(after))
        assertFalse(accepted(after.copy(packageName = "other.app")))
        assertFalse(accepted(after.copy(signers = setOf("different"))))
        assertFalse(accepted(after.copy(signers = emptySet())))
        assertFalse(accepted(after.copy(signers = setOf("existing", "different"))))
        assertFalse(accepted(after.copy(versionName = "0.5.0")))
        assertFalse(accepted(after.copy(versionCode = 3)))
        assertFalse(accepted(after.copy(versionCode = 2)))
        assertFalse(accepted(after.copy(minimumSdk = 36)))
        assertTrue(after.copy(versionName = "0.1.0").canUpdate(before, "0.1.0", 31))
    }
}
