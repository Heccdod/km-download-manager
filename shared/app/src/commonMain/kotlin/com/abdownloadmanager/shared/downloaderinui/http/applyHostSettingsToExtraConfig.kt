package com.abdownloadmanager.shared.downloaderinui.http

import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsItem
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.hls.HLSDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem

fun PerHostSettingsItem.applyToHttpDownload(
    downloadCredentials: HttpDownloadCredentials
): HttpDownloadCredentials {
    var out = downloadCredentials
    applyToHttpDownload(
        setUsername = {
            out = out.copy(username = it)
        },
        setPassword = {
            out = out.copy(password = it)
        },
        setUserAgent = {
            out = out.copy(userAgent = it)
        },
        setThreadCount = {},
        setSpeedLimit = {}
    )
    val mergedHeaders = mergeSiteHeaders(out.headers, customHeaders)
    if (mergedHeaders != out.headers) {
        out = out.copy(headers = mergedHeaders)
    }
    return out
}

fun PerHostSettingsItem.applyToHttpDownload(
    downloadCredentials: HttpDownloadItem
): HttpDownloadItem {
    var out = downloadCredentials
    applyToHttpDownload(
        setUsername = {
            out = out.copy(username = it)
        },
        setPassword = {
            out = out.copy(password = it)
        },
        setUserAgent = {
            out = out.copy(userAgent = it)
        },
        setThreadCount = {
            out = out.copy(preferredConnectionCount = it)
        },
        setSpeedLimit = {
            out = out.copy(speedLimit = it)
        }
    )
    val mergedHeaders = mergeSiteHeaders(out.headers, customHeaders)
    if (mergedHeaders != out.headers) {
        out = out.copy(headers = mergedHeaders)
    }
    return out
}

fun PerHostSettingsItem.applyToHLSDownload(
    downloadItem: HLSDownloadItem
): HLSDownloadItem {
    var out = downloadItem
    applyToHttpDownload(
        setUsername = { out = out.copy(username = it) },
        setPassword = { out = out.copy(password = it) },
        setUserAgent = { out = out.copy(userAgent = it) },
        setThreadCount = { out = out.copy(preferredConnectionCount = it) },
        setSpeedLimit = { out = out.copy(speedLimit = it) },
    )
    val mergedHeaders = mergeSiteHeaders(out.headers, customHeaders)
    if (mergedHeaders != out.headers) {
        out = out.copy(headers = mergedHeaders)
    }
    return out
}

fun PerHostSettingsItem.applyToHLSCredentials(
    credentials: HLSDownloadCredentials
): HLSDownloadCredentials {
    var out = credentials
    applyToHttpDownload(
        setUsername = { out = out.copy(username = it) },
        setPassword = { out = out.copy(password = it) },
        setUserAgent = { out = out.copy(userAgent = it) },
        setThreadCount = {},
        setSpeedLimit = {},
    )
    val mergedHeaders = mergeSiteHeaders(out.headers, customHeaders)
    if (mergedHeaders != out.headers) {
        out = out.copy(headers = mergedHeaders)
    }
    return out
}

private fun mergeSiteHeaders(
    existing: Map<String, String>?,
    siteHeaders: Map<String, String>?,
): Map<String, String>? {
    if (siteHeaders.isNullOrEmpty()) return existing
    val merged = (existing ?: emptyMap()).toMutableMap()
    val lowerKeys = merged.keys.map { it.lowercase() }.toMutableSet()
    siteHeaders.forEach { (k, v) ->
        if (k.lowercase() !in lowerKeys) {
            merged[k] = v
            lowerKeys.add(k.lowercase())
        }
    }
    return merged.takeIf { it.isNotEmpty() }
}

fun PerHostSettingsItem.applyToHttpDownload(
    setUsername: (String) -> Unit,
    setPassword: (String) -> Unit,
    setUserAgent: (String) -> Unit,
    setThreadCount: (Int) -> Unit,
    setSpeedLimit: (Long) -> Unit,
) {
    username?.let(setUsername)
    password?.let(setPassword)
    userAgent?.let(setUserAgent)
    threadCount?.let(setThreadCount)
    speedLimit?.let(setSpeedLimit)
}
