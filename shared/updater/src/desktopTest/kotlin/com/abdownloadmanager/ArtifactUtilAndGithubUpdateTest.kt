package com.abdownloadmanager

import com.abdownloadmanager.github.GithubApi
import com.abdownloadmanager.updatechecker.GithubUpdateChecker
import io.github.z4kn4fein.semver.Version
import ir.amirab.util.platform.Arch
import ir.amirab.util.platform.Platform
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArtifactUtilAndGithubUpdateTest {

    @Test
    fun `artifact regex parses stable and prerelease builds and skips unknown arch safely`() {
        val stable = ArtifactUtil.getArtifactInfo("KMDownloadManager_1.12.0_windows_x64.exe")
        assertNotNull(stable)
        assertEquals(Version.parse("1.12.0"), stable.version)
        assertEquals(Platform.Desktop.Windows, stable.platform)

        val pre = ArtifactUtil.getArtifactInfo("KMDownloadManager_1.13.0-beta.1_windows_x64.zip")
        assertNotNull(pre)
        assertEquals(Version.parse("1.13.0-beta.1"), pre.version)
        assertEquals(Platform.Desktop.Windows, pre.platform)

        val withBuildMeta = ArtifactUtil.getArtifactInfo("KMDownloadManager_1.13.0-rc.2+20261201_linux_arm64.tar.gz")
        assertNotNull(withBuildMeta)
        assertEquals(Version.parse("1.13.0-rc.2+20261201"), withBuildMeta.version)
        assertEquals(Platform.Desktop.Linux, withBuildMeta.platform)

        val unknownArch = ArtifactUtil.getArtifactInfo("KMDownloadManager_1.12.0_windows_mips64.zip")
        assertNull(unknownArch)
    }

    @Test
    fun `github update checker filters prereleases and supports forced same-version check`() = runBlocking {
        val platformName = when (Platform.getCurrentPlatform()) {
            Platform.Desktop.Windows -> "windows"
            Platform.Desktop.Linux -> "linux"
            Platform.Desktop.MacOS -> "mac"
            else -> "windows"
        }
        val archName = when (Arch.getCurrentArch()) {
            Arch.X64 -> "x64"
            Arch.Arm64 -> "arm64"
            Arch.X32 -> "x32"
            Arch.Arm32 -> "arm32"
        }
        val ext = if (platformName == "windows") "zip" else "tar.gz"

        val releasesPayload = """
            [
              {
                "tag_name": "v1.13.0-beta.1",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/Heccdod/km-download-manager/releases/tag/v1.13.0-beta.1",
                "body": "Beta build",
                "assets": [
                  {
                    "name": "KMDownloadManager_1.13.0-beta.1_${platformName}_${archName}.${ext}",
                    "browser_download_url": "https://example.com/beta.${ext}"
                  }
                ]
              },
              {
                "tag_name": "v1.14.0-alpha.1",
                "draft": true,
                "prerelease": true,
                "html_url": "https://github.com/Heccdod/km-download-manager/releases/tag/v1.14.0-alpha.1",
                "body": "Draft build",
                "assets": [
                  {
                    "name": "KMDownloadManager_1.14.0-alpha.1_${platformName}_${archName}.${ext}",
                    "browser_download_url": "https://example.com/draft.${ext}"
                  }
                ]
              },
              {
                "tag_name": "1.12.1",
                "draft": false,
                "prerelease": false,
                "html_url": "https://github.com/Heccdod/km-download-manager/releases/tag/1.12.1",
                "body": "Stable build",
                "assets": [
                  {
                    "name": "KMDownloadManager_1.12.1_${platformName}_${archName}.${ext}",
                    "browser_download_url": "https://example.com/stable.${ext}"
                  }
                ]
              }
            ]
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(releasesPayload.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val api = GithubApi("Heccdod", "km-download-manager", client)
        val checker = GithubUpdateChecker(
            currentVersion = Version.parse("1.12.0"),
            githubApi = api,
        )

        val stableUpdate = checker.check(includePreReleases = false, allowSameOrDowngrade = false)
        assertNotNull(stableUpdate)
        assertEquals(Version.parse("1.12.1"), stableUpdate.version)
        assertFalse(stableUpdate.isPreRelease)

        val preUpdate = checker.check(includePreReleases = true, allowSameOrDowngrade = false)
        assertNotNull(preUpdate)
        assertEquals(Version.parse("1.13.0-beta.1"), preUpdate.version)
        assertTrue(preUpdate.isPreRelease)

        val sameVersionChecker = GithubUpdateChecker(
            currentVersion = Version.parse("1.12.1"),
            githubApi = api,
        )
        assertNull(sameVersionChecker.check(includePreReleases = false, allowSameOrDowngrade = false))
        val forced = sameVersionChecker.check(includePreReleases = false, allowSameOrDowngrade = true)
        assertNotNull(forced)
        assertEquals(Version.parse("1.12.1"), forced.version)
    }
}
