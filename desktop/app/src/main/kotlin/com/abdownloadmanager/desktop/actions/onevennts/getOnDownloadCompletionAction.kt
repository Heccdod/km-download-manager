package com.abdownloadmanager.desktop.actions.onevennts

import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.PowerActionManager
import ir.amirab.util.desktop.poweraction.PowerActionConfig
import com.abdownloadmanager.desktop.pages.poweractionalert.PowerActionComponent
import com.abdownloadmanager.desktop.storage.DesktopExtraDownloadItemSettings
import com.abdownloadmanager.shared.storage.ExtraDownloadSettingsStorage
import com.abdownloadmanager.shared.util.DownloadItemOpener
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.ondownloadcompletion.OnDownloadCompletionAction
import com.abdownloadmanager.shared.util.ondownloadcompletion.OnDownloadCompletionActionProvider
import ir.amirab.downloader.downloaditem.IDownloadItem
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class DesktopOnDownloadCompletionActionProvider(
    private val extraDownloadSettingsStorage: ExtraDownloadSettingsStorage<DesktopExtraDownloadItemSettings>,
) : OnDownloadCompletionActionProvider, KoinComponent {
    // 延迟注入避免 Koin 初始化阶段循环依赖
    private val powerActionManager: PowerActionManager by inject()
    private val downloadItemOpener: DownloadItemOpener by inject()
    private val appComponent: AppComponent by inject()
    private val downloadSystem: DownloadSystem by inject()

    override suspend fun getOnDownloadCompletionAction(downloadItem: IDownloadItem): List<OnDownloadCompletionAction> {
        val downloadId = downloadItem.id
        val extraDownloadItemSettings = extraDownloadSettingsStorage.getExtraDownloadItemSettings(downloadId)
        return buildList {
            if (extraDownloadItemSettings.openFileOnFinish) {
                add(OpenFileOnDownloadFinish(downloadItemOpener))
            }
            if (extraDownloadItemSettings.openFolderOnFinish) {
                add(OpenFolderOnDownloadFinish(downloadItemOpener))
            }
            val powerAction = extraDownloadItemSettings.getPowerActionConfigOnFinish()
            if (powerAction != null) {
                add(PowerActionOnDownloadFinish(powerActionManager, powerAction, downloadSystem))
            }
            add(
                CleanExtraSettingsOnDownloadFinish(extraDownloadSettingsStorage)
            )
            // 若未选择电源动作但勾选了退出应用，则在清理扩展配置后退出
            if (powerAction == null && extraDownloadItemSettings.exitAppOnFinish) {
                add(ExitAppOnDownloadFinish(appComponent, downloadSystem))
            }
        }
    }
}

class OpenFileOnDownloadFinish(
    private val downloadItemOpener: DownloadItemOpener,
) : OnDownloadCompletionAction {
    override suspend fun onDownloadCompleted(downloadItem: IDownloadItem) {
        runCatching { downloadItemOpener.openDownloadItem(downloadItem.id) }
    }
}

class OpenFolderOnDownloadFinish(
    private val downloadItemOpener: DownloadItemOpener,
) : OnDownloadCompletionAction {
    override suspend fun onDownloadCompleted(downloadItem: IDownloadItem) {
        runCatching { downloadItemOpener.openDownloadItemFolder(downloadItem.id) }
    }
}

class ExitAppOnDownloadFinish(
    private val appComponent: AppComponent,
    private val downloadSystem: DownloadSystem,
) : OnDownloadCompletionAction {
    override suspend fun onDownloadCompleted(downloadItem: IDownloadItem) {
        if (downloadSystem.downloadManager.getActiveCount() > 0) return
        appComponent.exitApp()
    }
}

class PowerActionOnDownloadFinish(
    val powerActionManager: PowerActionManager,
    val powerActionConfig: PowerActionConfig,
    private val downloadSystem: DownloadSystem,
) : OnDownloadCompletionAction {
    override suspend fun onDownloadCompleted(downloadItem: IDownloadItem) {
        if (downloadSystem.downloadManager.getActiveCount() > 0) return
        powerActionManager.initiatePowerAction(
            powerActionConfig,
            PowerActionComponent.PowerActionReason.DownloadFinished,
        )
    }
}

