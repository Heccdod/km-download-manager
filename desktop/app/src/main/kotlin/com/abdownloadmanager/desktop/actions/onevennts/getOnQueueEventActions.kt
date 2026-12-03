package com.abdownloadmanager.desktop.actions.onevennts

import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.PowerActionManager
import ir.amirab.util.desktop.poweraction.PowerActionConfig
import com.abdownloadmanager.desktop.pages.poweractionalert.PowerActionComponent
import com.abdownloadmanager.desktop.storage.DesktopExtraQueueSettings
import com.abdownloadmanager.shared.storage.IExtraQueueSettingsStorage
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.onqueuecompletion.OnQueueCompletionActionProvider
import com.abdownloadmanager.shared.util.onqueuecompletion.OnQueueEventAction
import ir.amirab.util.osfileutil.FileUtils
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File

class DesktopOnQueueEventActionProvider(
    private val desktopExtraQueueSettingsStorage: IExtraQueueSettingsStorage<DesktopExtraQueueSettings>,
) : OnQueueCompletionActionProvider, KoinComponent {
    // 延迟注入避免 Koin 图初始化阶段出现循环依赖
    private val powerActionManager: PowerActionManager by inject()
    private val appComponent: AppComponent by inject()
    private val downloadSystem: DownloadSystem by inject()

    override suspend fun getOnQueueEventActions(queueId: Long): List<OnQueueEventAction> {
        return desktopExtraQueueSettingsStorage.getExtraQueueSettings(queueId).let { settings ->
            buildList {
                settings.openFilePathOnFinish
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { path ->
                        add(OpenFileOnQueueFinish(path))
                    }
                val powerAction = settings.getPowerActionConfigOnFinish()
                if (powerAction != null) {
                    add(
                        PowerActionOnQueueFinishOrTimeEnd(
                            powerActionManager,
                            powerAction,
                            downloadSystem,
                        )
                    )
                } else if (settings.exitAppOnFinish) {
                    add(ExitAppOnQueueFinish(appComponent, downloadSystem))
                }
            }
        }
    }
}

class OpenFileOnQueueFinish(
    private val filePath: String,
) : OnQueueEventAction {
    override suspend fun onQueueCompleted(queueId: Long) {
        val file = File(filePath)
        if (file.exists()) {
            runCatching { FileUtils.openFile(file) }
        }
    }

    override suspend fun onQueueEndTimeReached(queueId: Long) = Unit
}

class ExitAppOnQueueFinish(
    private val appComponent: AppComponent,
    private val downloadSystem: DownloadSystem,
) : OnQueueEventAction {
    override suspend fun onQueueCompleted(queueId: Long) {
        if (downloadSystem.downloadManager.getActiveCount() > 0) return
        appComponent.exitApp()
    }

    override suspend fun onQueueEndTimeReached(queueId: Long) {
        if (downloadSystem.downloadManager.getActiveCount() > 0) return
        appComponent.exitApp()
    }
}

class PowerActionOnQueueFinishOrTimeEnd(
    private val powerActionManager: PowerActionManager,
    private val powerActionConfig: PowerActionConfig,
    private val downloadSystem: DownloadSystem,
) : OnQueueEventAction {
    override suspend fun onQueueCompleted(queueId: Long) {
        if (downloadSystem.downloadManager.getActiveCount() > 0) return
        powerActionManager.initiatePowerAction(
            powerActionConfig,
            PowerActionComponent.PowerActionReason.QueueWorkFinished
        )
    }

    override suspend fun onQueueEndTimeReached(queueId: Long) {
        if (downloadSystem.downloadManager.getActiveCount() > 0) return
        powerActionManager.initiatePowerAction(
            powerActionConfig,
            PowerActionComponent.PowerActionReason.QueueEndTimeReached
        )
    }
}
