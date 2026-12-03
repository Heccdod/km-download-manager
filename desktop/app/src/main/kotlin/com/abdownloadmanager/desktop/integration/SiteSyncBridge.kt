package com.abdownloadmanager.desktop.integration

import com.abdownloadmanager.desktop.storage.ExtensionSyncStorage
import com.abdownloadmanager.integration.model.SyncedSiteRule
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsItem
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 桌面端 PerHostSettingsManager 与扩展同步档案 siteRules 的防回环双向同步桥梁：
 * - 桌面端新增/修改/删除站点规则时，自动投影到 ExtensionSyncStorage；
 * - 扩展端推送 siteRules 更新时，安全合并回桌面端（同时保留桌面端独有的 customHeaders）。
 */
class SiteSyncBridge(
    private val scope: CoroutineScope,
    private val perHostSettingsManager: PerHostSettingsManager,
    private val extensionSyncStorage: ExtensionSyncStorage,
) {
    private val suppressLoop = AtomicBoolean(false)
    @Volatile
    private var lastAppliedFromExtension: List<PerHostSettingsItem>? = null

    fun boot() {
        // 初始化时确保现有桌面端站点规则已反映到 sync profile（不破坏扩展其它字段）
        pushDesktopSitesToSyncStorage(perHostSettingsManager.getStorageData())

        perHostSettingsManager.settingsFlow
            .onEach { list ->
                if (!suppressLoop.get() && list != lastAppliedFromExtension) {
                    lastAppliedFromExtension = null
                    pushDesktopSitesToSyncStorage(list)
                }
            }
            .launchIn(scope)
    }

    private fun pushDesktopSitesToSyncStorage(items: List<PerHostSettingsItem>) {
        val projected = items.map { it.toSyncedRule() }
        val currentStored = extensionSyncStorage.getState()
        if (currentStored.profile == null && projected.isEmpty()) {
            // 全新配置且尚无桌面站点规则时保持 revision = 0，避免首次配对触发 409 冲突
            return
        }
        if (currentStored.profile?.siteRules == projected) {
            return
        }
        extensionSyncStorage.updateFromDesktop { profile ->
            profile.copy(siteRules = projected)
        }
    }

    /**
     * 扩展端推送新档案并落盘后调用，将扩展侧 siteRules 合并至桌面端 PerHostSettingsManager
     */
    fun onExtensionProfilePushed(
        pushedSiteRules: List<SyncedSiteRule>,
        baseRevision: Long,
        force: Boolean,
    ) {
        if (force && pushedSiteRules.isEmpty() && perHostSettingsManager.getStorageData().isNotEmpty()) {
            // 扩展首次无基线强制上传空列表时，反向把桌面已有规则补回扩展，绝不抹除桌面规则
            pushDesktopSitesToSyncStorage(perHostSettingsManager.getStorageData())
            return
        }

        val currentDesktop = perHostSettingsManager.getStorageData()
        val existingByKey = currentDesktop.associateBy { PerHostSettingsManager.normalizePattern(it.host) }

        val mergedList = pushedSiteRules
            .filter { it.host.isNotBlank() }
            .map { synced ->
                val key = PerHostSettingsManager.normalizePattern(synced.host)
                val existing = existingByKey[key]
                PerHostSettingsItem(
                    host = synced.host.trim(),
                    username = synced.username,
                    // 同步报文已脱敏为 null 时保留桌面原有密码，仅在扩展明确新传非空密码时更新
                    password = synced.password?.takeIf { it.isNotBlank() } ?: existing?.password,
                    userAgent = synced.userAgent,
                    threadCount = synced.threadCount,
                    speedLimit = synced.speedLimit,
                    maxConcurrentDownloads = synced.maxConcurrentDownloads,
                    customHeaders = existing?.customHeaders,
                    autoCapture = synced.autoCapture,
                    showFloatingBar = synced.showFloatingBar,
                )
            }

        // 若无基线 (baseRevision == 0)，保留桌面端原有但扩展未包含的条目；若基于已有版本增量编辑，则以扩展结果为准
        val finalList = if (baseRevision == 0L) {
            val pushedKeys = mergedList.map { PerHostSettingsManager.normalizePattern(it.host) }.toSet()
            mergedList + currentDesktop.filter { PerHostSettingsManager.normalizePattern(it.host) !in pushedKeys }
        } else {
            mergedList
        }

        if (finalList == currentDesktop) return

        suppressLoop.set(true)
        try {
            lastAppliedFromExtension = finalList
            perHostSettingsManager.setSettingsData(finalList)
        } finally {
            suppressLoop.set(false)
        }
    }

    private fun PerHostSettingsItem.toSyncedRule(): SyncedSiteRule = SyncedSiteRule(
        host = host,
        username = username,
        password = null,
        hasPassword = !password.isNullOrBlank(),
        hasCustomHeaders = !customHeaders.isNullOrEmpty(),
        userAgent = userAgent,
        threadCount = threadCount,
        maxConcurrentDownloads = maxConcurrentDownloads,
        speedLimit = speedLimit,
        autoCapture = autoCapture,
        showFloatingBar = showFloatingBar,
    )
}
