package com.abdownloadmanager.updatechecker

import io.github.z4kn4fein.semver.Version


abstract class UpdateChecker(
    protected val currentVersion: Version,
) {
    abstract suspend fun getMyPlatformLatestVersion(): UpdateInfo
    open suspend fun check(): UpdateInfo? {
        return check(includePreReleases = false, allowSameOrDowngrade = false)
    }

    open suspend fun check(
        includePreReleases: Boolean = false,
        allowSameOrDowngrade: Boolean = false,
    ): UpdateInfo? {
        val latest = getMyPlatformLatestVersion()
        require(latest.updateSource.isNotEmpty()) { "There is no release for this platform" }
        return latest.takeIf {
            allowSameOrDowngrade || it.version > currentVersion
        }
    }
}