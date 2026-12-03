package com.abdownloadmanager.desktop.pages.migration

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.v2.WindowBoundsProvider
import androidx.compose.ui.window.v2.WindowPositionProvider
import androidx.compose.ui.window.v2.WindowSizeProvider
import androidx.compose.ui.window.v2.rememberWindowState
import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.ui.util.rememberMyDirectoryPickerLauncher
import com.abdownloadmanager.desktop.utils.migration.AbdmSourceInspection
import com.abdownloadmanager.desktop.window.custom.CustomWindow
import com.abdownloadmanager.desktop.window.custom.WindowIcon
import com.abdownloadmanager.desktop.window.custom.rememberWindowController
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.CheckBox
import com.abdownloadmanager.shared.ui.widget.MyTextField
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.mvi.HandleEffects
import com.abdownloadmanager.shared.util.rememberChild
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.LocalUiScale
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.desktop.screen.applyUiScale
import java.io.File

@Composable
fun ShowAbdmMigrationWindow(appComponent: AppComponent) {
    val component = appComponent.abdmMigrationSlot.rememberChild() ?: return
    val uiScale = LocalUiScale.current
    val windowState = rememberWindowState(
        initialBoundsProvider = WindowBoundsProvider(
            sizeProvider = WindowSizeProvider.Fixed(
                DpSize(580.dp, 490.dp).applyUiScale(uiScale)
            ),
            positionProvider = WindowPositionProvider.CenteredOnScreen,
        )
    )
    CustomWindow(
        state = windowState,
        onCloseRequest = component.onCloseRequested,
        resizable = false,
        onRequestToggleMaximize = null,
        windowController = rememberWindowController(
            title = myStringResource(Res.string.migration_window_title),
        ),
    ) {
        WindowIcon(MyIcons.refresh)
        HandleEffects(component) { effect ->
            when (effect) {
                AbdmMigrationComponent.Effects.BringToFront -> {
                    windowState.requestMinimized(false)
                    window.toFront()
                }
            }
        }
        AbdmMigrationContent(component)
    }
}

@Composable
private fun AbdmMigrationContent(component: AbdmMigrationComponent) {
    val sourceDirPath by component.sourceDirPath.collectAsState()
    val inspection by component.inspection.collectAsState()
    val keepKmdmPort by component.keepKmdmPort.collectAsState()
    val switchFolder by component.switchDefaultFolderToKmdm.collectAsState()
    val backupBeforeApply by component.backupBeforeApply.collectAsState()
    val isMigrating by component.isMigrating.collectAsState()
    val statusMessage by component.statusMessage.collectAsState()
    val isErrorMessage by component.isErrorMessage.collectAsState()
    val stagedDone by component.stagedCompletedAwaitingManualRestart.collectAsState()

    val folderPicker = rememberMyDirectoryPickerLauncher(
        title = myStringResource(Res.string.migration_source_dir_label),
        initialDirectory = remember(sourceDirPath) {
            runCatching { File(sourceDirPath).takeIf { it.exists() }?.canonicalPath }.getOrNull()
        },
    ) { selected ->
        if (!selected.isNullOrBlank()) {
            component.updateSourceDir(selected)
        }
    }

    val shape = myShapes.defaultRounded
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = myStringResource(Res.string.migration_source_dir_label),
                fontWeight = FontWeight.SemiBold,
                fontSize = myTextSizes.base,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                MyTextField(
                    text = sourceDirPath,
                    onTextChange = { component.updateSourceDir(it) },
                    placeholder = ".abdm",
                    modifier = Modifier.weight(1f),
                )
                ActionButton(
                    text = myStringResource(Res.string.migration_browse),
                    enabled = !isMigrating,
                    onClick = { folderPicker.launch() },
                )
            }

            InspectionCard(inspection = inspection, shape = shape)

            if (inspection?.isAbdmLikelyRunning == true) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(myColors.warning / 0.14f)
                        .border(1.dp, myColors.warning / 0.5f, shape)
                        .padding(10.dp),
                ) {
                    Text(
                        text = myStringResource(Res.string.migration_running_abdm_warning),
                        color = myColors.warning,
                        fontSize = myTextSizes.sm,
                    )
                }
            }

            Text(
                text = myStringResource(Res.string.migration_options_title),
                fontWeight = FontWeight.SemiBold,
                fontSize = myTextSizes.base,
            )

            MigrationCheckOption(
                checked = keepKmdmPort,
                enabled = !isMigrating,
                text = myStringResource(Res.string.migration_option_keep_kmdm_port),
                onCheckedChange = component::setKeepKmdmPort,
            )
            MigrationCheckOption(
                checked = switchFolder,
                enabled = !isMigrating,
                text = myStringResource(Res.string.migration_option_switch_folder),
                onCheckedChange = component::setSwitchDefaultFolderToKmdm,
            )
            MigrationCheckOption(
                checked = backupBeforeApply,
                enabled = !isMigrating,
                text = myStringResource(Res.string.migration_option_backup),
                onCheckedChange = component::setBackupBeforeApply,
            )

            statusMessage?.let { msg ->
                val color = if (isErrorMessage) myColors.error else myColors.success
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(color / 0.12f)
                        .border(1.dp, color / 0.45f, shape)
                        .padding(10.dp),
                ) {
                    Text(
                        text = msg,
                        color = color,
                        fontSize = myTextSizes.sm,
                    )
                }
            }
        }

        Spacer(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(myColors.onBackground / 0.12f)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionButton(
                text = myStringResource(if (stagedDone) Res.string.close else Res.string.cancel),
                enabled = !isMigrating,
                onClick = component.onCloseRequested,
            )
            if (!stagedDone) {
                Spacer(Modifier.width(8.dp))
                val canStart = inspection?.isValidAbdmDir == true &&
                    inspection?.isAbdmLikelyRunning != true &&
                    !isMigrating
                ActionButton(
                    text = if (isMigrating) {
                        myStringResource(Res.string.migration_staging)
                    } else {
                        myStringResource(Res.string.migration_start_and_restart)
                    },
                    enabled = canStart,
                    onClick = component::startMigration,
                )
            }
        }
    }
}

@Composable
private fun InspectionCard(
    inspection: AbdmSourceInspection?,
    shape: androidx.compose.ui.graphics.Shape,
) {
    val isValid = inspection?.isValidAbdmDir == true
    val borderColor = when {
        inspection == null -> myColors.surface
        isValid -> myColors.success / 0.45f
        else -> myColors.error / 0.45f
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(myColors.surface / 0.45f)
            .border(1.dp, borderColor, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (inspection == null) {
            Text(text = "...", fontSize = myTextSizes.sm)
        } else if (!inspection.isValidAbdmDir) {
            Text(
                text = inspection.errorMessage ?: "未检测到有效的 ABDM 数据目录",
                color = myColors.error,
                fontSize = myTextSizes.sm,
            )
        } else {
            Text(
                text = "已识别有效数据目录：${inspection.resolvedRootDir.absolutePath}",
                color = myColors.success,
                fontWeight = FontWeight.Medium,
                fontSize = myTextSizes.sm,
            )
            WithContentAlpha(0.85f) {
                Text(
                    text = "下载任务：${inspection.downloadCount} 项   |   下载队列：${inspection.queueCount} 个   |   分类：${inspection.categoryCount} 个",
                    fontSize = myTextSizes.sm,
                )
                val extras = buildList {
                    if (inspection.hasSettings) add("应用设置")
                    if (inspection.hasProxyOrDns) add("代理/DNS")
                    if (inspection.hasPerHostSettings) add("单站点设置")
                    if (inspection.hasHlsTempData) add("未完成 HLS 缓存")
                }
                if (extras.isNotEmpty()) {
                    Text(
                        text = "包含配置：${extras.joinToString("、")}",
                        fontSize = myTextSizes.sm,
                    )
                }
                inspection.sourceDefaultDownloadFolder?.let { folder ->
                    Text(
                        text = "源默认下载目录：$folder",
                        fontSize = myTextSizes.sm,
                    )
                }
            }
        }
    }
}

@Composable
private fun MigrationCheckOption(
    checked: Boolean,
    enabled: Boolean,
    text: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CheckBox(
            value = checked,
            enabled = enabled,
            onValueChange = onCheckedChange,
        )
        WithContentAlpha(if (enabled) 0.9f else 0.5f) {
            Text(
                text = text,
                fontSize = myTextSizes.sm,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
