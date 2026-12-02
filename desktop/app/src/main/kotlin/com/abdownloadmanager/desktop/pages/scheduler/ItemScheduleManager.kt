package com.abdownloadmanager.desktop.pages.scheduler

import com.abdownloadmanager.desktop.storage.DesktopExtraDownloadItemSettings
import com.abdownloadmanager.shared.storage.ExtraDownloadSettingsStorage
import com.abdownloadmanager.shared.util.DownloadSystem
import ir.amirab.downloader.DownloadManagerEvents
import ir.amirab.downloader.monitor.IDownloadMonitor
import ir.amirab.downloader.monitor.statusOrFinished
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.util.desktop.poweraction.PowerActionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * 单任务独立计划任务调度器：
 * - 负责管理每个下载项的定时开始（scheduledStartEpochMs）与定时停止（scheduledStopEpochMs）；
 * - 在任务开始前将单任务自定义的最大重试次数（maxRetryCount）注入 DownloadJob。
 */
class ItemScheduleManager(
    private val scope: CoroutineScope,
    private val downloadSystem: DownloadSystem,
    private val downloadMonitor: IDownloadMonitor,
    private val extraDownloadSettingsStorage: ExtraDownloadSettingsStorage<DesktopExtraDownloadItemSettings>,
) {
    private val startJobs = ConcurrentHashMap<Long, Job>()
    private val stopJobs = ConcurrentHashMap<Long, Job>()

    fun boot() {
        // 启动时扫描已有持久化扩展配置，恢复未到期的单任务计划
        scope.launch {
            extraDownloadSettingsStorage.getAllIds().forEach { id ->
                val settings = extraDownloadSettingsStorage.getExtraDownloadItemSettings(id)
                syncTimersForItem(settings, cleanupExpired = true)
            }
        }

        // 监听扩展设置变化，动态更新对应任务的计划计时器
        extraDownloadSettingsStorage.updates
            .onEach { settings ->
                syncTimersForItem(settings, cleanupExpired = false)
            }
            .launchIn(scope)

        // 监听下载生命周期事件：注入单任务重试次数、清理已结束/已删除任务的定时器
        downloadSystem.downloadEvents
            .onEach { event ->
                when (event) {
                    is DownloadManagerEvents.OnJobStarting -> {
                        val settings = extraDownloadSettingsStorage.getExtraDownloadItemSettings(event.downloadItem.id)
                        settings.maxRetryCount?.let { retries ->
                            downloadSystem.downloadManager.setJobRetryOverride(event.downloadItem.id, retries)
                        }
                    }

                    is DownloadManagerEvents.OnJobCompleted,
                    is DownloadManagerEvents.OnJobRemoved -> {
                        cancelTimersForItem(event.downloadItem.id)
                    }

                    else -> Unit
                }
            }
            .launchIn(scope)
    }

    private fun cancelTimersForItem(id: Long) {
        startJobs.remove(id)?.cancel()
        stopJobs.remove(id)?.cancel()
    }

    private suspend fun syncTimersForItem(
        settings: DesktopExtraDownloadItemSettings,
        cleanupExpired: Boolean,
    ) {
        val id = settings.id
        val now = System.currentTimeMillis()
        var current = settings
        var changed = false

        val startAt = current.scheduledStartEpochMs
        startJobs.remove(id)?.cancel()
        if (startAt != null) {
            if (startAt <= now) {
                if (cleanupExpired) {
                    current = current.copy(scheduledStartEpochMs = null)
                    changed = true
                } else {
                    triggerScheduledStart(id)
                }
            } else {
                startJobs[id] = scope.launch {
                    delay(startAt - now)
                    triggerScheduledStart(id)
                }
            }
        }

        val stopAt = current.scheduledStopEpochMs
        stopJobs.remove(id)?.cancel()
        if (stopAt != null) {
            if (stopAt <= now) {
                if (cleanupExpired) {
                    current = current.copy(scheduledStopEpochMs = null)
                    changed = true
                } else {
                    triggerScheduledStop(id)
                }
            } else {
                stopJobs[id] = scope.launch {
                    delay(stopAt - now)
                    triggerScheduledStop(id)
                }
            }
        }

        if (changed) {
            extraDownloadSettingsStorage.setExtraDownloadItemSettings(current)
        }
    }

    private suspend fun triggerScheduledStart(id: Long) {
        startJobs.remove(id)
        val latest = extraDownloadSettingsStorage.getExtraDownloadItemSettings(id)
        extraDownloadSettingsStorage.setExtraDownloadItemSettings(
            latest.copy(scheduledStartEpochMs = null)
        )
        latest.maxRetryCount?.let { retries ->
            downloadSystem.downloadManager.setJobRetryOverride(id, retries)
        }
        if (downloadSystem.downloadManager.canActivateJob(id)) {
            downloadSystem.userManualResume(id)
        }
    }

    private suspend fun triggerScheduledStop(id: Long) {
        stopJobs.remove(id)
        val latest = extraDownloadSettingsStorage.getExtraDownloadItemSettings(id)
        extraDownloadSettingsStorage.setExtraDownloadItemSettings(
            latest.copy(scheduledStopEpochMs = null)
        )
        downloadSystem.manualPause(id)
    }

    fun getItemSettings(id: Long): DesktopExtraDownloadItemSettings {
        return extraDownloadSettingsStorage.getExtraDownloadItemSettings(id)
    }

    fun isItemActive(id: Long): Boolean {
        val state = downloadMonitor.downloadListFlow.value.firstOrNull { it.id == id }
        return state?.statusOrFinished() is DownloadJobStatus.IsActive
    }

    suspend fun applyTaskSchedule(
        itemIds: List<Long>,
        scheduledStartEpochMs: Long?,
        scheduledStopEpochMs: Long?,
        pauseIfActiveForLaterStart: Boolean,
        maxRetryCount: Int?,
        openFileOnFinish: Boolean,
        openFolderOnFinish: Boolean,
        exitAppOnFinish: Boolean,
        powerActionTypeOnFinish: PowerActionConfig.Type?,
        powerActionUseForceOnFinish: Boolean,
    ) {
        itemIds.distinct().forEach { id ->
            if (pauseIfActiveForLaterStart && scheduledStartEpochMs != null && isItemActive(id)) {
                downloadSystem.manualPause(id)
            }
            maxRetryCount?.let { retries ->
                downloadSystem.downloadManager.setJobRetryOverride(id, retries)
            }
            val updated = DesktopExtraDownloadItemSettings(
                id = id,
                powerActionTypeOnFinish = powerActionTypeOnFinish,
                powerActionUseForceOnFinish = powerActionUseForceOnFinish,
                scheduledStartEpochMs = scheduledStartEpochMs,
                scheduledStopEpochMs = scheduledStopEpochMs,
                maxRetryCount = maxRetryCount?.coerceIn(0, 1024),
                openFileOnFinish = openFileOnFinish,
                openFolderOnFinish = openFolderOnFinish,
                exitAppOnFinish = exitAppOnFinish,
            )
            extraDownloadSettingsStorage.setExtraDownloadItemSettings(updated)
        }
    }

    suspend fun clearTaskSchedule(itemIds: List<Long>) {
        itemIds.distinct().forEach { id ->
            cancelTimersForItem(id)
            extraDownloadSettingsStorage.deleteExtraDownloadItemSettings(id)
        }
    }
}
