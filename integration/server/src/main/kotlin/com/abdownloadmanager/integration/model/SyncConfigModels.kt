package com.abdownloadmanager.integration.model

import kotlinx.serialization.Serializable

/**
 * 桌面端同步至浏览器扩展的状态（桌面端 -> 扩展单向生效）
 */
@Serializable
data class DesktopSyncState(
    val language: String? = null,
    val themeIsLight: Boolean = false,
    val silentToastPreferred: Boolean = false,
    val appVersion: String = "",
)

@Serializable
data class MediaFloatingRule(
    val extension: String,
    val enabled: Boolean = true,
    val minSizeKb: Int = 0,
)

@Serializable
data class SyncedSiteRule(
    val host: String,
    val username: String? = null,
    val password: String? = null,
    val hasPassword: Boolean = false,
    val hasCustomHeaders: Boolean = false,
    val userAgent: String? = null,
    val threadCount: Int? = null,
    val maxConcurrentDownloads: Int? = null,
    val speedLimit: Long? = null,
    val autoCapture: Boolean? = null,
    val showFloatingBar: Boolean? = null,
)

fun defaultRegisteredFileTypes(): List<String> = listOf(
    "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso",
    "exe", "msi", "apk", "dmg", "deb", "rpm",
    "mp4", "mkv", "webm", "avi", "mov", "mp3", "flac", "wav",
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
)

fun defaultMediaFloatingRules(): List<MediaFloatingRule> = listOf(
    MediaFloatingRule("FLV", enabled = true, minSizeKb = 0),
    MediaFloatingRule("MP3", enabled = true, minSizeKb = 50),
    MediaFloatingRule("MP4", enabled = true, minSizeKb = 0),
    MediaFloatingRule("M4A", enabled = true, minSizeKb = 0),
    MediaFloatingRule("MPG", enabled = true, minSizeKb = 0),
    MediaFloatingRule("MPEG", enabled = true, minSizeKb = 0),
    MediaFloatingRule("AVI", enabled = true, minSizeKb = 0),
    MediaFloatingRule("WMV", enabled = true, minSizeKb = 0),
    MediaFloatingRule("WMA", enabled = true, minSizeKb = 0),
    MediaFloatingRule("WEBM", enabled = true, minSizeKb = 0),
    MediaFloatingRule("MKV", enabled = true, minSizeKb = 0),
    MediaFloatingRule("M3U8", enabled = true, minSizeKb = 0),
    MediaFloatingRule("MPD", enabled = true, minSizeKb = 0),
    MediaFloatingRule("OGG", enabled = true, minSizeKb = 0),
)

/**
 * 浏览器扩展的同步规则配置档案（支持经桌面端在多浏览器之间双向持久化同步）
 */
@Serializable
data class ExtensionSyncProfile(
    val autoCaptureLinks: Boolean = true,
    val popupEnabled: Boolean = true,
    val contextMenuEnabled: Boolean = true,
    val sendHeaders: Boolean = true,
    val registeredFileTypes: List<String> = emptyList(),
    val blacklistedUrls: List<String> = emptyList(),
    val captureFileSizeMinimumKb: Int = 0,
    val allowPassDownloadIfAppNotRespond: Boolean = true,
    val closeNewTabIfItWasCaptured: Boolean = true,
    val silentAddDownload: Boolean = false,
    val silentStartDownload: Boolean = false,
    val bypassShortcut: String = "Delete",
    // M12 新增：全量扩展统一配置与站点联动规则（均带默认值以保证旧 JSON 兼容）
    val extensionEnabled: Boolean = true,
    val ignoredFileTypes: List<String> = emptyList(),
    val forceCaptureShortcut: String = "",
    val forceCaptureOnLeftClick: Boolean = false,
    val forceCaptureIgnoreWebAssets: Boolean = true,
    val contextMenuDownloadLink: Boolean = true,
    val contextMenuDownloadAllLinks: Boolean = true,
    val contextMenuDownloadSelection: Boolean = true,
    val floatingBarEnabled: Boolean = true,
    val floatingBarStyle: String = "full",
    val floatingBarSelectionEnabled: Boolean = true,
    val floatingBarMediaTypes: List<MediaFloatingRule> = defaultMediaFloatingRules(),
    val floatingBarExceptionUrls: List<String> = emptyList(),
    val dontAutoCaptureFromMediaPlayers: Boolean = true,
    val siteRules: List<SyncedSiteRule> = emptyList(),
)

@Serializable
data class SyncConfigResponse(
    val desktop: DesktopSyncState,
    val extensionProfile: ExtensionSyncProfile? = null,
    val revision: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
)

@Serializable
data class UpdateExtensionSyncRequest(
    val baseRevision: Long = 0L,
    val force: Boolean = false,
    val profile: ExtensionSyncProfile,
)

@Serializable
data class StoredExtensionSyncPayload(
    val revision: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
    val profile: ExtensionSyncProfile? = null,
)

data class UpdateSyncConfigResult(
    val conflict: Boolean,
    val response: SyncConfigResponse,
)
