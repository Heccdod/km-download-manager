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
