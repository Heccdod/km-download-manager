package com.abdownloadmanager.desktop.integration

import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.repository.AppRepository
import com.abdownloadmanager.desktop.storage.ExtensionSyncStorage
import com.abdownloadmanager.desktop.utils.AppInfo
import com.abdownloadmanager.integration.IntegrationHandler
import com.abdownloadmanager.integration.model.*
import com.abdownloadmanager.shared.downloaderinui.BasicDownloadItem
import com.abdownloadmanager.shared.downloaderinui.DownloaderInUiRegistry
import com.abdownloadmanager.shared.downloaderinui.http.applyToHLSDownload
import com.abdownloadmanager.shared.downloaderinui.http.applyToHttpDownload
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import com.abdownloadmanager.shared.pages.adddownload.ImportOptions
import com.abdownloadmanager.shared.pages.adddownload.SilentImportOptions
import com.abdownloadmanager.shared.ui.theme.ThemeManager
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsManager
import com.abdownloadmanager.shared.util.perhostsettings.getSettingsForURL
import ir.amirab.downloader.NewDownloadItemProps
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.hls.HLSDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.queue.QueueManager
import ir.amirab.downloader.utils.OnDuplicateStrategy
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class IntegrationHandlerImp : IntegrationHandler, KoinComponent {
    val appComponent by inject<AppComponent>()
    val downloadSystem by inject<DownloadSystem>()
    val queueManager by inject<QueueManager>()
    val appSettings by inject<AppRepository>()
    private val downloaderInUiRegistry by inject<DownloaderInUiRegistry>()
    private val themeManager by inject<ThemeManager>()
    private val extensionSyncStorage by inject<ExtensionSyncStorage>()
    private val perHostSettingsManager by inject<PerHostSettingsManager>()
    private val siteSyncBridge by inject<SiteSyncBridge>()

    override suspend fun addDownloadByGui(
        request: AddDownloadsFromIntegration
    ) {
        val list = request.items
        val options = request.options
        val desktopSettings = appComponent.appSettings
        val preferSilentToast = desktopSettings.silentDownloadNotificationOnly.value ||
            (desktopSettings.showDownloadStartToast.value && !desktopSettings.showDownloadProgressDialog.value)
        appComponent.externalCredentialComingIntoApp(
            list.map {
                convertToDownloadSystemCredentials(it)
            },
            options = ImportOptions(
                silentImport = when {
                    preferSilentToast -> SilentImportOptions(
                        silentDownload = true,
                        notifyOnlyToast = true,
                    )
                    options.silentAdd -> SilentImportOptions(
                        silentDownload = options.silentStart,
                    )
                    else -> null
                }
            )
        )
    }

    override fun listQueues(): List<ApiQueueModel> {
        return queueManager.getAll().map { downloadQueue ->
            val queueModel = downloadQueue.getQueueModel()
            ApiQueueModel(id = queueModel.id, name = queueModel.name)
        }
    }

    private fun buildDesktopSyncState(): DesktopSyncState {
        val desktopSettings = appComponent.appSettings
        val silentPreferred = desktopSettings.silentDownloadNotificationOnly.value ||
            (desktopSettings.showDownloadStartToast.value && !desktopSettings.showDownloadProgressDialog.value)
        return DesktopSyncState(
            language = desktopSettings.selectedLanguage.value,
            themeIsLight = themeManager.currentThemeColor.value.isLight,
            silentToastPreferred = silentPreferred,
            appVersion = AppInfo.version.toString(),
        )
    }

    override fun getSyncConfig(): SyncConfigResponse {
        val stored = extensionSyncStorage.getState()
        return SyncConfigResponse(
            desktop = buildDesktopSyncState(),
            extensionProfile = sanitizeProfileForHttp(stored.profile),
            revision = stored.revision,
            updatedAtEpochMs = stored.updatedAtEpochMs,
        )
    }

    override fun updateSyncConfig(request: UpdateExtensionSyncRequest): UpdateSyncConfigResult {
        val sanitizedRequest = request.copy(
            profile = sanitizeProfileForHttp(request.profile) ?: request.profile,
        )
        val (conflict, _) = extensionSyncStorage.updateProfile(sanitizedRequest)
        if (!conflict) {
            siteSyncBridge.onExtensionProfilePushed(
                pushedSiteRules = request.profile.siteRules,
                baseRevision = request.baseRevision,
                force = request.force,
            )
        }
        val latest = extensionSyncStorage.getState()
        return UpdateSyncConfigResult(
            conflict = conflict,
            response = SyncConfigResponse(
                desktop = buildDesktopSyncState(),
                extensionProfile = sanitizeProfileForHttp(latest.profile),
                revision = latest.revision,
                updatedAtEpochMs = latest.updatedAtEpochMs,
            ),
        )
    }

    private fun sanitizeProfileForHttp(profile: ExtensionSyncProfile?): ExtensionSyncProfile? {
        profile ?: return null
        val desktopByKey = perHostSettingsManager.getStorageData()
            .associateBy { PerHostSettingsManager.normalizePattern(it.host) }
        val sanitizedRules = profile.siteRules.map { rule ->
            val desktopItem = desktopByKey[PerHostSettingsManager.normalizePattern(rule.host)]
            rule.copy(
                password = null,
                hasPassword = rule.hasPassword || !rule.password.isNullOrBlank() || !desktopItem?.password.isNullOrBlank(),
                hasCustomHeaders = rule.hasCustomHeaders || !desktopItem?.customHeaders.isNullOrEmpty(),
            )
        }
        return profile.copy(siteRules = sanitizedRules)
    }

    override suspend fun addDownload(task: NewDownloadTask): Long {
        val addDownloaderInUiProps = convertToDownloadSystemCredentials(task.downloadSource)
        val downloaderInUi = downloaderInUiRegistry.getDownloaderOf(
            addDownloaderInUiProps.credentials
        ) ?: error("Downloader for ${addDownloaderInUiProps.credentials::class.qualifiedName} not found")
        val bareItem = downloaderInUi.createBareDownloadItem(
            addDownloaderInUiProps.credentials,
            basicDownloadItem = BasicDownloadItem(
                folder = task.folder ?: appSettings.saveLocation.value,
                name = task.name ?: addDownloaderInUiProps.extraConfig.suggestedName
                ?: task.downloadSource.link.substringAfterLast("/"),
            ),
        )
        val matchedSite = perHostSettingsManager.getSettingsForURL(task.downloadSource.link)
        val downloadItem = if (matchedSite != null) {
            when (bareItem) {
                is HttpDownloadItem -> matchedSite.applyToHttpDownload(bareItem)
                is HLSDownloadItem -> matchedSite.applyToHLSDownload(bareItem)
                else -> bareItem
            }
        } else {
            bareItem
        }
        val id = downloadSystem.addDownload(
            newDownload = NewDownloadItemProps(
                downloadItem = downloadItem,
                onDuplicateStrategy = OnDuplicateStrategy.default(),
                extraConfig = null,
                context = EmptyContext,
            ),
            queueId = task.queueId,
            categoryId = task.categoryId,
        )
        val queueId = task.queueId
        // either start the queue or manually start the download
        // both of them at the same time is not good idea
        if (task.startQueue && queueId != null) {
            val queue = queueManager.getQueue(queueId)
            queue.start()
        } else {
            if (task.startDownload) {
                downloadSystem.userManualResume(id)
            }
        }
        return id
    }

    companion object {
        private fun convertToDownloadSystemCredentials(it: IDownloadCredentialsFromIntegration): AddDownloadCredentialsInUiProps {
            val credentials = when (it) {
                is HttpDownloadCredentialsFromIntegration -> {
                    HttpDownloadCredentials(
                        link = it.link,
                        headers = it.headers,
                        downloadPage = it.downloadPage,
                    )
                }

                is HLSDownloadCredentialsFromIntegration -> {
                    HLSDownloadCredentials(
                        link = it.link,
                        headers = it.headers,
                        downloadPage = it.downloadPage,
                    )
                }
            }
            return AddDownloadCredentialsInUiProps(
                credentials = credentials,
                extraConfig = AddDownloadCredentialsInUiProps.Configs(
                    suggestedName = it.suggestedName,
                )
            )
        }
    }
}
