package com.abdownloadmanager.desktop.pages.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.ui.theme.ThemeManager
import com.abdownloadmanager.shared.ui.theme.parseHexColorOrNull
import com.abdownloadmanager.shared.ui.theme.toHexRgb
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.CheckBox
import com.abdownloadmanager.shared.ui.widget.MyTextField
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.MultiplatformVerticalScrollbar
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import io.github.oikvpqya.compose.fastscroller.rememberScrollbarAdapter
import ir.amirab.util.compose.resources.myStringResource
import kotlin.math.roundToInt

data class ThemeEditorUiState(
    val isCreating: Boolean,
    val sourceTheme: com.abdownloadmanager.shared.util.ui.MyColors,
)

private data class ThemeSlotItem(
    val label: @Composable () -> String,
    val getter: (com.abdownloadmanager.shared.util.ui.MyColors) -> Color,
    val setter: (com.abdownloadmanager.shared.util.ui.MyColors, Color) -> com.abdownloadmanager.shared.util.ui.MyColors,
)

private val QUICK_COLOR_SWATCHES = listOf(
    Color(0xFF4791BF),
    Color(0xFF10B981),
    Color(0xFF00C853),
    Color(0xFF3B82F6),
    Color(0xFF6366F1),
    Color(0xFFB85DFF),
    Color(0xFFEC4899),
    Color(0xFFF59E0B),
    Color(0xFFEA4C3C),
    Color(0xFF1E1F22),
    Color(0xFF2A2B2F),
    Color(0xFFF5F7FA),
    Color(0xFFFFFFFF),
    Color(0xFF232323),
)

@Composable
fun ThemeEditorDialog(
    state: ThemeEditorUiState?,
    themeManager: ThemeManager,
    onDismiss: () -> Unit,
) {
    val uiState = state ?: return
    val isBuiltIn = !uiState.isCreating && themeManager.isBuiltInTheme(uiState.sourceTheme.id)
    val hasBuiltInOverride = !uiState.isCreating && themeManager.hasBuiltInOverride(uiState.sourceTheme.id)

    var draft by remember(uiState) {
        mutableStateOf(
            if (uiState.isCreating) {
                uiState.sourceTheme.copy(
                    id = themeManager.generateUniqueCustomThemeId(),
                    name = "${uiState.sourceTheme.name} Custom",
                )
            } else {
                uiState.sourceTheme
            }
        )
    }
    var expandedSlotIndex by remember(uiState) { mutableStateOf(0) }

    val colorSlots = remember {
        listOf(
            ThemeSlotItem({ myStringResource(Res.string.theme_color_primary) }, { it.primary }, { c, v -> c.copy(primary = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_primary_variant) }, { it.primaryVariant }, { c, v -> c.copy(primaryVariant = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_on_primary) }, { it.onPrimary }, { c, v -> c.copy(onPrimary = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_secondary) }, { it.secondary }, { c, v -> c.copy(secondary = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_secondary_variant) }, { it.secondaryVariant }, { c, v -> c.copy(secondaryVariant = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_on_secondary) }, { it.onSecondary }, { c, v -> c.copy(onSecondary = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_background) }, { it.background }, { c, v -> c.copy(background = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_on_background) }, { it.onBackground }, { c, v -> c.copy(onBackground = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_surface) }, { it.surface }, { c, v -> c.copy(surface = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_on_surface) }, { it.onSurface }, { c, v -> c.copy(onSurface = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_success) }, { it.success }, { c, v -> c.copy(success = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_on_success) }, { it.onSuccess }, { c, v -> c.copy(onSuccess = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_warning) }, { it.warning }, { c, v -> c.copy(warning = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_on_warning) }, { it.onWarning }, { c, v -> c.copy(onWarning = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_error) }, { it.error }, { c, v -> c.copy(error = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_on_error) }, { it.onError }, { c, v -> c.copy(onError = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_info) }, { it.info }, { c, v -> c.copy(info = v) }),
            ThemeSlotItem({ myStringResource(Res.string.theme_color_on_info) }, { it.onInfo }, { c, v -> c.copy(onInfo = v) }),
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        val shape = myShapes.defaultRounded
        Column(
            modifier = Modifier
                .width(640.dp)
                .heightIn(max = 680.dp)
                .clip(shape)
                .border(2.dp, myColors.onBackground / 10, shape)
                .background(
                    Brush.linearGradient(
                        listOf(myColors.surface, myColors.background)
                    )
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (uiState.isCreating) {
                        myStringResource(Res.string.theme_editor_create_title)
                    } else {
                        myStringResource(Res.string.theme_editor_edit_title)
                    },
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

            // 名称与深浅色模式
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    WithContentAlpha(0.75f) {
                        Text(myStringResource(Res.string.theme_editor_name_label), fontSize = myTextSizes.sm)
                    }
                    MyTextField(
                        text = draft.name,
                        onTextChange = { draft = draft.copy(name = it) },
                        placeholder = myStringResource(Res.string.theme_editor_name_placeholder),
                        modifier = Modifier.fillMaxWidth(),
                        fontSize = myTextSizes.base,
                    )
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.Start,
                ) {
                    WithContentAlpha(0.75f) {
                        Text(myStringResource(Res.string.theme_editor_is_light), fontSize = myTextSizes.sm)
                    }
                    Row(
                        modifier = Modifier
                            .clip(shape)
                            .background(myColors.surface)
                            .border(1.dp, myColors.onBackground / 10, shape)
                            .clickable { draft = draft.copy(isLight = !draft.isLight) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CheckBox(
                            value = draft.isLight,
                            onValueChange = { draft = draft.copy(isLight = it) },
                        )
                        Text(
                            text = if (draft.isLight) {
                                myStringResource(Res.string.theme_editor_mode_light)
                            } else {
                                myStringResource(Res.string.theme_editor_mode_dark)
                            },
                            fontSize = myTextSizes.base,
                        )
                    }
                }
            }

            // 实时主题效果预览卡片
            ThemeLivePreviewCard(draft)

            // 关联内置艺术背景
            ThemeBackdropSelectorRow(
                selectedPresetId = draft.backgroundPresetId,
                onSelect = { presetId -> draft = draft.copy(backgroundPresetId = presetId) },
            )

            // 调色板槽位列表
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(shape)
                    .border(1.dp, myColors.onBackground / 10, shape)
                    .background(myColors.surface / 0.35f)
            ) {
                val scrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    colorSlots.forEachIndexed { index, slot ->
                        val color = slot.getter(draft)
                        val isExpanded = expandedSlotIndex == index
                        ThemeColorSlotEditorRow(
                            label = slot.label(),
                            color = color,
                            expanded = isExpanded,
                            onToggleExpand = {
                                expandedSlotIndex = if (isExpanded) -1 else index
                            },
                            onColorChange = { newColor ->
                                draft = slot.setter(draft, newColor)
                            },
                        )
                    }
                }
                MultiplatformVerticalScrollbar(
                    rememberScrollbarAdapter(scrollState),
                    modifier = Modifier.matchParentSize().padding(2.dp),
                )
            }

            // 底部操作按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isBuiltIn && hasBuiltInOverride) {
                        ActionButton(
                            text = myStringResource(Res.string.theme_editor_reset_builtin),
                            onClick = {
                                themeManager.resetBuiltInTheme(draft.id)
                                onDismiss()
                            },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                horizontal = 14.dp,
                                vertical = 7.dp,
                            ),
                        )
                    } else if (!isBuiltIn && !uiState.isCreating) {
                        ActionButton(
                            text = myStringResource(Res.string.delete),
                            onClick = {
                                themeManager.deleteCustomTheme(draft.id)
                                onDismiss()
                            },
                            contentColor = myColors.error,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                horizontal = 14.dp,
                                vertical = 7.dp,
                            ),
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton(
                        text = myStringResource(Res.string.cancel),
                        onClick = onDismiss,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 16.dp,
                            vertical = 7.dp,
                        ),
                    )
                    ActionButton(
                        text = myStringResource(Res.string.theme_editor_save_apply),
                        onClick = {
                            themeManager.saveTheme(draft, selectAfterSave = true)
                            onDismiss()
                        },
                        backgroundColor = Brush.linearGradient(listOf(myColors.primary, myColors.primaryVariant)),
                        contentColor = myColors.onPrimary,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 18.dp,
                            vertical = 7.dp,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeLivePreviewCard(draft: com.abdownloadmanager.shared.util.ui.MyColors) {
    val shape = myShapes.defaultRounded
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(draft.background)
            .border(1.dp, draft.onBackground / 0.14f, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = draft.name.ifBlank { myStringResource(Res.string.theme_editor_preview) },
                color = draft.onBackground,
                fontSize = myTextSizes.base,
                fontWeight = FontWeight.Bold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PreviewPill(myStringResource(Res.string.theme_preview_success), draft.success, draft.onSuccess)
                PreviewPill(myStringResource(Res.string.theme_preview_warning), draft.warning, draft.onWarning)
                PreviewPill(myStringResource(Res.string.theme_preview_error), draft.error, draft.onError)
                PreviewPill(myStringResource(Res.string.theme_preview_info), draft.info, draft.onInfo)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(draft.surface)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = myStringResource(Res.string.theme_editor_preview_sample),
                color = draft.onSurface,
                fontSize = myTextSizes.sm,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PreviewPill(myStringResource(Res.string.theme_color_primary), draft.primary, draft.onPrimary)
                PreviewPill(myStringResource(Res.string.theme_color_secondary), draft.secondary, draft.onSecondary)
            }
        }
    }
}

@Composable
private fun ThemeBackdropSelectorRow(
    selectedPresetId: String?,
    onSelect: (String?) -> Unit,
) {
    val shape = myShapes.defaultRounded
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        WithContentAlpha(0.75f) {
            Text(myStringResource(Res.string.theme_editor_backdrop_label), fontSize = myTextSizes.sm)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val options = listOf<Pair<String?, String>>(
                null to myStringResource(Res.string.theme_editor_backdrop_none),
                "china_ink" to myStringResource(Res.string.background_preset_china_ink),
                "moonlit_night" to myStringResource(Res.string.background_preset_moonlit_night),
                "mid_autumn_moon" to myStringResource(Res.string.background_preset_mid_autumn_moon),
                "verdant_breeze" to myStringResource(Res.string.background_preset_verdant_breeze),
                "crimson_lantern" to myStringResource(Res.string.background_preset_crimson_lantern),
            )
            options.forEach { (presetId, label) ->
                val isSelected = selectedPresetId == presetId
                Box(
                    modifier = Modifier
                        .clip(shape)
                        .background(if (isSelected) myColors.primary / 0.16f else myColors.surface / 0.7f)
                        .border(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) myColors.primary else myColors.onBackground / 0.12f,
                            shape = shape,
                        )
                        .clickable { onSelect(presetId) }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = myTextSizes.xs,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) myColors.primary else myColors.onSurface,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewPill(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(text = text, color = fg, fontSize = myTextSizes.xs, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ThemeColorSlotEditorRow(
    label: String,
    color: Color,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onColorChange: (Color) -> Unit,
) {
    val shape = myShapes.defaultRounded
    var hexInput by remember(color) { mutableStateOf(color.toHexRgb()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(myColors.surface / 0.7f)
            .border(1.dp, myColors.onBackground / if (expanded) 0.25f else 0.08f, shape)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onToggleExpand() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(color)
                        .border(1.dp, myColors.onBackground / 0.25f, CircleShape),
                )
                Text(label, fontSize = myTextSizes.base, fontWeight = FontWeight.Medium)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MyTextField(
                    text = hexInput,
                    onTextChange = { raw ->
                        hexInput = raw
                        parseHexColorOrNull(raw)?.let(onColorChange)
                    },
                    placeholder = "#RRGGBB",
                    modifier = Modifier.width(102.dp),
                    fontSize = myTextSizes.sm,
                )
                MyIcon(
                    icon = if (expanded) MyIcons.up else MyIcons.down,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                )
            }
        }

        if (expanded) {
            // 快捷推荐色卡
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QUICK_COLOR_SWATCHES.forEach { swatch ->
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(swatch)
                            .border(
                                width = if (swatch.toHexRgb() == color.toHexRgb()) 2.dp else 1.dp,
                                color = if (swatch.toHexRgb() == color.toHexRgb()) myColors.primary else myColors.onBackground / 0.2f,
                                shape = CircleShape,
                            )
                            .clickable { onColorChange(swatch) },
                    )
                }
            }

            // R/G/B 精细拖动条
            RgbChannelSliderRow("R", color.red, Color(0xFFE5484D)) { r ->
                onColorChange(color.copy(red = r))
            }
            RgbChannelSliderRow("G", color.green, Color(0xFF30A46C)) { g ->
                onColorChange(color.copy(green = g))
            }
            RgbChannelSliderRow("B", color.blue, Color(0xFF0090FF)) { b ->
                onColorChange(color.copy(blue = b))
            }
        }
    }
}

@Composable
private fun RgbChannelSliderRow(
    channelLabel: String,
    value: Float,
    accent: Color,
    onChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = channelLabel,
            fontSize = myTextSizes.xs,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(14.dp),
        )
        CustomizeSlider(
            value = value.coerceIn(0f, 1f),
            onValueChange = onChange,
            activeColor = accent,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = (value.coerceIn(0f, 1f) * 255f).roundToInt().toString(),
            fontSize = myTextSizes.xs,
            modifier = Modifier.width(28.dp),
        )
    }
}
