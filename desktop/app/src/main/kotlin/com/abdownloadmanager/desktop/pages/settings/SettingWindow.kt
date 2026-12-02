package com.abdownloadmanager.desktop.pages.settings

import com.abdownloadmanager.desktop.window.custom.CustomWindow
import com.abdownloadmanager.shared.util.mvi.HandleEffects
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.v2.WindowBoundsProvider
import androidx.compose.ui.window.v2.WindowPositionProvider
import androidx.compose.ui.window.v2.WindowSizeProvider
import androidx.compose.ui.window.v2.rememberWindowState
import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.pages.appearance.BackgroundCustomizeDialog
import com.abdownloadmanager.desktop.pages.appearance.ThemeEditorDialog
import com.abdownloadmanager.desktop.pages.appearance.ToolbarCustomizeDialog
import com.abdownloadmanager.desktop.ui.util.rememberMyFilePickerLauncher
import com.abdownloadmanager.desktop.window.custom.isMinimizedOrNull
import com.abdownloadmanager.desktop.window.custom.placementOrNull
import com.abdownloadmanager.desktop.window.custom.sizeOrNull
import com.abdownloadmanager.desktop.window.custom.rememberWindowController
import com.abdownloadmanager.shared.settings.BaseSettingsComponent
import com.abdownloadmanager.shared.util.rememberChild
import com.abdownloadmanager.resources.Res
import io.github.vinceglb.filekit.dialogs.FileKitType
import ir.amirab.util.compose.resources.myStringResource
import java.io.File

@Composable
fun SettingWindow(
    appComponent: AppComponent,
) {
    appComponent.showSettingSlot.rememberChild()?.let {
        SettingWindow(it, appComponent::closeSettings)
    }
}

@Composable
private fun SettingWindow(
    settingsComponent: DesktopSettingsComponent,
    onRequestCloseWindow: () -> Unit,
) {
    val windowState = rememberWindowState(
        initialBoundsProvider = WindowBoundsProvider(
            sizeProvider = WindowSizeProvider.Fixed(
                size = settingsComponent.windowSize.value,
            ),
            positionProvider = WindowPositionProvider.CenteredOnScreen
        )
    )
    LaunchedEffect(windowState.sizeOrNull) {
        if (windowState.isMinimizedOrNull == false && windowState.placementOrNull == WindowPlacement.Floating) {
            windowState.sizeOrNull?.let {
                settingsComponent.setWindowSize(it)
            }
        }
    }
    CustomWindow(
        state = windowState,
        onCloseRequest = {
            onRequestCloseWindow()
        },
        windowController = rememberWindowController(
            title = myStringResource(Res.string.settings),
        ),
    ) {
        val localUpdatePicker = rememberMyFilePickerLauncher(
            title = myStringResource(Res.string.update_local_picker_title),
            fileTypes = FileKitType.File(extensions = listOf("zip", "exe", "gz", "tgz")),
            onResult = { selectedPath ->
                if (!selectedPath.isNullOrBlank()) {
                    settingsComponent.onLocalUpdatePackageSelected(File(selectedPath))
                }
            },
        )
        HandleEffects(settingsComponent) {
            when (it) {
                is BaseSettingsComponent.Effects.Platform -> {
                    when (it as DesktopSettingsComponent.Effects) {
                        DesktopSettingsComponent.Effects.BringToFront -> {
                            windowState.requestMinimized(false)
                            window.toFront()
                        }

                        DesktopSettingsComponent.Effects.PickLocalUpdatePackage -> {
                            localUpdatePicker.launch()
                        }
                    }
                }
            }
        }
//        Spacer(Modifier.fillMaxWidth().height(1.dp).background(myColors.surface))
        val themeEditorState by settingsComponent.themeEditorState.collectAsState()
        val showBgCustomize by settingsComponent.showBackgroundCustomizeDialog.collectAsState()
        val showToolbarCustomize by settingsComponent.showToolbarCustomizeDialog.collectAsState()
        val showExtShortcuts by settingsComponent.showExtensionShortcutsDialog.collectAsState()
        val showFloatingBarConfig by settingsComponent.showFloatingBarConfigDialog.collectAsState()
        SettingsPage(settingsComponent, onRequestCloseWindow)
        DownloadFolderMigrationDialog(settingsComponent)
        ThemeEditorDialog(
            state = themeEditorState,
            themeManager = settingsComponent.themeManager,
            onDismiss = settingsComponent::closeThemeEditor,
        )
        BackgroundCustomizeDialog(
            visible = showBgCustomize,
            appearanceManager = settingsComponent.appearanceManager,
            onDismiss = settingsComponent::closeBackgroundCustomizeDialog,
        )
        ToolbarCustomizeDialog(
            visible = showToolbarCustomize,
            appearanceManager = settingsComponent.appearanceManager,
            onDismiss = settingsComponent::closeToolbarCustomizeDialog,
        )
        ExtensionShortcutsDialog(
            visible = showExtShortcuts,
            extensionSyncStorage = settingsComponent.extensionSyncStorage,
            onDismiss = settingsComponent::closeExtensionShortcutsDialog,
        )
        FloatingBarConfigDialog(
            visible = showFloatingBarConfig,
            extensionSyncStorage = settingsComponent.extensionSyncStorage,
            onDismiss = settingsComponent::closeFloatingBarConfigDialog,
        )
    }
}
