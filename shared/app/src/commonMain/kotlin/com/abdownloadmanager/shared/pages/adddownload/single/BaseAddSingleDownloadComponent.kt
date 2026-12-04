package com.abdownloadmanager.shared.pages.adddownload.single

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.abdownloadmanager.shared.downloaderinui.DownloaderInUi
import com.abdownloadmanager.shared.downloaderinui.add.CanAddResult
import com.abdownloadmanager.shared.pagemanager.DownloadErrorDialogManager
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadComponent
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import com.abdownloadmanager.shared.pages.adddownload.FolderChangeResult
import com.abdownloadmanager.shared.pages.adddownload.ImportOptions
import com.abdownloadmanager.shared.pages.adddownload.SilentImportOptions
import com.abdownloadmanager.shared.repository.BaseAppRepository
import com.abdownloadmanager.shared.storage.appsettings.BaseAppSettingsStorage
import com.abdownloadmanager.shared.storage.ILastSavedLocationsStorage
import com.abdownloadmanager.shared.storage.ISelectQueueStorage
import com.abdownloadmanager.shared.util.DownloadItemOpener
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.FileIconProvider
import com.abdownloadmanager.shared.util.FilenameFixer
import com.abdownloadmanager.shared.util.category.Category
import com.abdownloadmanager.shared.util.category.CategoryItem
import com.abdownloadmanager.shared.util.category.CategoryManager
import com.abdownloadmanager.shared.util.mvi.ContainsEffects
import com.abdownloadmanager.shared.util.mvi.supportEffects
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsManager
import com.abdownloadmanager.shared.util.perhostsettings.getSettingsForURL
import com.arkivanov.decompose.ComponentContext
import com.arkivanov.essenty.lifecycle.doOnDestroy
import ir.amirab.downloader.NewDownloadItemProps
import ir.amirab.downloader.downloaditem.DownloadJobExtraConfig
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.downloader.queue.QueueManager
import ir.amirab.downloader.utils.DuplicateFilterByPath
import ir.amirab.downloader.utils.OnDuplicateStrategy
import ir.amirab.downloader.utils.orDefault
import ir.amirab.util.FileNameValidator
import ir.amirab.util.HttpUrlUtils
import ir.amirab.util.compose.StringSource
import ir.amirab.util.flow.combineStateFlows
import ir.amirab.util.flow.mapStateFlow
import ir.amirab.util.flow.onEachLatest
import ir.amirab.util.toSingleLine
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.selects.select
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * 静默/提示模式下检测到存在同名文件或同路径下载任务时，用户的交互决策。
 */
enum class DuplicateDownloadAction {
    Overwrite,
    Skip,
    AddNumbered,
}

/**
 * 初始分类与默认保存目录的同步解析结果，用于消除构造 [BaseAddSingleDownloadComponent]
 * 时的分类目录异步切换竞态。
 */
data class InitialCategoryResolution(
    val selectedCategory: Category?,
    val useCategory: Boolean,
    val folder: String,
)

fun resolveInitialCategoryAndFolder(
    categoryManager: CategoryManager,
    defaultSaveLocation: String,
    useCategoryByDefault: Boolean,
    initialName: String,
    initialLink: String,
): InitialCategoryResolution {
    val matchedCategory = categoryManager.getCategoryOf(
        CategoryItem(
            fileName = initialName,
            url = initialLink,
        )
    )
    val selectedCategory = matchedCategory ?: categoryManager.getCategories().firstOrNull()
    val useCategory = useCategoryByDefault && matchedCategory != null
    val folder = if (useCategory) {
        matchedCategory?.getDownloadPath()?.takeIf { it.isNotBlank() } ?: defaultSaveLocation
    } else {
        defaultSaveLocation
    }
    return InitialCategoryResolution(
        selectedCategory = selectedCategory,
        useCategory = useCategory,
        folder = folder,
    )
}

abstract class BaseAddSingleDownloadComponent(
    ctx: ComponentContext,
    val onRequestClose: () -> Unit,
    val onRequestDownload: OnRequestDownloadSingleItem,
    private val onRequestAddToQueue: OnRequestAddSingleItem,
    val openExistingDownload: (Long) -> Unit,
    val updateExistingDownloadCredentials: (Long, IDownloadCredentials, DownloadJobExtraConfig?) -> Unit,
    protected val downloadItemOpener: DownloadItemOpener,
    protected val downloadErrorDialogManager: DownloadErrorDialogManager,
    protected val lastSavedLocationsStorage: ILastSavedLocationsStorage,
    protected val appScope: CoroutineScope,
    protected val appSettings: BaseAppSettingsStorage,
    appRepository: BaseAppRepository,
    protected val perHostSettingsManager: PerHostSettingsManager,
    categoryManager: CategoryManager,
    val downloadSystem: DownloadSystem,
    val iconProvider: FileIconProvider,
    selectQueueStorage: ISelectQueueStorage,
    queueManager: QueueManager,
    importOptions: ImportOptions,
    id: String,
    downloaderInUi: DownloaderInUi<IDownloadCredentials, *, *, *, *, *, *, *, *, *>,
    initialCredentials: AddDownloadCredentialsInUiProps,
    private val onSilentDuplicateDetected: ((fileName: String, downloadUrl: String, saveFolder: String, onDecision: (DuplicateDownloadAction) -> Unit) -> Unit)? = null,
    private val onSilentDuplicateDisposed: (() -> Unit)? = null,
) : AddDownloadComponent(
    ctx = ctx,
    id = id,
    lastSavedLocationsStorage = lastSavedLocationsStorage,
    queueManager = queueManager,
    selectQueueStorage = selectQueueStorage,
    appRepository = appRepository,
    categoryManager = categoryManager,
),
    ContainsEffects<BaseAddSingleDownloadComponent.Effects> by supportEffects() {
    private val _shouldShowWindow = MutableStateFlow(importOptions.silentImport == null)
    override val shouldShowWindow: StateFlow<Boolean> = _shouldShowWindow.asStateFlow()
    private val resolvedInitialName = initialCredentials.extraConfig.getAndFixSuggestedName()
        ?.takeIf { FileNameValidator.isValidFileName(it) }
        ?: HttpUrlUtils.extractNameFromLink(initialCredentials.credentials.link)
            ?.let(FilenameFixer::fix)
            ?.takeIf { FileNameValidator.isValidFileName(it) }
        ?: if (initialCredentials.credentials.link.isNotBlank()) "download" else ""
    // 构造输入检查器前同步解析初始分类与保存目录，彻底消除分类异步切换导致首检落在根目录的竞态
    private val initialCategoryResolution = resolveInitialCategoryAndFolder(
        categoryManager = categoryManager,
        defaultSaveLocation = appRepository.saveLocation.value,
        useCategoryByDefault = appSettings.useCategoryByDefault.value,
        initialName = resolvedInitialName,
        initialLink = initialCredentials.credentials.link,
    )
    val downloadInputsComponent = downloaderInUi.createNewDownloadInputs(
        initialFolder = initialCategoryResolution.folder,
        initialName = resolvedInitialName,
        downloadSystem = downloadSystem,
        scope = scope,
        initialCredentials = initialCredentials.credentials,
    )
    val downloadChecker = downloadInputsComponent.newDownloadUiChecker

    val categories = categoryManager.categoriesFlow
    private val _selectedCategory: MutableStateFlow<Category?> = MutableStateFlow(initialCategoryResolution.selectedCategory)
    val selectedCategory = _selectedCategory.asStateFlow()

    private val _useCategory = MutableStateFlow(initialCategoryResolution.useCategory)
    val useCategory = _useCategory.asStateFlow()
    fun setUseCategory(useCategory: Boolean) {
        _useCategory.update { useCategory }
        if (useCategory) {
            val usedCategoryFolder = useCategoryFolder(_useCategory.value)
            if (!usedCategoryFolder) {
                useDefaultFolder()
            }
        } else {
            useDefaultFolder()
        }
    }

    fun openDownloadErrorDialog() {
        downloadChecker.lastErrorReason.value
            ?.let { reason ->
                downloadErrorDialogManager.openDownloadErrorDialog(
                    downloadItem.value,
                    reason,
                )
            }
    }

    private var userManuallyChangedFolder = false

    private fun setFolderInternal(folder: String) {
        downloadChecker.folder.update { folder }
    }

    private fun useCategoryFolder(
        useCategory: Boolean,
    ): Boolean {
        val category = selectedCategory.value
        if (useCategory && category != null) {
            category.getDownloadPath()?.let {
                setFolderInternal(it)
                return true
            }
        }
        return false
    }

    private fun useDefaultFolder() {
        setFolderInternal(appRepository.saveLocation.value)
    }


    fun setSelectedCategory(category: Category) {
        _selectedCategory.update { category }
        val useCategory = useCategory.value
        if (useCategory) {
            val used = useCategoryFolder(useCategory)
            if (!used) {
                useDefaultFolder()
            }
        }
    }


    //inputs
    val credentials = downloadChecker.credentials.asStateFlow()
    val name = downloadChecker.name.asStateFlow()
    val folder = downloadChecker.folder.asStateFlow()
    val onDuplicateStrategy: MutableStateFlow<OnDuplicateStrategy?> = MutableStateFlow(null)

    override val isFolderChangedResult: StateFlow<FolderChangeResult> = combine(
        folder,
        useCategory,
        selectedCategory,
        categories,
        appRepository.saveLocation,
    ) { newSelectedFolder, useCategory, selectedCat, allCategories, defaultLocation ->
        val category = if (useCategory) {
            selectedCat?.let { cat -> allCategories.find { it.id == cat.id } ?: cat }
        } else null
        val categoryOrDefaultFolder = category?.getDownloadPath() ?: defaultLocation
        FolderChangeResult.of(
            category = category,
            userSelectedFolder = newSelectedFolder,
            currentFolder = categoryOrDefaultFolder,
        )
    }.stateIn(scope, SharingStarted.Eagerly, FolderChangeResult.default())

    fun setCredentials(downloadCredentials: IDownloadCredentials) {
        downloadChecker.credentials.update { downloadCredentials }
    }

    fun setFolder(folder: String) {
        userManuallyChangedFolder = true
        setFolderInternal(folder)
    }

    fun setName(name: String) {
        val refinedName = name
            .toSingleLine()
        downloadChecker.name.update { refinedName }
    }

    fun setOnDuplicateStrategy(onDuplicateStrategy: OnDuplicateStrategy) {
        this.onDuplicateStrategy.update { onDuplicateStrategy }
    }

    fun getLengthString(): StringSource {
        return downloadInputsComponent.getLengthString()
    }

    init {
        credentials
            .map { it.link }
            .distinctUntilChanged()
            .debounce(250.milliseconds)
            .onEachLatest { link ->
                perHostSettingsManager
                    .getSettingsForURL(link)
                    ?.let(downloadInputsComponent::applyHostSettingsToExtraConfig)
            }
            .flowOn(Dispatchers.IO)
            .launchIn(scope)
        merge(
            credentials.mapStateFlow { it.link },
            name,
            folder,
        )
            .onEachLatest { onDuplicateStrategy.update { null } }
            .launchIn(scope)
        combine(
            name,
            credentials.map { it.link },
        ) { name, link ->
            val category = categoryManager.getCategoryOf(
                CategoryItem(
                    fileName = name,
                    url = link,
                )
            )
            val globalUseCategoryByDefault = appSettings.useCategoryByDefault.value
            val suggestedUseCategory: Boolean
            if (category == null) {
                suggestedUseCategory = false
            } else {
                setSelectedCategory(category)
                suggestedUseCategory = true
            }
            if (globalUseCategoryByDefault && !userManuallyChangedFolder) {
                setUseCategory(suggestedUseCategory)
            }
        }.launchIn(scope)
    }


    val canAddResult = downloadChecker.canAddToDownloadResult.asStateFlow()
    private val canAdd = downloadChecker.canAdd
    private val isDuplicate = downloadChecker.isDuplicate

    val isLinkLoading = downloadChecker.gettingResponseInfo
    val checkResponseResult = downloadChecker.responseResult
    val lastError = downloadChecker.lastErrorReason

    private val blockAddWhenLoading = appSettings.blockAddWhenLoading
    private val isSilentImport = importOptions.silentImport != null

    val canAddToDownloads = combineStateFlows(
        canAdd,
        isDuplicate,
        onDuplicateStrategy,
        isLinkLoading,
        blockAddWhenLoading,
        credentials,
        name,
    ) { canAdd, isDuplicate, onDuplicateStrategy, isLinkLoading, blockAddWhenLoading, currentCredentials, currentName ->
        evaluateCanAddToDownloads(
            canAdd = canAdd,
            isDuplicate = isDuplicate,
            onDuplicateStrategy = onDuplicateStrategy,
            isLinkLoading = isLinkLoading,
            blockAddWhenLoading = blockAddWhenLoading,
            isSilentImport = isSilentImport,
            hasValidLink = HttpUrlUtils.isValidUrl(currentCredentials.link),
            hasValidFileName = FileNameValidator.isValidFileName(currentName),
        )
    }

    val downloadItem = downloadInputsComponent.downloadItem
    val downloadJobConfig = downloadInputsComponent.downloadJobConfig


    var showMoreSettings by mutableStateOf(false)


    val configurables = downloadInputsComponent.configurableList

    val queues = queueManager.queues
        .stateIn(
            scope,
            SharingStarted.WhileSubscribed(),
            emptyList()
        )

    fun refresh() {
        downloadChecker.refresh()
    }

    fun onRequestDownload() {
        val downloadItem = this@BaseAddSingleDownloadComponent.downloadItem.value
        val downloadJobExtraConfig = downloadJobConfig.value
        consumeDialog {
            saveLocationIfNecessary(downloadItem.folder)
            onRequestDownload(
                item = NewDownloadItemProps(
                    downloadItem = downloadItem,
                    extraConfig = downloadJobExtraConfig,
                    onDuplicateStrategy = onDuplicateStrategy.value.orDefault(),
                    context = EmptyContext
                ),
                categoryId = getCategoryIfUseCategoryIsOn()?.id
            )
            onRequestClose()
        }
    }

    private fun getCategoryIfUseCategoryIsOn(): Category? {
        return if (useCategory.value)
            selectedCategory.value
        else
            null
    }

    private fun saveLocationIfNecessary(folder: String) {
        val category = getCategoryIfUseCategoryIsOn()
        if (rememberFolderAsDefault.value && isFolderChangedResult.value.isChanged) {
            persistFolder(folder, category)
        } else {
            val shouldAdd = if (category == null) {
                // always add if user don't use category
                true
            } else {
                // only add if category path is not the same as provided path
                category.getDownloadPath() != folder
            }
            if (shouldAdd) {
                addToLastUsedLocations(folder)
            }
        }
    }


    override fun onRequestAddToQueue(
        queueId: Long?,
        startQueue: Boolean,
    ) {
        val downloadItem = downloadItem.value
        val downloadJobConfig = downloadJobConfig.value
        consumeDialog {
            saveLocationIfNecessary(downloadItem.folder)
            onRequestAddToQueue(
                item = NewDownloadItemProps(
                    downloadItem = downloadItem,
                    extraConfig = downloadJobConfig,
                    onDuplicateStrategy = onDuplicateStrategy.value.orDefault(),
                    context = EmptyContext,
                ),
                queueId = queueId,
                categoryId = getCategoryIfUseCategoryIsOn()?.id,
            ).invokeOnCompletion {
                if (queueId != null && startQueue) {
                    GlobalScope.launch {
                        downloadSystem.startQueue(queueId)
                    }
                }
            }
            onRequestClose()
        }
    }

    fun openDownloadFileForCurrentLink() {
        (canAddResult.value as? CanAddResult.DownloadAlreadyExists)
            ?.itemId
            ?.let {
                openExistingDownload(it)
                onRequestClose()
            }
    }

    fun updateDownloadCredentialsOfOriginalDownload() {
        (canAddResult.value as? CanAddResult.DownloadAlreadyExists)
            ?.itemId
            ?.let {
                updateExistingDownloadCredentials(it, downloadItem.value, downloadJobConfig.value)
                onRequestClose()
            }
    }

    var showSolutionsOnDuplicateDownloadUi by mutableStateOf(false)

    val shouldShowOpenFile = combine(
        onDuplicateStrategy, canAddResult,
    ) { onDuplicateStrategy, result ->
        if (result is CanAddResult.DownloadAlreadyExists && onDuplicateStrategy == null) {
            val item = downloadSystem.getDownloadItemById(result.itemId) ?: return@combine false
            if (item.status != DownloadStatus.Completed) {
                return@combine false
            }
            downloadSystem.getDownloadFile(item).exists()
        } else false
    }.stateIn(scope, SharingStarted.WhileSubscribed(), false)

    fun openExistingFile(
        useAppChooser: Boolean = false
    ) {
        val itemId = (canAddResult.value as? CanAddResult.DownloadAlreadyExists)?.itemId ?: return
        consumeDialog {
            appScope.launch {
                if (useAppChooser) {
                    downloadItemOpener.openDownloadItemWith(itemId)
                } else {
                    downloadItemOpener.openDownloadItem(itemId)
                }
            }
            onRequestClose()
        }
    }

    fun addNewCategory() {
        onRequestAddCategory()
    }

    private val _awaitingSilentDuplicateDecision = MutableStateFlow(false)
    val awaitingSilentDuplicateDecision: StateFlow<Boolean> = _awaitingSilentDuplicateDecision.asStateFlow()
    private val silentDuplicateDecisionConsumed = AtomicBoolean(false)
    private var silentDuplicateDecisionDispatcher: ((DuplicateDownloadAction) -> Unit)? = null

    init {
        lifecycle.doOnDestroy {
            if (_awaitingSilentDuplicateDecision.compareAndSet(true, false)) {
                silentDuplicateDecisionConsumed.set(true)
                onSilentDuplicateDisposed?.invoke()
            }
        }
        importOptions.silentImport?.let {
            handleSilentImport(it)
        }
    }

    /**
     * 同链接在等待重名决策期间再次触发时，重新提醒用户而不是拉起主窗口。
     */
    fun repromptSilentDuplicateIfWaiting(): Boolean {
        if (!_awaitingSilentDuplicateDecision.value || silentDuplicateDecisionConsumed.get()) {
            return false
        }
        val promptHandler = onSilentDuplicateDetected ?: return false
        val dispatcher = silentDuplicateDecisionDispatcher ?: return false
        promptHandler(name.value, credentials.value.link, folder.value, dispatcher)
        return true
    }

    /**
     * 静默执行真正开始下载前的终极同步核验兜底：
     * 同步刷新一次可能刚因响应头文件名变化而命中的分类目录，并同时检查下载列表与磁盘同名文件。
     */
    private suspend fun hasDuplicateAtCurrentDestination(): Boolean {
        if (onDuplicateStrategy.value != null) return false
        val currentName = name.value
        if (currentName.isBlank()) return false
        if (appSettings.useCategoryByDefault.value && !userManuallyChangedFolder) {
            val resolved = resolveInitialCategoryAndFolder(
                categoryManager = categoryManager,
                defaultSaveLocation = appRepository.saveLocation.value,
                useCategoryByDefault = true,
                initialName = currentName,
                initialLink = credentials.value.link,
            )
            if (selectedCategory.value != resolved.selectedCategory) {
                _selectedCategory.update { resolved.selectedCategory }
            }
            if (useCategory.value != resolved.useCategory) {
                _useCategory.update { resolved.useCategory }
            }
            if (folder.value != resolved.folder) {
                setFolderInternal(resolved.folder)
            }
        }
        val currentFolder = folder.value
        if (currentFolder.isBlank()) return false
        val targetFile = File(currentFolder, currentName)
        val duplicateFilter = DuplicateFilterByPath(targetFile)
        val existingItems = downloadSystem.getDownloadItemsBy(duplicateFilter::isDuplicate)
        if (existingItems.isNotEmpty()) {
            return true
        }
        return targetFile.exists() && targetFile.isFile
    }

    private fun executeSilentImportAction(silentImport: SilentImportOptions) {
        if (silentImport.silentDownload) {
            onRequestDownload()
        } else {
            selectQueueComponent.fastConfirm()
        }
    }

    private enum class SilentImportWaitOutcome {
        AutoAdded,
        DuplicateExists,
        NeedUserDialog,
    }

    fun handleSilentImport(silentImport: SilentImportOptions) {
        scope.launch {
            try {
                withTimeout(2.seconds) {
                    // ensure all values are set!
                    credentials.map { it.link }.first { it.isNotEmpty() }
                    folder.first { it.isNotEmpty() }
                    name.first { it.isNotEmpty() }
                }
            } catch (_: Exception) {
                onRequestClose()
                return@launch
            }
            val autoAddDeferred = async {
                try {
                    // although we don't need timeout, but I add this timeout here maybe there is a bug
                    // and I don't want this coroutine to be halted infinitely
                    withTimeout(10.seconds) {
                        canAddToDownloads.first { it }
                        if (hasDuplicateAtCurrentDestination()) {
                            return@withTimeout SilentImportWaitOutcome.DuplicateExists
                        }
                        executeSilentImportAction(silentImport)
                        SilentImportWaitOutcome.AutoAdded
                    }
                } catch (_: Exception) {
                    SilentImportWaitOutcome.NeedUserDialog
                }
            }

            val errorDuringWait = async {
                val channel = canAddResult.produceIn(this)
                try {
                    val startTime = System.currentTimeMillis()
                    for (i in channel) {
                        when (i) {
                            is CanAddResult.DownloadAlreadyExists,
                            CanAddResult.FileAlreadyExistsOnDisk -> {
                                return@async SilentImportWaitOutcome.DuplicateExists
                            }

                            CanAddResult.CantWriteInThisFolder -> {
                                return@async SilentImportWaitOutcome.NeedUserDialog
                            }

                            CanAddResult.InvalidUrl,
                            CanAddResult.InvalidFileName -> {
                                // we may get invalid filename/invalid url at the beginning! because the name is empty
                                if (System.currentTimeMillis() - startTime >= 1000) {
                                    return@async SilentImportWaitOutcome.NeedUserDialog
                                }
                            }

                            CanAddResult.CanAdd -> {
                                // we must not break here because it cancels [autoAddDeferred]
                                // instead we wait for [autoAddDeferred] to be finished and we will be cancelled automatically after select is done!
                            }

                            null -> {}
                        }
                    }
                    return@async SilentImportWaitOutcome.NeedUserDialog
                } finally {
                    channel.cancel()
                }
            }
            val outcome = try {
                select {
                    autoAddDeferred.onAwait { result ->
                        result
                    }
                    errorDuringWait.onAwait { result ->
                        result
                    }
                }
            } catch (_: Exception) {
                SilentImportWaitOutcome.NeedUserDialog
            } finally {
                runCatching {
                    autoAddDeferred.cancelAndJoin()
                    errorDuringWait.cancelAndJoin()
                }
            }
            when (outcome) {
                SilentImportWaitOutcome.AutoAdded -> {
                    // 已静默入队或开始下载，无需额外界面
                }

                SilentImportWaitOutcome.DuplicateExists -> {
                    val duplicateHandler = onSilentDuplicateDetected
                    if (duplicateHandler == null) {
                        _shouldShowWindow.value = true
                    } else {
                        _awaitingSilentDuplicateDecision.value = true
                        val dispatcher: (DuplicateDownloadAction) -> Unit = { action ->
                            if (silentDuplicateDecisionConsumed.compareAndSet(false, true)) {
                                _awaitingSilentDuplicateDecision.value = false
                                scope.launch {
                                    when (action) {
                                        DuplicateDownloadAction.Overwrite -> {
                                            setOnDuplicateStrategy(OnDuplicateStrategy.OverrideDownload)
                                            executeSilentImportAction(silentImport)
                                        }

                                        DuplicateDownloadAction.AddNumbered -> {
                                            setOnDuplicateStrategy(OnDuplicateStrategy.AddNumbered)
                                            executeSilentImportAction(silentImport)
                                        }

                                        DuplicateDownloadAction.Skip -> {
                                            onRequestClose()
                                        }
                                    }
                                }
                            }
                        }
                        silentDuplicateDecisionDispatcher = dispatcher
                        duplicateHandler.invoke(name.value, credentials.value.link, folder.value, dispatcher)
                    }
                }

                SilentImportWaitOutcome.NeedUserDialog -> {
                    // needs adjustments by user!
                    _shouldShowWindow.value = true
                }
            }
        }
    }

    sealed interface Effects {
        sealed interface Common : Effects {
            data class SuggestUrl(val link: String) : Common
        }

        interface Platform : Effects
    }
}

/**
 * 计算当前是否允许提交新建下载任务：
 * - 静默导入且已具备合法直链与有效文件名时，无视用户历史配置中的 `blockAddWhenLoading`，
 *   避免在建任务/启下载前同步阻塞等待外网探针；
 * - 交互式手动添加弹窗仍完整遵守 `blockAddWhenLoading` 语义。
 */
fun evaluateCanAddToDownloads(
    canAdd: Boolean,
    isDuplicate: Boolean,
    onDuplicateStrategy: OnDuplicateStrategy?,
    isLinkLoading: Boolean,
    blockAddWhenLoading: Boolean,
    isSilentImport: Boolean,
    hasValidLink: Boolean,
    hasValidFileName: Boolean,
): Boolean {
    val shouldBlockWhileLoading = isLinkLoading &&
        blockAddWhenLoading &&
        !(isSilentImport && hasValidLink && hasValidFileName)
    if (shouldBlockWhileLoading) {
        return false
    }
    return canAdd || (isDuplicate && onDuplicateStrategy != null)
}

fun interface OnRequestAddSingleItem {
    operator fun invoke(
        item: NewDownloadItemProps,
        queueId: Long?,
        categoryId: Long?,
    ): Deferred<Long>
}

fun interface OnRequestDownloadSingleItem {
    operator fun invoke(
        item: NewDownloadItemProps,
        categoryId: Long?,
    )
}
