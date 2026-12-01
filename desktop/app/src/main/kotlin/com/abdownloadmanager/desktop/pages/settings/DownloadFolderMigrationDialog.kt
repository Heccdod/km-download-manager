package com.abdownloadmanager.desktop.pages.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.CheckBox
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.convertPositiveSizeToHumanReadable
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.datasize.CommonSizeConvertConfigs

@Composable
fun DownloadFolderMigrationDialog(settingsComponent: DesktopSettingsComponent) {
    val state by settingsComponent.folderMigrationState.collectAsState()
    val uiState = state ?: return
    val isBusy = uiState.isInspecting || uiState.isMigrating

    Dialog(
        onDismissRequest = {
            if (!uiState.isMigrating) {
                settingsComponent.dismissFolderMigrationDialog()
            }
        },
    ) {
        val shape = myShapes.defaultRounded
        Column(
            modifier = Modifier
                .width(520.dp)
                .clip(shape)
                .border(2.dp, myColors.onBackground / 10, shape)
                .background(
                    Brush.linearGradient(
                        listOf(myColors.surface, myColors.background)
                    )
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = myStringResource(Res.string.folder_migration_dialog_title),
                    fontSize = myTextSizes.lg,
                    fontWeight = FontWeight.Bold,
                )
                MyIcon(
                    icon = MyIcons.windowClose,
                    contentDescription = myStringResource(Res.string.close),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = !uiState.isMigrating) {
                            settingsComponent.dismissFolderMigrationDialog()
                        }
                        .padding(8.dp)
                        .size(12.dp),
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(myColors.surface / 0.5f)
                    .border(1.dp, myColors.onBackground / 0.1f, shape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WithContentAlpha(0.7f) {
                    Text(
                        text = "${myStringResource(Res.string.folder_migration_from)}：${uiState.oldFolder}",
                        fontSize = myTextSizes.sm,
                    )
                }
                Text(
                    text = "${myStringResource(Res.string.folder_migration_to)}：${uiState.newFolder}",
                    color = myColors.primary,
                    fontWeight = FontWeight.Medium,
                    fontSize = myTextSizes.sm,
                )
                val preview = uiState.preview
                if (uiState.isInspecting) {
                    Text(
                        text = myStringResource(Res.string.folder_migration_scanning),
                        fontSize = myTextSizes.sm,
                    )
                } else if (preview != null) {
                    val sizeText = convertPositiveSizeToHumanReadable(
                        size = preview.totalBytesToMove,
                        target = CommonSizeConvertConfigs.BinaryBytes,
                    ).rememberString()
                    WithContentAlpha(0.85f) {
                        Text(
                            text = "下载列表任务：${preview.affectedDownloadIds.size} 项（本地已有文件 ${preview.existingManagedFileCount} 个）  |  关联分类：${preview.affectedCategoryCount} 个",
                            fontSize = myTextSizes.sm,
                        )
                        Text(
                            text = "旧目录内其他未托管文件：${preview.untrackedFileCount} 个  |  预计涉及数据量：$sizeText",
                            fontSize = myTextSizes.sm,
                        )
                    }
                }
            }

            val result = uiState.result
            if (result == null) {
                FolderMigrationCheckItem(
                    checked = uiState.migrateDownloadItems,
                    enabled = !isBusy,
                    text = myStringResource(Res.string.folder_migration_option_downloads),
                    onCheckedChange = { settingsComponent.updateFolderMigrationOptions(migrateDownloadItems = it) },
                )
                FolderMigrationCheckItem(
                    checked = uiState.updateCategoryFolders,
                    enabled = !isBusy,
                    text = myStringResource(Res.string.folder_migration_option_categories),
                    onCheckedChange = { settingsComponent.updateFolderMigrationOptions(updateCategoryFolders = it) },
                )
                FolderMigrationCheckItem(
                    checked = uiState.moveUntrackedFiles,
                    enabled = !isBusy,
                    text = myStringResource(Res.string.folder_migration_option_extra_files),
                    onCheckedChange = { settingsComponent.updateFolderMigrationOptions(moveUntrackedFiles = it) },
                )

                val progress = uiState.progress
                if (uiState.isMigrating && progress != null) {
                    val ratio = if (progress.totalCount > 0) {
                        progress.completedCount.toFloat() / progress.totalCount.toFloat()
                    } else 0f
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${myStringResource(Res.string.folder_migration_in_progress)} (${progress.completedCount}/${progress.totalCount}) ${progress.currentItemName}",
                            fontSize = myTextSizes.sm,
                            maxLines = 1,
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(myColors.onBackground / 0.12f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(ratio.coerceIn(0f, 1f))
                                    .background(myColors.primary),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionButton(
                        text = myStringResource(Res.string.cancel),
                        enabled = !uiState.isMigrating,
                        onClick = settingsComponent::dismissFolderMigrationDialog,
                    )
                    Spacer(Modifier.width(8.dp))
                    ActionButton(
                        text = myStringResource(Res.string.folder_migration_only_change),
                        enabled = !isBusy,
                        onClick = settingsComponent::applyFolderChangeOnly,
                    )
                    Spacer(Modifier.width(8.dp))
                    ActionButton(
                        text = if (uiState.isMigrating) {
                            myStringResource(Res.string.folder_migration_in_progress)
                        } else {
                            myStringResource(Res.string.folder_migration_change_and_migrate)
                        },
                        enabled = !isBusy && (uiState.migrateDownloadItems || uiState.updateCategoryFolders || uiState.moveUntrackedFiles),
                        onClick = settingsComponent::confirmFolderChangeAndMigrate,
                    )
                }
            } else {
                val hasFailures = result.failedItems.isNotEmpty()
                val boxColor = if (hasFailures) myColors.warning else myColors.success
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(boxColor / 0.12f)
                        .border(1.dp, boxColor / 0.45f, shape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = myStringResource(Res.string.folder_migration_done_title),
                        color = boxColor,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = myTextSizes.base,
                    )
                    Text(
                        text = "已迁移下载任务：${result.migratedDownloads} 项  |  更新分类：${result.updatedCategories} 个  |  移动其他文件：${result.movedExtraFiles} 个  |  跳过重名冲突：${result.skippedConflicts} 个",
                        fontSize = myTextSizes.sm,
                    )
                    if (hasFailures) {
                        Text(
                            text = "部分项目失败（${result.failedItems.size} 项）：${result.failedItems.take(3).joinToString("；")}",
                            color = myColors.error,
                            fontSize = myTextSizes.xs,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ActionButton(
                        text = myStringResource(Res.string.close),
                        onClick = settingsComponent::dismissFolderMigrationDialog,
                    )
                }
            }
        }
    }
}

@Composable
private fun FolderMigrationCheckItem(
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
