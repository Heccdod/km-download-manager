package com.abdownloadmanager.desktop.pages.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.abdownloadmanager.desktop.pages.home.ToolbarActionId
import com.abdownloadmanager.desktop.ui.util.rememberMyFilePickerLauncher
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.CheckBox
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.MultiplatformVerticalScrollbar
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import io.github.oikvpqya.compose.fastscroller.rememberScrollbarAdapter
import io.github.vinceglb.filekit.dialogs.FileKitType
import ir.amirab.util.compose.IconSource
import ir.amirab.util.compose.resources.myStringResource
import java.io.File

private val TOOLBAR_COLOR_PALETTE = listOf(
    Color(0xFF0EA5E9),
    Color(0xFF10B981),
    Color(0xFFF59E0B),
    Color(0xFF3B82F6),
    Color(0xFFF97316),
    Color(0xFF8B5CF6),
    Color(0xFFEF4444),
    Color(0xFFEC4899),
    Color(0xFF06B6D4),
    Color(0xFF64748B),
)

@Composable
fun ToolbarCustomizeDialog(
    visible: Boolean,
    appearanceManager: DesktopAppearanceManager,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    val cfg by appearanceManager.config.collectAsState()
    val coloredEnabled by appearanceManager.toolbarColoredIcons.collectAsState()
    val colorOverrides by appearanceManager.toolbarColorOverrides.collectAsState()
    val iconOverrides by appearanceManager.toolbarIconOverrides.collectAsState()

    var pendingIconTarget by remember { mutableStateOf<ToolbarActionId?>(null) }
    val iconPicker = rememberMyFilePickerLauncher(
        title = myStringResource(Res.string.toolbar_custom_pick_icon_title),
        fileTypes = FileKitType.File(extensions = listOf("svg", "png", "jpg", "jpeg", "webp", "bmp")),
        onResult = { selectedPath ->
            val target = pendingIconTarget
            pendingIconTarget = null
            if (target != null && !selectedPath.isNullOrBlank()) {
                appearanceManager.importToolbarActionIcon(target, File(selectedPath), tinted = false)
            }
        },
    )

    Dialog(onDismissRequest = onDismiss) {
        val shape = myShapes.defaultRounded
        Column(
            modifier = Modifier
                .width(660.dp)
                .heightIn(max = 680.dp)
                .clip(shape)
                .border(2.dp, myColors.onBackground / 10, shape)
                .background(Brush.linearGradient(listOf(myColors.surface, myColors.background)))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = myStringResource(Res.string.toolbar_custom_dialog_title),
                    fontSize = myTextSizes.lg,
                    fontWeight = FontWeight.Bold,
                )
                MyIcon(
                    icon = MyIcons.windowClose,
                    contentDescription = myStringResource(Res.string.close),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onDismiss() }
                        .padding(8.dp)
                        .size(12.dp),
                )
            }

            // 全局彩色开关与一键重置
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(myColors.surface / 0.55f)
                    .border(1.dp, myColors.onBackground / 10, shape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.clickable {
                        appearanceManager.setToolbarColoredIcons(!coloredEnabled)
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CheckBox(
                        value = coloredEnabled,
                        onValueChange = { appearanceManager.setToolbarColoredIcons(it) },
                    )
                    Text(
                        text = myStringResource(Res.string.settings_toolbar_colored_icons),
                        fontSize = myTextSizes.base,
                        fontWeight = FontWeight.Medium,
                    )
                }

                ActionButton(
                    text = myStringResource(Res.string.toolbar_custom_reset_all),
                    onClick = { appearanceManager.resetAllToolbarCustomizations() },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                )
            }

            // 9 个功能栏按钮逐项编辑区
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(shape)
                    .border(1.dp, myColors.onBackground / 10, shape)
                    .background(myColors.surface / 0.3f)
            ) {
                val scrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ToolbarActionId.entries.forEach { actionId ->
                        val effectiveColor = colorOverrides[actionId] ?: actionId.defaultAccentColor
                        val hasColorOverride = actionId in colorOverrides
                        val customIcon = iconOverrides[actionId]
                        val defaultIcon = defaultToolbarIcon(actionId)
                        val isIconTinted = actionId.name in cfg.toolbarIconTintedActions

                        ToolbarActionCustomizeRow(
                            title = toolbarActionTitle(actionId),
                            previewIcon = customIcon ?: defaultIcon,
                            accentColor = effectiveColor,
                            coloredEnabled = coloredEnabled,
                            hasCustomColor = hasColorOverride,
                            hasCustomIcon = customIcon != null,
                            isCustomIconTinted = isIconTinted,
                            onSelectColor = { c -> appearanceManager.setToolbarActionColor(actionId, c) },
                            onResetColor = { appearanceManager.setToolbarActionColor(actionId, null) },
                            onPickIcon = {
                                pendingIconTarget = actionId
                                iconPicker.launch()
                            },
                            onToggleIconTinted = { tinted ->
                                appearanceManager.setToolbarIconTinted(actionId, tinted)
                            },
                            onResetIcon = { appearanceManager.resetToolbarActionIcon(actionId) },
                        )
                    }
                }
                MultiplatformVerticalScrollbar(
                    rememberScrollbarAdapter(scrollState),
                    modifier = Modifier.matchParentSize().padding(2.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                ActionButton(
                    text = myStringResource(Res.string.close),
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun ToolbarActionCustomizeRow(
    title: String,
    previewIcon: IconSource,
    accentColor: Color,
    coloredEnabled: Boolean,
    hasCustomColor: Boolean,
    hasCustomIcon: Boolean,
    isCustomIconTinted: Boolean,
    onSelectColor: (Color) -> Unit,
    onResetColor: () -> Unit,
    onPickIcon: () -> Unit,
    onToggleIconTinted: (Boolean) -> Unit,
    onResetIcon: () -> Unit,
) {
    val shape = myShapes.defaultRounded
    val badgeBg = if (coloredEnabled) accentColor.copy(alpha = 0.14f) else myColors.surface
    val iconTint = if (coloredEnabled) accentColor else myColors.onBackground

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(myColors.surface / 0.7f)
            .border(1.dp, myColors.onBackground / 0.08f, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(badgeBg)
                        .border(1.dp, accentColor.copy(alpha = 0.25f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    MyIcon(
                        icon = previewIcon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(title, fontSize = myTextSizes.base, fontWeight = FontWeight.Medium)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasCustomIcon) {
                    Row(
                        modifier = Modifier
                            .clip(shape)
                            .clickable { onToggleIconTinted(!isCustomIconTinted) }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CheckBox(
                            value = isCustomIconTinted,
                            onValueChange = onToggleIconTinted,
                        )
                        Text(myStringResource(Res.string.toolbar_custom_tint_icon), fontSize = myTextSizes.xs)
                    }
                    ActionButton(
                        text = myStringResource(Res.string.toolbar_custom_reset_icon),
                        onClick = onResetIcon,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                ActionButton(
                    text = myStringResource(Res.string.toolbar_custom_pick_icon),
                    onClick = onPickIcon,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }

        // 色卡选择行
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TOOLBAR_COLOR_PALETTE.forEach { color ->
                    val isCurrent = accentColor == color
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(color)
                            .border(
                                width = if (isCurrent) 2.dp else 1.dp,
                                color = if (isCurrent) myColors.onSurface else myColors.onBackground / 0.2f,
                                shape = CircleShape,
                            )
                            .clickable { onSelectColor(color) },
                    )
                }
            }
            if (hasCustomColor) {
                Text(
                    text = myStringResource(Res.string.toolbar_custom_reset_color),
                    color = myColors.primary,
                    fontSize = myTextSizes.xs,
                    modifier = Modifier
                        .clip(shape)
                        .clickable { onResetColor() }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            } else {
                Spacer(Modifier.width(1.dp))
            }
        }
    }
}

private fun defaultToolbarIcon(actionId: ToolbarActionId): IconSource {
    return when (actionId) {
        ToolbarActionId.NEW_DOWNLOAD -> MyIcons.link
        ToolbarActionId.RESUME -> MyIcons.resume
        ToolbarActionId.PAUSE -> MyIcons.pause
        ToolbarActionId.START_QUEUE -> MyIcons.queueStart
        ToolbarActionId.STOP_QUEUE -> MyIcons.queueStop
        ToolbarActionId.QUEUES -> MyIcons.queue
        ToolbarActionId.SCHEDULER -> MyIcons.scheduler
        ToolbarActionId.STOP_ALL -> MyIcons.stop
        ToolbarActionId.DELETE -> MyIcons.remove
        ToolbarActionId.SETTINGS -> MyIcons.settings
    }
}

@Composable
private fun toolbarActionTitle(actionId: ToolbarActionId): String {
    return when (actionId) {
        ToolbarActionId.NEW_DOWNLOAD -> myStringResource(Res.string.new_download)
        ToolbarActionId.RESUME -> myStringResource(Res.string.resume)
        ToolbarActionId.PAUSE -> myStringResource(Res.string.pause)
        ToolbarActionId.START_QUEUE -> myStringResource(Res.string.start_queue)
        ToolbarActionId.STOP_QUEUE -> myStringResource(Res.string.stop_queue)
        ToolbarActionId.QUEUES -> myStringResource(Res.string.queues)
        ToolbarActionId.SCHEDULER -> myStringResource(Res.string.scheduler)
        ToolbarActionId.STOP_ALL -> myStringResource(Res.string.stop_all)
        ToolbarActionId.DELETE -> myStringResource(Res.string.delete)
        ToolbarActionId.SETTINGS -> myStringResource(Res.string.settings)
    }
}
