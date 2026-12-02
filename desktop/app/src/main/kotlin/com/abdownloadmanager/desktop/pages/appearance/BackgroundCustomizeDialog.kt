package com.abdownloadmanager.desktop.pages.appearance

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.abdownloadmanager.desktop.ui.util.rememberMyFilePickerLauncher
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import io.github.vinceglb.filekit.dialogs.FileKitType
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.ifThen
import java.io.File
import kotlin.math.roundToInt

@Composable
fun BackgroundCustomizeDialog(
    visible: Boolean,
    appearanceManager: DesktopAppearanceManager,
    onDismiss: () -> Unit,
) {
    if (!visible) return
    val cfg by appearanceManager.config.collectAsState()
    val effective by appearanceManager.effectiveBackgroundState.collectAsState()
    val presetThumbnails by appearanceManager.presetThumbnails.collectAsState()

    val imagePicker = rememberMyFilePickerLauncher(
        title = myStringResource(Res.string.background_custom_import_title),
        fileTypes = FileKitType.File(extensions = listOf("png", "jpg", "jpeg", "webp", "bmp")),
        onResult = { selectedPath ->
            if (!selectedPath.isNullOrBlank()) {
                appearanceManager.importCustomBackground(File(selectedPath))
            }
        },
    )

    Dialog(onDismissRequest = onDismiss) {
        val shape = myShapes.defaultRounded
        Column(
            modifier = Modifier
                .width(640.dp)
                .heightIn(max = 660.dp)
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
                    text = myStringResource(Res.string.background_custom_dialog_title),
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

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 实时效果预览框
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(shape)
                        .background(myColors.background)
                        .border(1.dp, myColors.onBackground / 0.14f, shape),
                ) {
                    val bmp = effective.bitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .ifThen(effective.blurRadiusDp > 0f) {
                                    blur(effective.blurRadiusDp.dp)
                                }
                                .alpha(effective.opacity),
                        )
                        if (effective.readabilityOverlay > 0f) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(myColors.background / effective.readabilityOverlay)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxSize().padding(14.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = myStringResource(Res.string.background_custom_preview_header),
                            fontSize = myTextSizes.base,
                            fontWeight = FontWeight.Bold,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(shape)
                                .background(myColors.surface / 0.85f)
                                .border(1.dp, myColors.onBackground / 0.10f, shape)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = myStringResource(Res.string.background_custom_preview_sample),
                                fontSize = myTextSizes.sm,
                            )
                            Text(
                                text = "${(effective.opacity * 100).roundToInt()}%",
                                color = myColors.primary,
                                fontSize = myTextSizes.sm,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }

                // 快捷来源操作：跟随主题 / 关闭背景 / 导入本地图片
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionButton(
                        text = myStringResource(Res.string.background_custom_follow_theme),
                        onClick = { appearanceManager.followThemeBackground() },
                        borderColor = Brush.linearGradient(
                            listOf(
                                if (cfg.backgroundMode == BackgroundMode.FOLLOW_THEME) myColors.primary else myColors.onBackground / 10,
                                if (cfg.backgroundMode == BackgroundMode.FOLLOW_THEME) myColors.primary else myColors.onBackground / 10,
                            )
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                    )
                    ActionButton(
                        text = myStringResource(Res.string.background_custom_none),
                        onClick = { appearanceManager.disableBackground() },
                        borderColor = Brush.linearGradient(
                            listOf(
                                if (cfg.backgroundMode == BackgroundMode.NONE) myColors.primary else myColors.onBackground / 10,
                                if (cfg.backgroundMode == BackgroundMode.NONE) myColors.primary else myColors.onBackground / 10,
                            )
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                    )
                    ActionButton(
                        text = myStringResource(Res.string.background_custom_import_button),
                        onClick = { imagePicker.launch() },
                        backgroundColor = Brush.linearGradient(listOf(myColors.primary, myColors.primaryVariant)),
                        contentColor = myColors.onPrimary,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 7.dp),
                    )
                    if (cfg.backgroundMode == BackgroundMode.CUSTOM_FILE && !cfg.customBackgroundPath.isNullOrBlank()) {
                        WithContentAlpha(0.75f) {
                            Text(
                                text = File(cfg.customBackgroundPath!!).name,
                                fontSize = myTextSizes.sm,
                                maxLines = 1,
                            )
                        }
                    }
                }

                // 5 款内置艺术背景预设（3 + 2 两行精致大图预览）
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = myStringResource(Res.string.background_custom_presets_title),
                        fontSize = myTextSizes.base,
                        fontWeight = FontWeight.Medium,
                    )
                    BUILTIN_BACKGROUND_PRESETS.chunked(3).forEach { rowPresets ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowPresets.forEach { preset ->
                                val selected = cfg.backgroundMode == BackgroundMode.PRESET && cfg.selectedPresetId == preset.id
                                val label = presetDisplayName(preset.id)
                                PresetThumbnailCard(
                                    label = label,
                                    bitmap = presetThumbnails[preset.id],
                                    selected = selected,
                                    onClick = { appearanceManager.selectPresetBackground(preset.id) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            repeat(3 - rowPresets.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                // 滑块参数区：不透明度、模糊半径、可读性遮罩
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(myColors.surface / 0.45f)
                        .border(1.dp, myColors.onBackground / 10, shape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SliderParameterRow(
                        label = myStringResource(Res.string.background_custom_opacity),
                        valueText = "${(effective.opacity * 100).roundToInt()}%",
                        value = effective.opacity,
                        valueRange = 0f..1f,
                        onChange = { appearanceManager.updateBackgroundAppearance(opacity = it) },
                    )
                    SliderParameterRow(
                        label = myStringResource(Res.string.background_custom_blur),
                        valueText = "${effective.blurRadiusDp.roundToInt()} dp",
                        value = effective.blurRadiusDp,
                        valueRange = 0f..24f,
                        onChange = { appearanceManager.updateBackgroundAppearance(blurRadiusDp = it) },
                    )
                    SliderParameterRow(
                        label = myStringResource(Res.string.background_custom_overlay),
                        valueText = "${(effective.readabilityOverlay * 100).roundToInt()}%",
                        value = effective.readabilityOverlay,
                        valueRange = 0f..0.85f,
                        onChange = { appearanceManager.updateBackgroundAppearance(readabilityOverlay = it) },
                    )
                }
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
private fun PresetThumbnailCard(
    label: String,
    bitmap: ImageBitmap?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = myShapes.defaultRounded
    Column(
        modifier = modifier
            .clip(shape)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) myColors.primary else myColors.onBackground / 0.14f,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f)
                .clip(shape)
                .background(myColors.surface),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Text(
            text = label,
            fontSize = myTextSizes.xs,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) myColors.primary else myColors.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun SliderParameterRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, fontSize = myTextSizes.sm)
            Text(valueText, fontSize = myTextSizes.sm, color = myColors.primary, fontWeight = FontWeight.Medium)
        }
        CustomizeSlider(
            value = value,
            onValueChange = onChange,
            valueRange = valueRange,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun presetDisplayName(presetId: String): String {
    return when (presetId) {
        "china_ink" -> myStringResource(Res.string.background_preset_china_ink)
        "moonlit_night" -> myStringResource(Res.string.background_preset_moonlit_night)
        "mid_autumn_moon" -> myStringResource(Res.string.background_preset_mid_autumn_moon)
        "verdant_breeze" -> myStringResource(Res.string.background_preset_verdant_breeze)
        "crimson_lantern" -> myStringResource(Res.string.background_preset_crimson_lantern)
        else -> presetId
    }
}
