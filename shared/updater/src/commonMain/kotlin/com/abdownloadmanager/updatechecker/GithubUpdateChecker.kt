package com.abdownloadmanager.updatechecker

import com.abdownloadmanager.github.GithubApi
import com.abdownloadmanager.github.Release
import com.abdownloadmanager.ArtifactUtil
import io.github.z4kn4fein.semver.Version
import ir.amirab.util.platform.Arch
import ir.amirab.util.platform.Platform

class GithubUpdateChecker(
    currentVersion: Version,
    private val githubApi: GithubApi,
    private val includePreReleasesProvider: () -> Boolean = { false },
) : UpdateChecker(currentVersion) {
    override suspend fun getMyPlatformLatestVersion(): UpdateInfo {
        return findBestCandidate(includePreReleases = includePreReleasesProvider())
    }

    override suspend fun check(): UpdateInfo? {
        return check(
            includePreReleases = includePreReleasesProvider(),
            allowSameOrDowngrade = false,
        )
    }

    override suspend fun check(
        includePreReleases: Boolean,
        allowSameOrDowngrade: Boolean,
    ): UpdateInfo? {
        val candidate = findBestCandidate(includePreReleases = includePreReleases)
        require(candidate.updateSource.isNotEmpty()) { "There is no release for this platform" }
        return candidate.takeIf {
            allowSameOrDowngrade || it.version > currentVersion
        }
    }

    private suspend fun findBestCandidate(includePreReleases: Boolean): UpdateInfo {
        val releases = githubApi.getReleases(perPage = 20)
            .filter { !it.draft && (includePreReleases || !it.prerelease) }
        val candidates = releases.mapNotNull(::toUpdateInfo)
        val withCompatibleAssets = candidates.filter { it.updateSource.isNotEmpty() }
        val bestFromList = withCompatibleAssets.maxByOrNull { it.version }
        if (bestFromList != null) {
            return bestFromList
        }
        // 列表中未找到当前平台资产时，尝试从 /releases/latest 兜底或保留版本信息供上层统一提示
        val fallbackLatest = if (!includePreReleases) {
            githubApi.getLatestReleaseOrNull()?.let(::toUpdateInfo)
        } else {
            null
        }
        return fallbackLatest ?: candidates.maxByOrNull { it.version }
            ?: error("There is no release for this platform")
    }

    private fun toUpdateInfo(release: Release): UpdateInfo? {
        val currentPlatform = Platform.getCurrentPlatform()
        val currentArch = Arch.getCurrentArch()
        val updateSources = mutableListOf<UpdateSource>()
        var foundVersion: Version? = null
        for (asset in release.assets) {
            val info = ArtifactUtil.getArtifactInfo(asset.name) ?: continue
            if (info.platform != currentPlatform) continue
            if (!info.arch.isCompatible(currentArch)) continue
            if (foundVersion == null) {
                foundVersion = info.version
            }
            if (!asset.name.endsWith(".md5")) {
                updateSources.add(
                    UpdateSource.DirectDownloadLink(
                        link = asset.downloadLink,
                        name = asset.name,
                        hash = null,
                        installableArch = info.arch,
                    )
                )
            }
        }
        val tagVersion = runCatching {
            Version.parse(release.version.trim().removePrefix("v").removePrefix("V"))
        }.getOrNull()
        val resolvedVersion = foundVersion ?: tagVersion ?: return null
        return UpdateInfo(
            version = resolvedVersion,
            platform = currentPlatform,
            arch = currentArch,
            changeLog = release.body ?: "",
            updateSource = updateSources,
            isPreRelease = release.prerelease,
            releasePageUrl = release.htmlUrl.ifBlank { null },
        )
    }
}
