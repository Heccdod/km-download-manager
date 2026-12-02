package com.abdownloadmanager.desktop.pages.settings

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.UpdateCheckStatus
import com.abdownloadmanager.desktop.pages.appearance.DesktopAppearanceManager
import com.abdownloadmanager.desktop.pages.appearance.ThemeEditorUiState
import com.abdownloadmanager.desktop.pages.settings.SettingSection.*
import com.abdownloadmanager.desktop.repository.AppRepository
import com.abdownloadmanager.desktop.storage.AppSettingsStorage
import com.abdownloadmanager.desktop.storage.PageStatesStorage
import com.abdownloadmanager.desktop.utils.AppInfo
import com.abdownloadmanager.desktop.utils.renderapi.CustomRenderApi
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.pagemanager.PerHostSettingsPageManager
import com.abdownloadmanager.shared.pages.updater.UpdateComponent
import com.abdownloadmanager.shared.settings.BaseSettingsComponent
import com.abdownloadmanager.shared.settings.CommonSettings
import com.abdownloadmanager.shared.storage.impl.DNSStorage
import com.abdownloadmanager.shared.ui.configurable.ConfigurableGroup
import com.abdownloadmanager.shared.ui.theme.ThemeInfo
import com.abdownloadmanager.shared.ui.theme.ThemeManager
import com.abdownloadmanager.shared.util.DownloadFolderMigrationOptions
import com.abdownloadmanager.shared.util.DownloadFolderMigrationPreview
import com.abdownloadmanager.shared.util.DownloadFolderMigrationProgress
import com.abdownloadmanager.shared.util.DownloadFolderMigrationResult
import com.abdownloadmanager.shared.util.DownloadFolderMigrationService
import com.abdownloadmanager.shared.util.category.CategoryManager
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsManager
import com.abdownloadmanager.shared.util.proxy.ProxyManager
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.arkivanov.decompose.ComponentContext
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.localizationmanager.LanguageManager
import ir.amirab.util.flow.mapStateFlow
import ir.amirab.util.flow.mapTwoWayStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

sealed class SettingSection(
    val icon: IconSource,
    val name: StringSource,
) {
    data object Appearance :
        SettingSection(MyIcons.appearance, Res.string.appearance.asStringSource())

    data object Network : SettingSection(MyIcons.network, Res.string.network.asStringSource())
    data object DownloadEngine :
        SettingSection(MyIcons.downloadEngine, Res.string.settings_section_download.asStringSource())

    data object SiteManager :
        SettingSection(MyIcons.lock, Res.string.site_manager.asStringSource())

    data object BrowserIntegration :
        SettingSection(MyIcons.earth, Res.string.browser_integration.asStringSource())

    data object UpdatesAndMigration :
        SettingSection(MyIcons.refresh, Res.string.settings_updates_and_migration.asStringSource())
}

interface SettingSectionGetter {
    operator fun get(key: SettingSection): List<ConfigurableGroup>
}

class DesktopSettingsComponent(
    ctx: ComponentContext,
    val perHostSettingsPageManager: PerHostSettingsPageManager,
    private val updateComponent: UpdateComponent? = null,
    private val onRequestOpenAbdmMigration: () -> Unit = {},
    private val onRequestInstallLocalUpdate: (File) -> Unit = {},
) : BaseSettingsComponent(ctx),
    KoinComponent {
    private val appSettings by inject<AppSettingsStorage>()
    private val pageStorage by inject<PageStatesStorage>()
    private val appRepository by inject<AppRepository>()
    private val proxyManager by inject<ProxyManager>()
    private val dNSStorage by inject<DNSStorage>()
    val themeManager by inject<ThemeManager>()
    val appearanceManager by inject<DesktopAppearanceManager>()
    private val languageManager by inject<LanguageManager>()
    private val fontManager by inject<FontManager>()
    private val customRenderApi by inject<CustomRenderApi>()
    private val folderMigrationService by inject<DownloadFolderMigrationService>()
    private val categoryManager by inject<CategoryManager>()
    val perHostSettingsManager by inject<PerHostSettingsManager>()

    private val _folderDraftResetSignal = MutableStateFlow(0)
    val folderDraftResetSignal = _folderDraftResetSignal.asStateFlow()

    private val _folderMigrationState = MutableStateFlow<DownloadFolderMigrationUiState?>(null)
    val folderMigrationState = _folderMigrationState.asStateFlow()

    private val _themeEditorState = MutableStateFlow<ThemeEditorUiState?>(null)
    val themeEditorState = _themeEditorState.asStateFlow()

    private val _showBackgroundCustomizeDialog = MutableStateFlow(false)
    val showBackgroundCustomizeDialog = _showBackgroundCustomizeDialog.asStateFlow()

    private val _showToolbarCustomizeDialog = MutableStateFlow(false)
    val showToolbarCustomizeDialog = _showToolbarCustomizeDialog.asStateFlow()

    fun openEditTheme(themeInfo: ThemeInfo) {
        val colors = themeManager.getThemeById(themeInfo.id) ?: return
        _themeEditorState.value = ThemeEditorUiState(isCreating = false, sourceTheme = colors)
    }

    fun openCreateCustomTheme() {
        _themeEditorState.value = ThemeEditorUiState(
            isCreating = true,
            sourceTheme = themeManager.currentThemeColor.value,
        )
    }

    fun closeThemeEditor() {
        _themeEditorState.value = null
    }

    fun openBackgroundCustomizeDialog() {
        _showBackgroundCustomizeDialog.value = true
    }

    fun closeBackgroundCustomizeDialog() {
        _showBackgroundCustomizeDialog.value = false
    }

    fun openToolbarCustomizeDialog() {
        _showToolbarCustomizeDialog.value = true
    }

    fun closeToolbarCustomizeDialog() {
        _showToolbarCustomizeDialog.value = false
    }

    private val allConfigs = object : SettingSectionGetter {
        override operator fun get(key: SettingSection): List<ConfigurableGroup> {
            return when (key) {
                Appearance -> listOf(
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_theme.asStringSource()),
                        mainConfigurable = CommonSettings.themeConfig(
                            themeManager = themeManager,
                            scope = scope,
                            onEditTheme = ::openEditTheme,
                            onCreateCustomTheme = ::openCreateCustomTheme,
                        ),
                        nestedVisible = themeManager.currentThemeInfo.mapStateFlow {
                            it.id == ThemeManager.systemThemeInfo.id
                        },
                        nestedConfigurable = listOfNotNull(
                            CommonSettings.defaultDarkThemeConfig(
                                themeManager = themeManager,
                                scope = scope,
                                onEditTheme = ::openEditTheme,
                                onCreateCustomTheme = ::openCreateCustomTheme,
                            ),
                            CommonSettings.defaultLightThemeConfig(
                                themeManager = themeManager,
                                scope = scope,
                                onEditTheme = ::openEditTheme,
                                onCreateCustomTheme = ::openCreateCustomTheme,
                            ),
                        )
                    ),
                    ConfigurableGroup(
                        nestedConfigurable = listOf(
                            DesktopSettings.actionItem(
                                title = Res.string.settings_background_custom.asStringSource(),
                                description = Res.string.settings_background_custom_description.asStringSource(),
                                buttonText = Res.string.settings_customize_button.asStringSource(),
                                onClick = ::openBackgroundCustomizeDialog,
                            ),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_language_and_font.asStringSource()),
                        nestedConfigurable = listOf(
                            CommonSettings.languageConfig(languageManager, scope),
                            DesktopSettings.fontConfig(fontManager, scope),
                            CommonSettings.uiScaleConfig(appSettings),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_interface_and_toolbar.asStringSource()),
                        nestedConfigurable = listOfNotNull(
                            DesktopSettings.toolbarColoredIcons(appSettings),
                            DesktopSettings.actionItem(
                                title = Res.string.settings_toolbar_custom.asStringSource(),
                                description = Res.string.settings_toolbar_custom_description.asStringSource(),
                                buttonText = Res.string.settings_customize_button.asStringSource(),
                                onClick = ::openToolbarCustomizeDialog,
                            ),
                            DesktopSettings.useNativeMenuBarConfig(appSettings),
                            DesktopSettings.mergeTopBarWithTitleBarConfig(appSettings),
                            CommonSettings.showIconLabels(appSettings),
                            CommonSettings.useRelativeDateTime(appSettings),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_system_and_tray.asStringSource()),
                        nestedConfigurable = listOf(
                            CommonSettings.autoStartConfig(appSettings),
                            DesktopSettings.useSystemTray(appSettings),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_sound.asStringSource()),
                        mainConfigurable = CommonSettings.playSoundNotification(appSettings),
                        nestedVisible = appSettings.notificationSound,
                        nestedConfigurable = listOf(
                            CommonSettings.generalNotificationSound(appSettings),
                            CommonSettings.errorNotificationSound(appSettings),
                            CommonSettings.successNotificationSound(appSettings),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_graphics.asStringSource()),
                        nestedConfigurable = listOf(
                            DesktopSettings.renderApi(customRenderApi),
                        )
                    )
                )

                Network -> listOf(
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_network_connection.asStringSource()),
                        nestedConfigurable = listOf(
                            CommonSettings.proxyConfig(proxyManager),
                            CommonSettings.dnsConfig(dNSStorage),
                            CommonSettings.userAgent(appSettings),
                            CommonSettings.ignoreSSLCertificates(appSettings),
                        )
                    )
                )

                BrowserIntegration -> listOf(
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_browser_integration.asStringSource()),
                        nestedConfigurable = listOf(
                            CommonSettings.browserIntegrationEnabled(appRepository),
                            CommonSettings.browserIntegrationPort(appRepository),
                            CommonSettings.apiAuthEnabled(appRepository),
                            CommonSettings.apiAuthKey(appRepository),
                        )
                    )
                )

                DownloadEngine -> listOf(
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_storage.asStringSource()),
                        nestedConfigurable = listOf(
                            CommonSettings.defaultDownloadFolderConfig(
                                appSettings = appSettings,
                                onCommitChange = ::onDefaultDownloadFolderCommit,
                                resetDraftSignal = folderDraftResetSignal,
                            ),
                            CommonSettings.useCategoryByDefault(appSettings),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_dialogs_and_popups.asStringSource()),
                        nestedConfigurable = listOf(
                            CommonSettings.autoShowDownloadProgressWindow(appSettings),
                            CommonSettings.showDownloadFinishWindow(appSettings),
                            DesktopSettings.showDownloadStartToast(appSettings),
                            DesktopSettings.showDownloadFinishToast(appSettings),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_units_and_speed.asStringSource()),
                        nestedConfigurable = listOf(
                            CommonSettings.sizeUnit(appRepository, scope),
                            CommonSettings.speedUnit(appRepository, scope),
                            CommonSettings.useAverageSpeedConfig(appRepository),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_engine_and_speed.asStringSource()),
                        nestedConfigurable = listOf(
                            CommonSettings.useSpeedLimitConfig(appRepository),
                            CommonSettings.speedLimitConfig(appRepository),
                            CommonSettings.threadCountConfig(appRepository),
                            CommonSettings.maxConcurrentDownloads(appRepository),
                            CommonSettings.maxDownloadRetryCount(appRepository),
                            CommonSettings.dynamicPartDownloadConfig(appRepository),
                            CommonSettings.minPartSize(appRepository),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_site_and_behavior.asStringSource()),
                        nestedConfigurable = listOf(
                            DesktopSettings.actionItem(
                                title = Res.string.site_manager.asStringSource(),
                                description = Res.string.settings_per_host_settings_descriptions.asStringSource(),
                                buttonText = Res.string.settings_per_host_settings.asStringSource(),
                                onClick = { setCurrentPage(SiteManager) },
                            ),
                            CommonSettings.blockAddWhenLoading(appSettings),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_files_and_disk.asStringSource()),
                        nestedConfigurable = listOf(
                            CommonSettings.useServerLastModified(appRepository),
                            CommonSettings.trackDeletedFilesOnDisk(appRepository),
                            CommonSettings.appendExtensionToIncompleteDownloads(appRepository),
                            CommonSettings.deletePartialFileOnDownloadCancellation(appSettings),
                            CommonSettings.useSparseFileAllocation(appRepository),
                        )
                    ),
                )

                UpdatesAndMigration -> listOf(
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_updates.asStringSource()),
                        nestedConfigurable = listOfNotNull(
                            DesktopSettings.autoCheckForUpdates(appSettings),
                            DesktopSettings.receivePreReleaseUpdates(appSettings),
                            updateComponent?.let { updater ->
                                val notChecking = updater.updateCheckStatus.mapStateFlow {
                                    it !is UpdateCheckStatus.Checking
                                }
                                DesktopSettings.actionItem(
                                    title = Res.string.settings_check_for_update_now.asStringSource(),
                                    description = ("v${AppInfo.version}").asStringSource(),
                                    buttonText = Res.string.update_check_for_update.asStringSource(),
                                    enabled = notChecking,
                                    onClick = {
                                        updater.requestCheckForUpdate(silent = false)
                                    },
                                )
                            },
                            updateComponent?.let { updater ->
                                val notChecking = updater.updateCheckStatus.mapStateFlow {
                                    it !is UpdateCheckStatus.Checking
                                }
                                DesktopSettings.actionItem(
                                    title = Res.string.settings_force_reinstall_latest_update.asStringSource(),
                                    description = Res.string.settings_force_reinstall_latest_update_description.asStringSource(),
                                    buttonText = Res.string.update_check_for_update.asStringSource(),
                                    enabled = notChecking,
                                    onClick = {
                                        updater.requestCheckForUpdate(
                                            silent = false,
                                            allowSameOrDowngrade = true,
                                        )
                                    },
                                )
                            },
                            DesktopSettings.actionItem(
                                title = Res.string.settings_install_local_update.asStringSource(),
                                description = Res.string.settings_install_local_update_description.asStringSource(),
                                buttonText = Res.string.settings_install_local_update_button.asStringSource(),
                                onClick = ::requestPickLocalUpdatePackage,
                            ),
                        )
                    ),
                    ConfigurableGroup(
                        groupTitle = MutableStateFlow(Res.string.settings_group_migration.asStringSource()),
                        nestedConfigurable = listOf(
                            DesktopSettings.actionItem(
                                title = Res.string.settings_migrate_from_abdm.asStringSource(),
                                description = Res.string.settings_migrate_from_abdm_description.asStringSource(),
                                buttonText = Res.string.settings_migrate_from_abdm_button.asStringSource(),
                                onClick = onRequestOpenAbdmMigration,
                            ),
                        )
                    ),
                )

                SiteManager -> emptyList()
            }
        }
    }

    fun requestPickLocalUpdatePackage() {
        sendEffect(Effects.PickLocalUpdatePackage)
    }

    fun onLocalUpdatePackageSelected(file: File) {
        onRequestInstallLocalUpdate(file)
    }

    fun onDefaultDownloadFolderCommit(oldFolder: String, newFolder: String) {
        val state = DownloadFolderMigrationUiState(
            oldFolder = oldFolder,
            newFolder = newFolder,
            isInspecting = true,
        )
        _folderMigrationState.value = state
        scope.launch {
            val preview = runCatching {
                folderMigrationService.inspect(oldFolder, newFolder)
            }.getOrNull()
            _folderMigrationState.update { current ->
                if (current == null || current.newFolder != newFolder) current
                else current.copy(preview = preview, isInspecting = false)
            }
        }
    }

    fun updateFolderMigrationOptions(
        migrateDownloadItems: Boolean? = null,
        updateCategoryFolders: Boolean? = null,
        moveUntrackedFiles: Boolean? = null,
    ) {
        _folderMigrationState.update { current ->
            current?.copy(
                migrateDownloadItems = migrateDownloadItems ?: current.migrateDownloadItems,
                updateCategoryFolders = updateCategoryFolders ?: current.updateCategoryFolders,
                moveUntrackedFiles = moveUntrackedFiles ?: current.moveUntrackedFiles,
            )
        }
    }

    fun dismissFolderMigrationDialog() {
        _folderMigrationState.value = null
        _folderDraftResetSignal.update { it + 1 }
    }

    fun applyFolderChangeOnly() {
        val current = _folderMigrationState.value ?: return
        if (current.isMigrating) return
        if (current.updateCategoryFolders) {
            categoryManager.updateCategoryFoldersBasedOnDefaultDownloadFolder(
                previousDownloadFolder = current.oldFolder,
                currentDownloadFolder = current.newFolder,
            )
        }
        appRepository.updateDefaultDownloadFolder(current.newFolder, syncCategories = false)
        _folderMigrationState.value = null
        _folderDraftResetSignal.update { it + 1 }
    }

    fun confirmFolderChangeAndMigrate() {
        val current = _folderMigrationState.value ?: return
        if (current.isMigrating || current.isInspecting) return
        _folderMigrationState.update { it?.copy(isMigrating = true, progress = null) }
        scope.launch(Dispatchers.IO) {
            val result = folderMigrationService.migrate(
                oldFolder = current.oldFolder,
                newFolder = current.newFolder,
                options = DownloadFolderMigrationOptions(
                    migrateDownloadItems = current.migrateDownloadItems,
                    moveUntrackedFiles = current.moveUntrackedFiles,
                    updateCategoryFolders = current.updateCategoryFolders,
                    skipExistingConflicts = true,
                ),
                onProgress = { prog ->
                    _folderMigrationState.update { st -> st?.copy(progress = prog) }
                },
            )
            appRepository.updateDefaultDownloadFolder(current.newFolder, syncCategories = false)
            _folderMigrationState.update { st ->
                st?.copy(
                    isMigrating = false,
                    result = result,
                )
            }
        }
    }

    fun toFront() {
        sendEffect(Effects.BringToFront)
    }

    val settingsPageStateToPersist = MutableStateFlow(pageStorage.settingsPageStorage.value)
    private val _windowSize = settingsPageStateToPersist.mapTwoWayStateFlow(
        map = {
            it.windowSize.let { (x, y) ->
                DpSize(x.dp, y.dp)
            }
        },
        unMap = {
            copy(
                windowSize = it.width.value to it.height.value
            )
        }
    )
    val windowSize = _windowSize.asStateFlow()
    fun setWindowSize(dpSize: DpSize) {
        _windowSize.value = dpSize
    }

    init {
        settingsPageStateToPersist
            .debounce(500.milliseconds)
            .onEach { newValue ->
                pageStorage.settingsPageStorage.update { newValue }
            }.launchIn(scope)
    }

    var pages = listOf(
        Appearance,
        DownloadEngine,
        SiteManager,
        Network,
        BrowserIntegration,
        UpdatesAndMigration,
    )
    private val _currentPage: MutableStateFlow<SettingSection> = MutableStateFlow(Appearance)
    val currentPage: StateFlow<SettingSection> = _currentPage.asStateFlow()
    fun setCurrentPage(section: SettingSection) {
        _currentPage.value = section
        _configurables.value = allConfigs[section]
    }

    private val _configurables = MutableStateFlow(
        allConfigs[currentPage.value]
    )
    override val configurables = _configurables.asStateFlow()

    sealed interface Effects : BaseSettingsComponent.Effects.Platform {
        data object BringToFront : Effects
        data object PickLocalUpdatePackage : Effects
    }
}

data class DownloadFolderMigrationUiState(
    val oldFolder: String,
    val newFolder: String,
    val preview: DownloadFolderMigrationPreview? = null,
    val isInspecting: Boolean = false,
    val migrateDownloadItems: Boolean = true,
    val updateCategoryFolders: Boolean = true,
    val moveUntrackedFiles: Boolean = false,
    val isMigrating: Boolean = false,
    val progress: DownloadFolderMigrationProgress? = null,
    val result: DownloadFolderMigrationResult? = null,
)
