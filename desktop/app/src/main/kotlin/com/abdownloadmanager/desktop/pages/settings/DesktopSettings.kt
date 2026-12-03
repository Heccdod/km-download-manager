package com.abdownloadmanager.desktop.pages.settings

import com.abdownloadmanager.desktop.storage.AppSettingsStorage
import com.abdownloadmanager.desktop.ui.configurable.platform.item.ActionConfigurable
import com.abdownloadmanager.desktop.ui.configurable.platform.item.FontConfigurable
import com.abdownloadmanager.desktop.utils.renderapi.CustomRenderApi
import com.abdownloadmanager.desktop.utils.renderapi.RenderApi
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.configurable.item.BooleanConfigurable
import com.abdownloadmanager.shared.ui.configurable.item.EnumConfigurable
import com.abdownloadmanager.shared.util.asToggledStringSource
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.createMutableStateFlowFromStateFlow
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isMac
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object DesktopSettings {
    fun mergeTopBarWithTitleBarConfig(appSettings: AppSettingsStorage): BooleanConfigurable {
        return BooleanConfigurable(
            title = Res.string.settings_compact_top_bar.asStringSource(),
            description = Res.string.settings_compact_top_bar_description.asStringSource(),
            backedBy = appSettings.mergeTopBarWithTitleBar,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun useNativeMenuBarConfig(appSettings: AppSettingsStorage): BooleanConfigurable? {
        if (Platform.isMac().not()) return null
        return BooleanConfigurable(
            title = Res.string.settings_use_native_menu_bar.asStringSource(),
            description = Res.string.settings_use_native_menu_bar_description.asStringSource(),
            backedBy = appSettings.useNativeMenuBar,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun useSystemTray(appSettings: AppSettingsStorage): BooleanConfigurable {
        return BooleanConfigurable(
            title = Res.string.settings_use_system_tray.asStringSource(),
            description = Res.string.settings_use_system_tray_description.asStringSource(),
            backedBy = appSettings.useSystemTray,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun showDownloadStartToast(appSettings: AppSettingsStorage): BooleanConfigurable {
        return BooleanConfigurable(
            title = Res.string.settings_show_download_start_toast.asStringSource(),
            description = Res.string.settings_show_download_start_toast_description.asStringSource(),
            backedBy = appSettings.showDownloadStartToast,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun showDownloadFinishToast(appSettings: AppSettingsStorage): BooleanConfigurable {
        return BooleanConfigurable(
            title = Res.string.settings_show_download_finish_toast.asStringSource(),
            description = Res.string.settings_show_download_finish_toast_description.asStringSource(),
            backedBy = appSettings.showDownloadFinishToast,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun toolbarColoredIcons(appSettings: AppSettingsStorage): BooleanConfigurable {
        return BooleanConfigurable(
            title = Res.string.settings_toolbar_colored_icons.asStringSource(),
            description = Res.string.settings_toolbar_colored_icons_description.asStringSource(),
            backedBy = appSettings.toolbarColoredIcons,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun fontConfig(
        fontManager: FontManager,
        scope: CoroutineScope,
    ): FontConfigurable {
        return FontConfigurable(
            title = Res.string.settings_font.asStringSource(),
            description = Res.string.settings_font_description.asStringSource(),
            backedBy = createMutableStateFlowFromStateFlow(
                flow = fontManager.currentFontInfo,
                updater = { font ->
                    fontManager.setFont(font.id)
                },
                scope = scope,
            ),
            possibleValues = fontManager.selectableFonts.value,
            possibleValuesFlow = fontManager.selectableFonts,
            onAppear = { fontManager.ensureSystemFontsLoaded() },
            describe = {
                it.name
            }
        )
    }

    fun renderApi(
        customRenderApi: CustomRenderApi,
    ): EnumConfigurable<RenderApi?> {
        return EnumConfigurable(
            title = Res.string.settings_render_api.asStringSource(),
            description = Res.string.settings_render_api_description.asStringSource(),
            backedBy = customRenderApi.data,
            possibleValues = buildList {
                add(null)
                addAll(customRenderApi.getSupportedRenderApiForThisPlatform())
            },
            itemTitle = {
                it?.prettyName?.asStringSource() ?: Res.string.default.asStringSource()
            }
        )
    }

    fun autoCheckForUpdates(appSettings: AppSettingsStorage): BooleanConfigurable {
        return BooleanConfigurable(
            title = Res.string.settings_auto_check_for_updates.asStringSource(),
            description = Res.string.settings_auto_check_for_updates_description.asStringSource(),
            backedBy = appSettings.autoCheckForUpdates,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun receivePreReleaseUpdates(appSettings: AppSettingsStorage): BooleanConfigurable {
        return BooleanConfigurable(
            title = Res.string.settings_receive_prerelease_updates.asStringSource(),
            description = Res.string.settings_receive_prerelease_updates_description.asStringSource(),
            backedBy = appSettings.receivePreReleaseUpdates,
            describe = {
                it.asToggledStringSource()
            },
        )
    }

    fun actionItem(
        title: StringSource,
        description: StringSource,
        buttonText: StringSource,
        enabled: StateFlow<Boolean> = MutableStateFlow(true),
        onClick: () -> Unit,
    ): ActionConfigurable {
        return ActionConfigurable(
            title = title,
            description = description,
            buttonText = buttonText,
            onClick = onClick,
            enabled = enabled,
        )
    }
}
