package com.abdownloadmanager.desktop

import com.abdownloadmanager.UpdateManager
import com.abdownloadmanager.desktop.pages.addDownload.multiple.DesktopAddMultiDownloadComponent
import com.abdownloadmanager.desktop.pages.addDownload.single.DesktopAddSingleDownloadComponent
import com.abdownloadmanager.desktop.pages.batchdownload.DesktopBatchDownloadComponent
import com.abdownloadmanager.desktop.pages.category.DesktopCategoryDialogManager
import com.abdownloadmanager.desktop.pages.checksum.DesktopFileChecksumComponent
import com.abdownloadmanager.desktop.pages.editdownload.DesktopEditDownloadComponent
import com.abdownloadmanager.desktop.pages.enterurl.DesktopEnterNewURLComponent
import com.abdownloadmanager.desktop.pages.home.HomeComponent
import com.abdownloadmanager.desktop.pages.migration.AbdmMigrationComponent
import com.abdownloadmanager.desktop.pages.perhostsettings.DesktopPerHostSettingsComponent
import com.abdownloadmanager.desktop.pages.poweractionalert.PowerActionComponent
import com.abdownloadmanager.desktop.pages.queue.QueuesComponent
import com.abdownloadmanager.desktop.pages.settings.DesktopSettingsComponent
import com.abdownloadmanager.desktop.pages.singleDownloadPage.DesktopSingleDownloadComponent
import com.abdownloadmanager.desktop.pages.toast.enqueueToastWithCapacity
import com.abdownloadmanager.desktop.repository.AppRepository
import com.abdownloadmanager.desktop.storage.AppSettingsStorage
import com.abdownloadmanager.desktop.storage.DesktopExtraDownloadItemSettings
import com.abdownloadmanager.desktop.storage.PageStatesStorage
import com.abdownloadmanager.desktop.ui.widget.MessageDialogModel
import com.abdownloadmanager.desktop.utils.AppInfo
import com.abdownloadmanager.desktop.utils.DetachedLauncher
import com.abdownloadmanager.desktop.utils.ForbiddenBrowserHandoff
import com.abdownloadmanager.desktop.utils.ForbiddenToastAction
import com.abdownloadmanager.desktop.utils.IntegrationPortBroadcaster
import com.abdownloadmanager.desktop.utils.singleInstance.SingleInstanceManager
import com.abdownloadmanager.integration.Integration
import com.abdownloadmanager.updateapplier.DesktopDirectLinkUpdateApplier
import com.abdownloadmanager.integration.IntegrationResult
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.downloaderinui.DownloaderInUiRegistry
import com.abdownloadmanager.shared.downloaderror.DownloadErrorComponent
import com.abdownloadmanager.shared.pagemanager.*
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadComponent
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadConfig
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import com.abdownloadmanager.shared.pages.adddownload.ImportOptions
import com.abdownloadmanager.shared.pages.adddownload.single.BaseAddSingleDownloadComponent
import com.abdownloadmanager.shared.pages.adddownload.single.DuplicateDownloadAction
import com.abdownloadmanager.shared.pages.category.CategoryComponent
import com.abdownloadmanager.shared.pages.updater.UpdateComponent
import com.abdownloadmanager.shared.storage.ExtraDownloadSettingsStorage
import com.abdownloadmanager.shared.storage.ISelectQueueStorage
import com.abdownloadmanager.shared.ui.widget.MessageDialogType
import com.abdownloadmanager.shared.ui.widget.NotificationModel
import com.abdownloadmanager.shared.ui.widget.NotificationType
import com.abdownloadmanager.shared.util.*
import com.abdownloadmanager.shared.util.category.CategoryManager
import com.abdownloadmanager.shared.util.category.CategorySelectionMode
import com.abdownloadmanager.shared.util.category.DefaultCategories
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.mvi.ContainsEffects
import com.abdownloadmanager.shared.util.mvi.supportEffects
import com.abdownloadmanager.shared.util.notification.platformNotificationSound
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsManager
import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.childContext
import com.arkivanov.decompose.router.children.ChildNavState
import com.arkivanov.decompose.router.pages.Pages
import com.arkivanov.decompose.router.pages.PagesNavigation
import com.arkivanov.decompose.router.pages.childPages
import com.arkivanov.decompose.router.pages.navigate
import com.arkivanov.decompose.router.slot.*
import ir.amirab.downloader.DownloadManagerEvents
import ir.amirab.downloader.NewDownloadItemProps
import ir.amirab.downloader.destination.IncompleteFileUtil
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.contexts.RemovedBy
import ir.amirab.downloader.downloaditem.contexts.ResumedBy
import ir.amirab.downloader.downloaditem.contexts.ResumingInfo
import ir.amirab.downloader.downloaditem.contexts.User
import ir.amirab.downloader.monitor.ProcessingDownloadItemState
import ir.amirab.downloader.monitor.isDownloadActiveFlow
import ir.amirab.downloader.queue.DefaultQueueInfo
import ir.amirab.downloader.queue.QueueManager
import ir.amirab.util.URLOpener
import ir.amirab.util.compose.IIconResolver
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.asStringSourceWithARgs
import ir.amirab.util.compose.resources.MyStringResource
import java.util.concurrent.ConcurrentHashMap
import ir.amirab.util.coroutines.launchWithDeferred
import ir.amirab.util.desktop.poweraction.PowerActionConfig
import ir.amirab.util.flow.mapStateFlow
import ir.amirab.util.osfileutil.FileUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.system.exitProcess

sealed interface AppEffects {
    data class SimpleNotificationNotification(
        val notificationModel: NotificationModel,
    ) : AppEffects
}

class AppComponent(
    ctx: ComponentContext,
) : BaseComponent(ctx),
    DesktopDownloadDialogManager,
    DesktopAddDownloadDialogManager,
    DownloadErrorDialogManager,
    DesktopCategoryDialogManager,
    EditDownloadDialogManager,
    FileChecksumDialogManager,
    QueuePageManager,
    NotificationSender,
    DownloadItemOpener,
    PerHostSettingsPageManager,
    PowerActionManager,
    EnterNewURLDialogManager,
    SettingsPageManager,
    OpenSourceLibrariesPageManager,
    TranslatorsPageManager,
    AboutPageManager,
    BatchDownloadPageManager,
    ExitApplicationRequestManager,
    ContainsEffects<AppEffects> by supportEffects(),
    KoinComponent {
    val applicationScope: CoroutineScope by inject()
    val appRepository: AppRepository by inject()
    val appSettings: AppSettingsStorage by inject()
    val downloaderInUiRegistry: DownloaderInUiRegistry by inject()
    private val queueManager: QueueManager by inject()
    private val defaultCategories: DefaultCategories by inject()
    private val integration: Integration by inject()
    private val perHostSettingsManager: PerHostSettingsManager by inject()
    val iconFromUriResolver: IIconResolver by inject()
    val updaterManager: UpdateManager by inject()
    val extraDownloadSettingStorage: ExtraDownloadSettingsStorage<DesktopExtraDownloadItemSettings> by inject()
    val useSystemTray = appSettings.useSystemTray
    fun openHome() {
        scope.launch {
            showHomeSlot.value.child?.instance.let {
                if (it != null) {
                    it.bringToFront()
                } else {
                    showHome.activate(HomePageConfig())
                }
            }
        }
    }

    fun activateHomeIfNotOpen() {
        scope.launch {
            showHomeSlot.value.child?.instance.let {
                if (it == null) {
                    showHome.activate(HomePageConfig())
                }
            }
        }
    }

    fun closeHome() {
        scope.launch {
            showHome.dismiss()
        }
    }

    @Serializable
    class HomePageConfig

    private val showHome = SlotNavigation<HomePageConfig>()
    val showHomeSlot = childSlot(
        showHome,
        serializer = null,
        key = "home",
        childFactory = { _: HomePageConfig, componentContext: ComponentContext ->
            HomeComponent(
                ctx = componentContext,
                downloadItemOpener = this,
                downloadDialogManager = this,
                enterNewURLDialogManager = this,
                desktopAddDownloadDialogManager = this,
                fileChecksumDialogManager = this,
                categoryDialogManager = this,
                notificationSender = this,
                editDownloadDialogManager = this,
                queuePageManager = this,
                categoryManager = categoryManager,
                downloadSystem = downloadSystem,
                queueManager = queueManager,
                defaultCategories = defaultCategories,
                fileIconProvider = fileIconProvider,
            )
        }
    ).subscribeAsStateFlow()

    class QueuePageConfig(
        val selectedQueue: Long? = null
    )

    private val showQueues = SlotNavigation<QueuePageConfig>()
    val showQueuesSlot = childSlot(
        showQueues,
        serializer = null,
        key = "queues",
        childFactory = { config: QueuePageConfig, componentContext: ComponentContext ->
            QueuesComponent(componentContext, this::closeQueues).apply {
                config.selectedQueue?.let {
                    onQueueSelected(it)
                }
            }
        }
    ).subscribeAsStateFlow()

    class BatchDownloadConfig

    private val batchDownload = SlotNavigation<BatchDownloadConfig>()
    val batchDownloadSlot = childSlot(
        batchDownload,
        serializer = null,
        key = "batchDownload",
        childFactory = { _: BatchDownloadConfig, componentContext: ComponentContext ->
            DesktopBatchDownloadComponent(
                ctx = componentContext,
                onClose = this::closeBatchDownload,
                importLinks = {
                    openAddDownloadDialog(
                        it.mapNotNull {
                            downloaderInUiRegistry
                                .bestMatchForThisLink(it)
                                ?.createMinimumCredentials(it)
                                ?.let { credentials ->
                                    AddDownloadCredentialsInUiProps(
                                        credentials = credentials,
                                    )
                                }
                        }

                    )
                }
            )
        }
    ).subscribeAsStateFlow()

    private val editDownload = SlotNavigation<Long>()
    val editDownloadSlot = childSlot(
        editDownload,
        serializer = null,
        key = "editDownload",
        childFactory = { editDownloadConfig: Long, componentContext: ComponentContext ->
            DesktopEditDownloadComponent(
                ctx = componentContext,
                onRequestClose = {
                    closeEditDownloadDialog()
                },
                onEdited = { updater, downloadJobExtraConfig ->
                    scope.launch {
                        downloadSystem.editDownload(
                            id = editDownloadConfig,
                            applyUpdate = updater,
                            downloadJobExtraConfig = downloadJobExtraConfig
                        )
                        closeEditDownloadDialog()
                    }
                },
                downloadId = editDownloadConfig,
                acceptEdit = downloadSystem.downloadMonitor
                    .isDownloadActiveFlow(editDownloadConfig)
                    .mapStateFlow { !it },
                downloadSystem = downloadSystem,
                downloaderInUiRegistry = downloaderInUiRegistry,
                iconProvider = fileIconProvider,
                downloadErrorDialogManager = this,
            )
        }
    ).subscribeAsStateFlow()

    override fun openEditDownloadDialog(id: Long) {
        val currentComponent = editDownloadSlot.value.child?.instance
        if (currentComponent != null && currentComponent.downloadId == id) {
            currentComponent.bringToFront()
        } else {
            editDownload.activate(id)
        }
    }

    override fun closeEditDownloadDialog() {
        editDownload.dismiss()
    }

    override fun openSettings() {
        scope.launch {
            showSettingSlot.value.child?.instance.let {
                if (it != null) {
                    it.toFront()
                } else {
                    showSettingWindow.activate(AppSettingPageConfig())
                }

            }
        }
    }

    override fun closeSettings() {
        scope.launch {
            showSettingWindow.dismiss()
        }
    }

    class AppSettingPageConfig

    val showSettingWindow = SlotNavigation<AppSettingPageConfig>()
    val showSettingSlot = childSlot(
        showSettingWindow,
        serializer = null,
        key = "settings",
        childFactory = { configuration: AppSettingPageConfig, componentContext: ComponentContext ->
            DesktopSettingsComponent(
                ctx = componentContext,
                perHostSettingsPageManager = this,
                updateComponent = updater,
                onRequestOpenAbdmMigration = ::openAbdmMigration,
                onRequestInstallLocalUpdate = ::installLocalUpdate,
            )
        }
    ).subscribeAsStateFlow()
    private val pageStatesStorage: PageStatesStorage by inject()
    private val selectQueueStorage: ISelectQueueStorage by inject()

    val downloadSystem: DownloadSystem by inject()
    private val fileIconProvider: FileIconProvider by inject()
    private val addDownloadPageControl = PagesNavigation<AddDownloadConfig>()
    val _openedAddDownloadDialogs = childPages(
        key = "openedAddDownloadDialogs",
        source = addDownloadPageControl,
        serializer = null,
        initialPages = { Pages() },

        pageStatus = { _, _ ->
            ChildNavState.Status.RESUMED
        },
        childFactory = { config, ctx ->
            val component: AddDownloadComponent = when (config) {
                is AddDownloadConfig.SingleAddConfig -> {
                    DesktopAddSingleDownloadComponent(
                        ctx = ctx,
                        onRequestClose = {
                            closeAddDownloadDialog(config.id)
                        },
                        onRequestAddToQueue = { item, queueId, categoryId ->
                            addDownload(
                                item = item,
                                queueId = queueId,
                                categoryId = categoryId,
                            )
                        },
                        categoryDialogManager = this,
                        onRequestDownload = { item, categoryId ->
                            val isNotifyOnly = config.importOptions.silentImport?.notifyOnlyToast == true
                            val deferred = startNewDownload(
                                item = item,
                                categoryId = categoryId,
                                suppressProgressDialog = isNotifyOnly,
                            )
                            if (isNotifyOnly && !appSettings.showDownloadStartToast.value) {
                                scope.launch {
                                    runCatching { deferred.await() }.onSuccess { downloadId ->
                                        val actualName = runCatching {
                                            downloadSystem.getDownloadItemById(downloadId)?.name
                                        }.getOrNull() ?: item.downloadItem.name
                                        showSilentDownloadToast(
                                            downloadId = downloadId,
                                            fileName = actualName,
                                            downloadUrl = item.downloadItem.link,
                                            kind = DownloadToastKind.Started,
                                        )
                                    }
                                }
                            }
                        },
                        openExistingDownload = {
                            openDownloadDialog(it)
                        },
                        downloadItemOpener = this,
                        updateExistingDownloadCredentials = { id, newCredentials, downloadJobExtraConfig ->
                            scope.launch {
                                downloadSystem.downloadManager.updateDownloadItem(
                                    id = id,
                                    downloadJobExtraConfig = downloadJobExtraConfig,
                                    updater = {
                                        it.withCredentials(newCredentials)
                                    }
                                )
                                openDownloadDialog(id)
                            }
                        },

                        id = config.id,
                        importOptions = config.importOptions,
                        initialCredentials = config.newDownload,
                        downloaderInUi = requireNotNull(
                            downloaderInUiRegistry.getDownloaderOf(config.newDownload.credentials)
                        ),
                        lastSavedLocationsStorage = pageStatesStorage,
                        selectQueueStorage = selectQueueStorage,
                        appScope = applicationScope,
                        appSettings = appSettings,
                        appRepository = appRepository,
                        perHostSettingsManager = perHostSettingsManager,
                        downloadSystem = downloadSystem,
                        iconProvider = fileIconProvider,
                        categoryManager = categoryManager,
                        queueManager = queueManager,
                        downloadErrorDialogManager = this,
                        onSilentDuplicateDetected = { fileName, downloadUrl, saveFolder, onDecision ->
                            showDuplicateDownloadToast(
                                dialogId = config.id,
                                fileName = fileName,
                                downloadUrl = downloadUrl,
                                saveFolder = saveFolder,
                                onDecision = onDecision,
                            )
                        },
                        onSilentDuplicateDisposed = {
                            dismissDuplicateDownloadToast(config.id)
                        },
                    )
                }

                is AddDownloadConfig.MultipleAddConfig -> {
                    DesktopAddMultiDownloadComponent(
                        ctx = ctx,
                        id = config.id,
                        onRequestClose = { closeAddDownloadDialog(config.id) },
                        onRequestAddMultipleItem = { items, queueId, categorySelectionMode ->
                            addDownloads(
                                items = items,
                                queueId = queueId,
                                categorySelectionMode = categorySelectionMode
                            )
                        },
                        onRequestDownloadMultipleItem = { items, categorySelectionMode ->
                            startNewDownloads(
                                items = items,
                                categorySelectionMode = categorySelectionMode
                            )
                        },
                        lastSavedLocationsStorage = pageStatesStorage,
                        selectQueueStorage = selectQueueStorage,
                        perHostSettingsManager = perHostSettingsManager,
                        downloadSystem = downloadSystem,
                        fileIconProvider = fileIconProvider,
                        appRepository = appRepository,
                        downloaderInUiRegistry = downloaderInUiRegistry,
                        queueManager = queueManager,
                        categoryManager = categoryManager,
                        categoryDialogManager = this,
                    ).apply { addItems(config.newDownloads) }
                }

                else -> error("should not happened")
            }
            component
        }
    ).subscribeAsStateFlow()
    override val openedAddDownloadDialogs = _openedAddDownloadDialogs.map {
        it.items.mapNotNull { it.instance }
    }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val downloadDialogControl = PagesNavigation<DesktopSingleDownloadComponent.Config>()

    private val _openedDownloadDialogs = childPages(
        key = "openedDownloadDialogs",
        source = downloadDialogControl,
        serializer = null,
        initialPages = { Pages() },
        pageStatus = { _, _ ->
            ChildNavState.Status.RESUMED
        },
        childFactory = { cfg, ctx ->
            DesktopSingleDownloadComponent(
                ctx = ctx,
                downloadItemOpener = this,
                downloadErrorDialogManager = this,
                onDismiss = {
                    closeDownloadDialog(listOf(cfg.id))
                },
                downloadId = cfg.id,
                downloadSystem = downloadSystem,
                appSettings = appSettings,
                appRepository = appRepository,
                applicationScope = applicationScope,
                fileIconProvider = fileIconProvider,
                extraDownloadSettingsStorage = extraDownloadSettingStorage,
            )
        }
    ).subscribeAsStateFlow()

    override val openedDownloadDialogs = _openedDownloadDialogs
        .map { it.items.mapNotNull { it.instance } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val categoryManager: CategoryManager by inject()

    private val categoryPageControl = PagesNavigation<Long>()
    private val _openedCategoryDialogs = childPages(
        key = "openedCategoryDialogs",
        source = categoryPageControl,
        serializer = null,
        initialPages = { Pages() },
        pageStatus = { _, _ ->
            ChildNavState.Status.RESUMED
        },
        childFactory = { cfg, ctx ->
            CategoryComponent(
                ctx = ctx,
                close = {
                    closeCategoryDialog(cfg)
                },
                submit = { submittedCategory ->
                    if (submittedCategory.id < 0) {
                        categoryManager.addCustomCategory(submittedCategory)
                    } else {
                        categoryManager.updateCategory(
                            submittedCategory.id
                        ) {
                            submittedCategory.copy(
                                items = it.items
                            )
                        }
                    }
                    closeCategoryDialog(cfg)
                },
                id = cfg
            )
        }
    ).subscribeAsStateFlow()
    override val openedCategoryDialogs: StateFlow<List<CategoryComponent>> = _openedCategoryDialogs
        .map {
            it.items.mapNotNull { it.instance }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override fun openCategoryDialog(categoryId: Long) {
        scope.launch {
            val component = openedCategoryDialogs.value.find {
                it.id == categoryId
            }
            if (component != null) {
//                component.bringToFront()
            } else {
                categoryPageControl.navigate {
                    val newItems = (it.items.toSet() + categoryId).toList()
                    val copy = it.copy(
                        items = newItems,
                        selectedIndex = newItems.lastIndex
                    )
                    copy
                }
            }
        }
    }

    override fun closeCategoryDialog(categoryId: Long) {
        scope.launch {
            categoryPageControl.navigate {
                val newItems = it.items.filter { config ->
                    config != categoryId
                }
                it.copy(items = newItems, selectedIndex = newItems.lastIndex)
            }
        }
    }

    override fun closeCategoryDialog() {
        scope.launch {
            categoryPageControl.navigate {
                Pages()
            }
        }
    }

    init {
        downloadSystem.downloadEvents
            .filterIsInstance<DownloadManagerEvents.OnJobRemoved>()
            .onEach {
                closeDownloadDialog(listOf(it.downloadItem.id))
                dismissForbiddenDownloadToast(it.downloadItem.id)
            }.launchIn(scope)
    }

    override fun sendNotification(tag: Any, title: StringSource, description: StringSource, type: NotificationType) {
        beep(type)
        showNotification(tag = tag, title = title, description = description, type = type)
    }

    override fun sendDialogNotification(
        title: StringSource,
        description: StringSource,
        type: MessageDialogType,
    ) {
        beep(type.toNotificationType())
        newDialogMessage(MessageDialogModel(title = title, description = description, type = type))
    }

    private fun beep(
        type: NotificationType,
    ) {
        platformNotificationSound().play(type = type)
    }

    private fun showNotification(
        tag: Any,
        title: StringSource,
        description: StringSource,
        type: NotificationType = NotificationType.Info,
    ) {
        sendEffect(
            AppEffects.SimpleNotificationNotification(
                NotificationModel(
                    tag = tag,
                    initialTitle = title,
                    initialDescription = description,
                    initialNotificationType = type
                )
            )
        )
    }

    private val _silentDownloadToasts = MutableStateFlow<List<SilentDownloadToastItem>>(emptyList())
    val silentDownloadToasts: StateFlow<List<SilentDownloadToastItem>> = _silentDownloadToasts.asStateFlow()
    private val suppressAutoProgressDialogIds = java.util.Collections.synchronizedSet(HashSet<Long>())
    private val activeDuplicateToastHandlers = ConcurrentHashMap<String, (DuplicateDownloadAction) -> Unit>()

    private fun isDialogAwaitingDuplicateDecision(dialogId: String): Boolean {
        val component = _openedAddDownloadDialogs.value.items
            .mapNotNull { it.instance }
            .find { it.id == dialogId }
        return component is BaseAddSingleDownloadComponent && component.awaitingSilentDuplicateDecision.value
    }

    private fun enqueueSilentDownloadToast(toast: SilentDownloadToastItem) {
        var evictedPersistent: List<SilentDownloadToastItem> = emptyList()
        _silentDownloadToasts.update { current ->
            val result = enqueueToastWithCapacity(current, toast, maxSize = 4)
            evictedPersistent = result.evicted.filter { it.isPersistent }
            result.retained
        }
        evictedPersistent.forEach { evicted ->
            val handler = activeDuplicateToastHandlers.remove(evicted.toastId)
            handler?.invoke(DuplicateDownloadAction.Skip)
        }
    }

    fun showSilentDownloadToast(
        downloadId: Long,
        fileName: String,
        downloadUrl: String,
        kind: DownloadToastKind = DownloadToastKind.Started,
        notificationType: NotificationType = NotificationType.Info,
    ) {
        beep(notificationType)
        val toast = SilentDownloadToastItem(
            downloadId = downloadId,
            fileName = fileName,
            downloadUrl = downloadUrl,
            kind = kind,
        )
        enqueueSilentDownloadToast(toast)
    }

    fun showDuplicateDownloadToast(
        dialogId: String,
        fileName: String,
        downloadUrl: String,
        saveFolder: String? = null,
        onDecision: (DuplicateDownloadAction) -> Unit,
    ) {
        if (!isDialogAwaitingDuplicateDecision(dialogId)) {
            return
        }
        beep(NotificationType.Warning)
        val toast = SilentDownloadToastItem(
            downloadId = -1L,
            fileName = fileName,
            downloadUrl = downloadUrl,
            saveFolder = saveFolder,
            kind = DownloadToastKind.DuplicatePrompt,
            duplicateDialogId = dialogId,
        )
        // 先清理同 dialogId 既有卡片的 handler，再按保护常驻卡的策略入队
        _silentDownloadToasts.value
            .filter { it.duplicateDialogId == dialogId }
            .forEach { activeDuplicateToastHandlers.remove(it.toastId) }
        activeDuplicateToastHandlers[toast.toastId] = onDecision
        enqueueSilentDownloadToast(toast)
    }

    fun dismissDuplicateDownloadToast(dialogId: String) {
        _silentDownloadToasts.update { current ->
            current.filterNot { item ->
                val matched = item.duplicateDialogId == dialogId
                if (matched) {
                    activeDuplicateToastHandlers.remove(item.toastId)
                }
                matched
            }
        }
    }

    fun onDuplicateToastDecision(
        toast: SilentDownloadToastItem,
        action: DuplicateDownloadAction,
    ) {
        val handler = activeDuplicateToastHandlers.remove(toast.toastId)
        dismissSilentDownloadToast(toast.toastId)
        handler?.invoke(action)
    }

    fun showForbiddenDownloadToast(downloadItem: IDownloadItem) {
        beep(NotificationType.Error)
        val siteHost = ForbiddenBrowserHandoff.extractTargetSiteHost(
            downloadPage = downloadItem.downloadPage,
            downloadUrl = downloadItem.link,
        )
        val toast = SilentDownloadToastItem(
            downloadId = downloadItem.id,
            fileName = downloadItem.name,
            downloadUrl = downloadItem.link,
            downloadPage = downloadItem.downloadPage,
            siteHost = siteHost,
            kind = DownloadToastKind.ForbiddenPrompt,
        )
        enqueueSilentDownloadToast(toast)
    }

    fun dismissForbiddenDownloadToast(downloadId: Long) {
        if (downloadId < 0L) return
        _silentDownloadToasts.update { current ->
            current.filterNot {
                it.kind == DownloadToastKind.ForbiddenPrompt && it.downloadId == downloadId
            }
        }
    }

    fun onForbiddenToastAction(
        toast: SilentDownloadToastItem,
        action: ForbiddenToastAction,
    ) {
        when (action) {
            ForbiddenToastAction.HandoffAndDisableAutoCapture -> {
                handoffForbiddenDownloadToBrowser(
                    downloadId = toast.downloadId,
                    downloadUrl = toast.downloadUrl,
                    downloadPage = toast.downloadPage,
                    disableAutoCapture = true,
                    siteHostOverride = toast.siteHost,
                    toastIdToDismiss = toast.toastId,
                )
            }

            ForbiddenToastAction.HandoffOnly -> {
                handoffForbiddenDownloadToBrowser(
                    downloadId = toast.downloadId,
                    downloadUrl = toast.downloadUrl,
                    downloadPage = toast.downloadPage,
                    disableAutoCapture = false,
                    siteHostOverride = toast.siteHost,
                    toastIdToDismiss = toast.toastId,
                )
            }

            ForbiddenToastAction.Ignore -> {
                dismissSilentDownloadToast(toast.toastId)
            }
        }
    }

    /**
     * 403 被拒任务统一交回默认浏览器下载入口（右下角常驻提示卡与 DownloadErrorDialog 共用）：
     * 1. 若勾选免捕获，则优先对来源页 `downloadPage` 主机（无则回退 `downloadUrl` 主机）局部写入 `autoCapture = false`，
     *    完整保留该站点已有凭据/并发/自定义头，并经 `SiteSyncBridge` 自动同步至扩展；
     * 2. 若任务已下载字节为 0（空失败任务），自动从下载列表移除清理，避免垃圾条目残留；
     * 3. 优先在系统默认浏览器打开 `downloadUrl`（用户已通过 Cloudflare 等验证的浏览器可直接触发下载，为空时回退 `downloadPage`）；
     * 4. 发送简短反馈通知。
     */
    fun handoffForbiddenDownloadToBrowser(
        downloadId: Long,
        downloadUrl: String,
        downloadPage: String?,
        disableAutoCapture: Boolean,
        siteHostOverride: String? = null,
        toastIdToDismiss: String? = null,
    ) {
        if (toastIdToDismiss != null) {
            dismissSilentDownloadToast(toastIdToDismiss)
        }
        if (downloadId >= 0L) {
            dismissForbiddenDownloadToast(downloadId)
        }
        val openedErrorItem = downloadErrorDialogSlot.value.child?.instance?.downloadItem
        if (
            openedErrorItem != null &&
            ((downloadId >= 0L && openedErrorItem.id == downloadId) || openedErrorItem.link == downloadUrl)
        ) {
            closeDownloadErrorDialog()
        }

        val siteHost = siteHostOverride?.takeIf { it.isNotBlank() }
            ?: ForbiddenBrowserHandoff.extractTargetSiteHost(
                downloadPage = downloadPage,
                downloadUrl = downloadUrl,
            )

        val updatedSiteRule = if (disableAutoCapture && !siteHost.isNullOrBlank()) {
            perHostSettingsManager.disableAutoCaptureForHost(siteHost)
        } else {
            null
        }

        if (downloadId >= 0L) {
            scope.launch {
                val itemState = downloadSystem.downloadMonitor.downloadListFlow.value
                    .firstOrNull { it.id == downloadId }
                val isZeroByteFailed = itemState is ProcessingDownloadItemState &&
                    itemState.status !is DownloadJobStatus.IsActive &&
                    !itemState.isWaiting &&
                    itemState.progress <= 0L &&
                    !itemState.hasProgress
                if (isZeroByteFailed) {
                    runCatching {
                        downloadSystem.removeDownload(
                            id = downloadId,
                            alsoRemoveFile = false,
                            context = RemovedBy(User),
                        )
                    }
                }
            }
        }

        val targetBrowserUrl = ForbiddenBrowserHandoff.resolveBrowserHandoffUrl(
            downloadUrl = downloadUrl,
            downloadPage = downloadPage,
        )
        if (!targetBrowserUrl.isNullOrBlank()) {
            URLOpener.openUrl(targetBrowserUrl)
        }

        if (disableAutoCapture && updatedSiteRule != null) {
            val displayHost = siteHost ?: updatedSiteRule.host
            sendNotification(
                tag = "forbidden-handoff-$displayHost",
                title = Res.string.forbidden_download_handoff_disabled_title.asStringSource(),
                description = Res.string.forbidden_download_handoff_disabled_description.asStringSourceWithARgs(
                    Res.string.forbidden_download_handoff_disabled_description_createArgs(
                        host = displayHost,
                    )
                ),
                type = NotificationType.Info,
            )
        } else {
            sendNotification(
                tag = "forbidden-handoff-$downloadId",
                title = Res.string.forbidden_download_handoff_only_title.asStringSource(),
                description = Res.string.forbidden_download_handoff_only_description.asStringSource(),
                type = NotificationType.Info,
            )
        }
    }

    fun dismissSilentDownloadToast(toastId: String) {
        activeDuplicateToastHandlers.remove(toastId)
        _silentDownloadToasts.update { current ->
            current.filterNot { it.toastId == toastId }
        }
    }

    fun onClickSilentDownloadToast(toast: SilentDownloadToastItem) {
        if (toast.isPersistent) return
        dismissSilentDownloadToast(toast.toastId)
        openDownloadDialog(toast.downloadId)
        ir.amirab.util.desktop.PlatformAppActivator.active()
    }

    init {
        downloadSystem
            .downloadEvents
            .onEach {
                onNewDownloadEvent(it)
            }
            .launchIn(scope)
//        IntegrationPortBroadcaster.cleanOnClose()
        integration
            .integrationStatus
            .onEach {
                when (it) {
                    is IntegrationResult.Fail -> {
                        IntegrationPortBroadcaster.setIntegrationPortInFile(null)
                        sendDialogNotification(
                            title = Res.string.cant_run_browser_integration.asStringSource(),
                            type = MessageDialogType.Error,
                            description = it.throwable.localizedMessage.asStringSource()
                        )
                    }

                    IntegrationResult.Inactive -> {
                        IntegrationPortBroadcaster.setIntegrationPortInFile(null)
                    }

                    is IntegrationResult.Success -> {
                        IntegrationPortBroadcaster.setIntegrationPortInFile(it.port)
                    }
                }
            }.launchIn(scope)
    }

    private fun onNewDownloadEvent(it: DownloadManagerEvents) {
        if (it.context[ResumedBy]?.by !is User) {
            //only notify events that is started by user
            return
        }
//                or
//                val qm = downloadSystem.queueManager
//                val queueId = qm.findItemInQueue(it.downloadItem.id)
//                if (queueId != null) {
//                    return@onEach
//                    // skip download events when download is triggered by queue
////                    if (qm.getQueue(queue).isQueueActive){
////                      return@onEach
////                    }
//                }
        if (it is DownloadManagerEvents.OnJobCanceled) {
            val reason = downloadSystem.errorMapperRegistry
                .getReason(it.e) ?: return

            // HTTP 403 被站点拒绝且尚未完成：优先在右下角弹出常驻交回浏览器卡片，替代冰冷错误弹窗；
            // 同时 FailedDownloads 已记录 403 错误详情，用户日后在列表中手动点开 DownloadErrorDialog 仍有一键交回按钮。
            val isForbidden403 = it.downloadItem.status != DownloadStatus.Completed &&
                (ForbiddenBrowserHandoff.isHttp403Error(it.e) || ForbiddenBrowserHandoff.isHttp403Reason(reason))
            if (isForbidden403) {
                showForbiddenDownloadToast(it.downloadItem)
                return
            }

            showDownloadErrorToUser(
                it.downloadItem,
                reason,
                false,
            )
        }
        if (it is DownloadManagerEvents.OnJobCompleted) {
            dismissForbiddenDownloadToast(it.downloadItem.id)
            sendNotification(
                tag = "downloadId=${it.downloadItem.id}",
                title = it.downloadItem.name.asStringSource(),
                description = Res.string.finished.asStringSource(),
                type = NotificationType.Success,
            )
            if (appSettings.showDownloadCompletionDialog.value) {
                openDownloadDialog(it.downloadItem.id)
            }
            if (appSettings.showDownloadFinishToast.value) {
                showSilentDownloadToast(
                    downloadId = it.downloadItem.id,
                    fileName = it.downloadItem.name,
                    downloadUrl = it.downloadItem.link,
                    kind = DownloadToastKind.Completed,
                    notificationType = NotificationType.Success,
                )
            }
        }
        if (it is DownloadManagerEvents.OnJobStarting) {
            dismissForbiddenDownloadToast(it.downloadItem.id)
            val isFirstAttempt = it.context[ResumingInfo]?.isFirstAttempt ?: true
            val suppressed = suppressAutoProgressDialogIds.remove(it.downloadItem.id)
            if (isFirstAttempt && !suppressed && appSettings.showDownloadProgressDialog.value) {
                openDownloadDialog(it.downloadItem.id)
            }
            if (isFirstAttempt && appSettings.showDownloadStartToast.value) {
                showSilentDownloadToast(
                    downloadId = it.downloadItem.id,
                    fileName = it.downloadItem.name,
                    downloadUrl = it.downloadItem.link,
                    kind = DownloadToastKind.Started,
                )
            }
        }
    }

    fun showDownloadErrorToUser(
        downloadItem: IDownloadItem,
        reason: DownloadErrorReason,
        userRequested: Boolean,
    ) {
        val downloadProgressIsAlreadyOpen = openedDownloadDialogs.value.find {
            it.downloadId == downloadItem.id
        } != null
        val autoShowDownloadErrorDialog =
            !downloadProgressIsAlreadyOpen && appSettings.showDownloadCompletionDialog.value
        if (userRequested || autoShowDownloadErrorDialog) {
            openDownloadErrorDialog(
                downloadItem,
                reason,
            )
        } else {
            sendNotification(
                "downloadId=${downloadItem.id}",
                title = downloadItem.name.asStringSource(),
                description = reason.title.asStringSource(),
                type = NotificationType.Error,
            )
        }
    }

    private val downloadErrorDialogNavigation = SlotNavigation<DownloadErrorComponent.DownloadErrorConfig>()
    val downloadErrorDialogSlot = childSlot(
        source = downloadErrorDialogNavigation,
        serializer = DownloadErrorComponent.DownloadErrorConfig.serializer(),
        childFactory = { cfg, cmp ->
            DownloadErrorComponent(
                ctx, cfg, ::closeDownloadErrorDialog,
            )
        }
    ).subscribeAsStateFlow()

    override fun openDownloadErrorDialog(downloadItem: IDownloadItem, reason: DownloadErrorReason) {
        scope.launch {
            downloadErrorDialogNavigation.activate(
                DownloadErrorComponent.DownloadErrorConfig(
                    downloadItem = downloadItem,
                    errorReason = reason
                )
            )
        }
    }

    override fun closeDownloadErrorDialog() {
        scope.launch {
            downloadErrorDialogNavigation.dismiss()
        }
    }


    override suspend fun openDownloadItem(id: Long) {
        val item = downloadSystem.getDownloadItemById(id)
        if (item == null) {
            sendNotification(
                Res.string.open_file,
                Res.string.cant_open_file.asStringSource(),
                Res.string.download_item_not_found.asStringSource(),
                NotificationType.Error,
            )
            return
        }
        openDownloadItem(item)
    }

    override suspend fun openDownloadItem(downloadItem: IDownloadItem) {
        runCatching {
            withContext(Dispatchers.IO) {
                FileUtils.openFile(downloadSystem.getDownloadFile(downloadItem))
            }
        }.onFailure {
            sendNotification(
                Res.string.open_file,
                Res.string.cant_open_file.asStringSource(),
                it.localizedMessage?.asStringSource() ?: Res.string.unknown_error.asStringSource(),
                NotificationType.Error,
            )
            println("Can't open file:${it.message}")
        }
    }

    override suspend fun openDownloadItemWith(id: Long) {
        val item = downloadSystem.getDownloadItemById(id)
        if (item == null) {
            sendNotification(
                Res.string.open_with,
                Res.string.cant_open_file.asStringSource(),
                Res.string.download_item_not_found.asStringSource(),
                NotificationType.Error,
            )
            return
        }
        openDownloadItemWith(item)
    }

    override suspend fun openDownloadItemWith(downloadItem: IDownloadItem) {
        runCatching {
            withContext(Dispatchers.IO) {
                FileUtils.openFileWith(downloadSystem.getDownloadFile(downloadItem))
            }
        }.onFailure {
            sendNotification(
                Res.string.open_with,
                Res.string.cant_open_file.asStringSource(),
                it.localizedMessage?.asStringSource() ?: Res.string.unknown_error.asStringSource(),
                NotificationType.Error,
            )
            println("Can't open with file:${it.message}")
        }
    }

    override suspend fun openDownloadItemFolder(id: Long) {
        val item = downloadSystem.getDownloadItemById(id)
        if (item == null) {
            sendNotification(
                Res.string.open_folder,
                Res.string.cant_open_folder.asStringSource(),
                Res.string.download_item_not_found.asStringSource(),
                NotificationType.Error,
            )
            return
        }
        openDownloadItemFolder(item)
    }

    override suspend fun openDownloadItemFolder(downloadItem: IDownloadItem) {
        runCatching {
            withContext(Dispatchers.IO) {
                val file = downloadSystem.getDownloadFile(downloadItem)
                if (file.exists()) {
                    FileUtils.openFolderOfFile(file)
                } else {
                    val incompleteFile = IncompleteFileUtil.addIncompleteIndicator(file, downloadItem.id)
                    if (incompleteFile.exists() && downloadItem.status != DownloadStatus.Completed) {
                        FileUtils.openFolderOfFile(incompleteFile)
                    } else {
                        FileUtils.openFolder(file.parentFile)
                    }
                }
            }
        }.onFailure {
            sendNotification(
                Res.string.open_folder,
                Res.string.cant_open_folder.asStringSource(),
                it.localizedMessage?.asStringSource() ?: Res.string.unknown_error.asStringSource(),
                NotificationType.Error,
            )
            println("Can't open folder:${it.message}")
        }
    }

    fun externalCredentialComingIntoApp(
        list: List<AddDownloadCredentialsInUiProps>,
        options: ImportOptions
    ) {
        val editDownloadComponent = editDownloadSlot.value.child?.instance
        if (editDownloadComponent != null) {
            list.firstOrNull()?.let {
                editDownloadComponent.importCredential(
                    it.credentials
                )
                editDownloadComponent.bringToFront()
            }
        } else {
            openAddDownloadDialog(list, options)
        }
    }

    private val recentAddDialogRequests = LinkedHashMap<String, Long>()

    override fun openAddDownloadDialog(
        links: List<AddDownloadCredentialsInUiProps>,
        importOptions: ImportOptions,
    ) {
        scope.launch {
            //remove duplicates
            val addDownloadCredentialsProps = links
                .filter { it.credentials.link.isNotBlank() }
                .distinctBy { it.credentials.link }
            if (addDownloadCredentialsProps.isEmpty()) {
                return@launch
            }
            if (addDownloadCredentialsProps.size == 1) {
                val targetLink = addDownloadCredentialsProps.first().credentials.link
                val now = System.currentTimeMillis()
                var shouldSkipByDebounce = false
                synchronized(recentAddDialogRequests) {
                    val iter = recentAddDialogRequests.entries.iterator()
                    while (iter.hasNext()) {
                        if (now - iter.next().value > 2_500L) {
                            iter.remove()
                        }
                    }
                    val lastOpened = recentAddDialogRequests[targetLink]
                    if (lastOpened != null && now - lastOpened <= 2_500L) {
                        shouldSkipByDebounce = true
                    } else {
                        recentAddDialogRequests[targetLink] = now
                    }
                }
                var existingConfigId: String? = null
                addDownloadPageControl.navigate { pages ->
                    val existingIndex = pages.items.indexOfFirst { config ->
                        config is AddDownloadConfig.SingleAddConfig &&
                            config.newDownload.credentials.link == targetLink
                    }
                    if (existingIndex >= 0) {
                        existingConfigId = pages.items[existingIndex].id
                        pages.copy(selectedIndex = existingIndex)
                    } else if (shouldSkipByDebounce) {
                        pages
                    } else {
                        val newItems = buildList {
                            addAll(pages.items)
                            add(
                                AddDownloadConfig.SingleAddConfig(
                                    addDownloadCredentialsProps.first(),
                                    importOptions,
                                )
                            )
                        }
                        pages.copy(
                            items = newItems,
                            selectedIndex = newItems.lastIndex
                        )
                    }
                }
                val matchedId = existingConfigId
                if (matchedId != null) {
                    val existingComponent = _openedAddDownloadDialogs.value.items
                        .mapNotNull { it.instance }
                        .find { it.id == matchedId }
                    val isWaitingDuplicateDecision = existingComponent is BaseAddSingleDownloadComponent &&
                        existingComponent.awaitingSilentDuplicateDecision.value
                    if (isWaitingDuplicateDecision) {
                        // 正在隐藏等待重名决策时，绝不拉起主窗口，而是保持/重新提示重名常驻通知
                        existingComponent.repromptSilentDuplicateIfWaiting()
                    } else if (existingComponent?.shouldShowWindow?.value != false) {
                        ir.amirab.util.desktop.PlatformAppActivator.active()
                    }
                }
            } else {
                addDownloadPageControl.navigate { pages ->
                    val newItems = buildList {
                        addAll(pages.items)
                        add(
                            AddDownloadConfig.MultipleAddConfig(
                                addDownloadCredentialsProps,
                                importOptions,
                            )
                        )
                    }
                    pages.copy(
                        items = newItems,
                        selectedIndex = newItems.lastIndex
                    )
                }
            }
        }
    }

    override fun closeAddDownloadDialog(dialogId: String) {
        scope.launch {
            addDownloadPageControl.navigate {
                val newItems = it.items.filter { config ->
                    config.id != dialogId
                }
                it.copy(items = newItems, selectedIndex = newItems.lastIndex)
            }
        }
    }

    override fun closeAddDownloadDialog() {
        scope.launch {
            addDownloadPageControl.navigate {
                Pages()
            }
        }
    }

    override fun openDownloadDialog(id: Long) {
        scope.launch {
            val component = openedDownloadDialogs.value.find {
                it.downloadId == id
            }
            if (component != null) {
                component.bringToFront()
            } else {
                downloadDialogControl.navigate {
                    val newItems = (it.items.toSet() + DesktopSingleDownloadComponent.Config(id)).toList()
                    val copy = it.copy(
                        items = newItems,
                        selectedIndex = newItems.lastIndex
                    )
                    copy
                }
            }

        }
    }

    override fun closeDownloadDialog(ids: List<Long>) {
        scope.launch {
            downloadDialogControl.navigate {
                val newItems = it.items.filter { config ->
                    config.id !in ids
                }
                it.copy(items = newItems, selectedIndex = newItems.lastIndex)
            }
        }
    }

    override fun closeDownloadDialog() {
        scope.launch {
            downloadDialogControl.navigate {
                Pages()
            }
        }
    }

    private val fileChecksumPagesControl = SlotNavigation<DesktopFileChecksumComponent.Config>()
    val openedFileChecksumDialog = childSlot(
        key = "openedFileChecksumPage",
        source = fileChecksumPagesControl,
        serializer = null,
        childFactory = { config, ctx ->
            DesktopFileChecksumComponent(
                ctx = ctx,
                id = config.id,
                itemIds = config.itemIds,
                closeComponent = {
                    closeFileChecksumPage(config.id)
                },
                downloadSystem = downloadSystem,
            )
        }
    ).subscribeAsStateFlow()

    override fun openFileChecksumPage(ids: List<Long>) {
        scope.launch {
            val instance = openedFileChecksumDialog.value.child?.instance
            if (instance?.itemIds == ids) {
                instance.bringToFront()
            } else {
                fileChecksumPagesControl.navigate {
                    DesktopFileChecksumComponent.Config(itemIds = ids)
                }
            }
        }
    }

    override fun closeFileChecksumPage(dialogId: String) {
        scope.launch {
            fileChecksumPagesControl.dismiss()
        }
    }

    fun addDownloads(
        items: List<NewDownloadItemProps>,
        categorySelectionMode: CategorySelectionMode?,
        queueId: Long?,
    ): Deferred<List<Long>> {
        return scope.launchWithDeferred {
            downloadSystem.addDownload(
                newItemsToAdd = items,
                queueId = queueId,
                categorySelectionMode = categorySelectionMode,
            )
        }
    }

    fun addDownload(
        item: NewDownloadItemProps,
        queueId: Long?,
        categoryId: Long?,
    ): Deferred<Long> {
        return scope.launchWithDeferred {
            downloadSystem.addDownload(
                newDownload = item,
                queueId = queueId,
                categoryId = categoryId,
            )
        }
    }

    fun startNewDownload(
        item: NewDownloadItemProps,
        categoryId: Long?,
        suppressProgressDialog: Boolean = false,
    ): Deferred<Long> {
        return scope.launchWithDeferred {
            downloadSystem.addDownload(
                newDownload = item,
                queueId = DefaultQueueInfo.ID,
                categoryId = categoryId,
            ).also {
                if (suppressProgressDialog) {
                    suppressAutoProgressDialogIds.add(it)
                }
                downloadSystem.userManualResume(it)
            }
        }
    }

    fun startNewDownloads(
        items: List<NewDownloadItemProps>,
        categorySelectionMode: CategorySelectionMode??,
    ): Deferred<List<Long>> {
        return scope.launchWithDeferred {
            downloadSystem.addDownload(
                newItemsToAdd = items,
                queueId = DefaultQueueInfo.ID,
                categorySelectionMode = categorySelectionMode,
            ).also {
                it.forEach {
                    downloadSystem.userManualResume(it)
                }
            }
        }
    }

    private val _showConfirmExitDialog = MutableStateFlow(false)
    val showConfirmExitDialog = _showConfirmExitDialog.asStateFlow()

    fun exitAppAsync() {
        scope.launch { exitApp() }
    }

    suspend fun exitApp() {
        downloadSystem.stopAnything()
        exitProcess(0)
    }

    fun closeConfirmExit() {
        _showConfirmExitDialog.value = false
    }

    override suspend fun requestExitApp() {
        val hasActiveDownloads = downloadSystem.downloadMonitor.activeDownloadCount.value > 0
        if (hasActiveDownloads) {
            _showConfirmExitDialog.value = true
            return
        }
        exitApp()
    }

    override fun openAboutPage() {
        showAboutPage.update { true }
    }

    fun closeAbout() {
        showAboutPage.update { false }
    }

    override fun openOpenSourceLibrariesPage() {
        showOpenSourceLibraries.update { true }
    }

    fun closeOpenSourceLibraries() {
        showOpenSourceLibraries.update { false }
    }

    override fun openTranslatorsPage() {
        showTranslators.update { true }
    }

    override fun closeTranslatorsPage() {
        showTranslators.update { false }
    }

    override fun openQueues(
        openQueueId: Long?,
    ) {
        scope.launch {
            showQueuesSlot.value.child?.instance.let {
                if (it != null) {
                    it.bringToFront()
                    if (openQueueId != null) {
                        it.onQueueSelected(openQueueId)
                    }
                } else {
                    showQueues.activate(
                        QueuePageConfig(
                            selectedQueue = openQueueId
                        )
                    )
                }
            }
        }
    }

    override fun closeQueues() {
        showQueues.dismiss()
    }

    var showCreateQueueDialog = MutableStateFlow(false)
        private set

    override fun closeNewQueueDialog() {
        showCreateQueueDialog.update { false }
    }

    override fun openNewQueueDialog() {
        showCreateQueueDialog.update { true }
    }

    fun createNewQueue(name: String) {
        scope.launch {
            downloadSystem.addQueue(name)
        }
    }

    override fun openBatchDownloadPage() {
        scope.launch {

            batchDownloadSlot.value.child?.instance.let {
                if (it != null) {
                    it.bringToFront()
                } else {
                    batchDownload.activate(BatchDownloadConfig())
                }
            }
        }
    }

    override fun closeBatchDownload() {
        batchDownload.dismiss()
    }

    val enterNewURLWindow = SlotNavigation<DesktopEnterNewURLComponent.Config>()
    val enterNewURLWindowSlot = childSlot(
        enterNewURLWindow,
        serializer = null,
        key = "enterNewURLWindow",
        childFactory = { configuration: DesktopEnterNewURLComponent.Config, componentContext: ComponentContext ->
            DesktopEnterNewURLComponent(
                ctx = componentContext,
                config = configuration,
                downloaderInUiRegistry = downloaderInUiRegistry,
                onCloseRequest = {
                    closeEnterNewURLWindow()
                },
                onRequestFinished = { credentials ->
                    scope.launch {
                        openAddDownloadDialog(
                            links = listOf(
                                AddDownloadCredentialsInUiProps(
                                    credentials = credentials
                                )
                            ),
                        )
                    }
                }
            )
        }
    ).subscribeAsStateFlow()

    override fun openEnterNewURLWindow() {
        scope.launch {
            enterNewURLWindowSlot.value.child?.instance.let {
                if (it != null) {
                    it.bringToFront()
                } else {
                    enterNewURLWindow.activate(
                        DesktopEnterNewURLComponent.Config
                    )
                }
            }
        }
    }

    override fun closeEnterNewURLWindow() {
        scope.launch {
            enterNewURLWindow.dismiss()
        }
    }

    val dialogMessages: MutableStateFlow<List<MessageDialogModel>> = MutableStateFlow(emptyList())
    private fun newDialogMessage(msgDialogModel: MessageDialogModel) {
        dialogMessages.update {
            it
                .filter { item -> item.id != msgDialogModel.id }
                .plus(msgDialogModel)
        }
    }

    fun onDismissDialogMessage(msgDialogModel: MessageDialogModel) {
        dialogMessages.update {
            it.filter { item ->
                msgDialogModel.id != item.id
            }
        }
    }

    fun isReady(): Boolean {
        return listOf(
            IntegrationPortBroadcaster.isInitialized(),
        ).all { it }
    }

    val powerActionNavigation = SlotNavigation<PowerActionComponent.Config>()
    val openedPowerAction = childSlot(
        source = powerActionNavigation,
        key = "powerAction",
        serializer = null,
        childFactory = { config, ctx ->
            PowerActionComponent(
                ctx = ctx,
                powerActionConfig = config.powerActionConfig,
                powerActionDelay = config.powerActionDelay,
                powerActionReason = config.powerActionReason,
                close = ::dismissPowerAction,
                onBeforePowerAction = {
                    downloadSystem.stopAnything()
                },
            )
        }
    ).subscribeAsStateFlow()

    override fun initiatePowerAction(
        powerActionConfig: PowerActionConfig,
        reason: PowerActionComponent.PowerActionReason,
    ) {
        scope.launch {
            powerActionNavigation.activate(
                PowerActionComponent.Config(
                    powerActionConfig = powerActionConfig,
                    powerActionReason = reason,
                )
            )
        }
    }

    override fun dismissPowerAction() {
        scope.launch {
            powerActionNavigation.dismiss()
        }
    }

    val updater: UpdateComponent by lazy {
        UpdateComponent(
            ctx = childContext("updater"),
            notificationSender = this,
            updateManager = updaterManager,
            includePreReleasesProvider = { appSettings.receivePreReleaseUpdates.value },
        )
    }

    init {
        if (appSettings.autoCheckForUpdates.value) {
            scope.launch {
                delay(5000L)
                updater.requestCheckForUpdate(silent = true)
            }
        }
    }

    fun installLocalUpdate(packageFile: java.io.File) {
        val desktopApplier = updaterManager.updateApplier as? DesktopDirectLinkUpdateApplier ?: return
        scope.launch {
            runCatching {
                sendNotification(
                    tag = "Updater",
                    title = Res.string.update_updater.asStringSource(),
                    description = Res.string.update_local_install_started.asStringSource(),
                    type = NotificationType.Info,
                )
                desktopApplier.installLocalUpdateFile(packageFile)
            }.onFailure { err ->
                sendDialogNotification(
                    title = Res.string.update_error.asStringSource(),
                    description = (err.localizedMessage ?: err.toString()).asStringSource(),
                    type = MessageDialogType.Error,
                )
            }
        }
    }

    fun restartApp() {
        scope.launch {
            downloadSystem.stopAnything()
            val exePath = AppInfo.mainExeFile
            if (exePath != null) {
                SingleInstanceManager.get().release()
                DetachedLauncher.launch(java.io.File(exePath))
                exitProcess(0)
            } else {
                sendDialogNotification(
                    title = Res.string.migration_window_title.asStringSource(),
                    description = Res.string.migration_restart_required_ide.asStringSource(),
                    type = MessageDialogType.Info,
                )
            }
        }
    }

    private val abdmMigration = SlotNavigation<AbdmMigrationComponent.Config>()
    val abdmMigrationSlot = childSlot(
        source = abdmMigration,
        serializer = null,
        key = "abdmMigration",
        childFactory = { _: AbdmMigrationComponent.Config, componentContext: ComponentContext ->
            AbdmMigrationComponent(
                ctx = componentContext,
                currentKmdmDataDir = AppInfo.dataDir,
                currentKmdmPort = appSettings.apiPort.value,
                canAutoRestart = AppInfo.mainExeFile != null,
                onRequestRestart = ::restartApp,
                onCloseRequested = ::closeAbdmMigration,
            )
        }
    ).subscribeAsStateFlow()

    fun openAbdmMigration() {
        scope.launch {
            val existing = abdmMigrationSlot.value.child?.instance
            if (existing != null) {
                existing.bringToFront()
            } else {
                abdmMigration.activate(AbdmMigrationComponent.Config)
            }
        }
    }

    fun closeAbdmMigration() {
        scope.launch {
            abdmMigration.dismiss()
        }
    }


    private val perHostSettings = SlotNavigation<DesktopPerHostSettingsComponent.Config>()
    val perHostSettingsSlot = childSlot(
        perHostSettings,
        serializer = null,
        key = "perHostSettings",
        childFactory = { cfg: DesktopPerHostSettingsComponent.Config, componentContext: ComponentContext ->
            DesktopPerHostSettingsComponent(
                ctx = componentContext,
                closeRequested = this::closePerHostSettings,
                appScope = applicationScope,
                perHostSettingsManager = perHostSettingsManager,
                appRepository = appRepository,
            ).apply {
                cfg.openedHost?.let(this::onHostSelected)
            }
        }
    ).subscribeAsStateFlow()

    override fun openPerHostSettings(
        openedHost: String?
    ) {
        scope.launch {
            perHostSettingsSlot.value.child?.instance.let { component ->
                if (component != null) {
                    component.bringToFront()
                    openedHost?.let {
                        component.onHostSelected(it)
                    }
                } else {
                    perHostSettings.activate(DesktopPerHostSettingsComponent.Config(openedHost))
                }
            }
        }
    }

    override fun closePerHostSettings() {
        perHostSettings.dismiss { }
    }


    val showAboutPage = MutableStateFlow(false)
    val showOpenSourceLibraries = MutableStateFlow(false)
    val showTranslators = MutableStateFlow(false)
    val theme = appRepository.theme
    val uiScale = appRepository.uiScale
}

interface DesktopDownloadDialogManager : DownloadDialogManager {
    val openedDownloadDialogs: StateFlow<List<DesktopSingleDownloadComponent>>
    fun closeDownloadDialog(ids: List<Long>)
}

interface DesktopAddDownloadDialogManager : AddDownloadDialogManager {
    val openedAddDownloadDialogs: StateFlow<List<AddDownloadComponent>>
    fun closeAddDownloadDialog(dialogId: String)
}

interface PowerActionManager {
    fun initiatePowerAction(
        powerActionConfig: PowerActionConfig,
        reason: PowerActionComponent.PowerActionReason,
    )

    fun dismissPowerAction()
}

enum class DownloadToastKind {
    Started,
    Completed,
    DuplicatePrompt,
    ForbiddenPrompt,
}

data class SilentDownloadToastItem(
    val toastId: String = java.util.UUID.randomUUID().toString(),
    val downloadId: Long,
    val fileName: String,
    val downloadUrl: String,
    val downloadPage: String? = null,
    val siteHost: String? = null,
    val saveFolder: String? = null,
    val kind: DownloadToastKind = DownloadToastKind.Started,
    val createdAtMs: Long = System.currentTimeMillis(),
    val duplicateDialogId: String? = null,
) {
    val isPersistent: Boolean
        get() = kind == DownloadToastKind.DuplicatePrompt || kind == DownloadToastKind.ForbiddenPrompt
}

