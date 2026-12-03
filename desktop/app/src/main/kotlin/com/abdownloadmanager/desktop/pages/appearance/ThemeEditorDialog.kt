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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.v2.WindowBoundsProvider
import androidx.compose.ui.window.v2.WindowPositionProvider
import androidx.compose.ui.window.v2.WindowSizeProvider
import androidx.compose.ui.window.v2.rememberWindowState
import com.abdownloadmanager.desktop.ui.util.rememberMyFilePickerLauncher
import com.abdownloadmanager.desktop.window.custom.CustomWindow
import com.abdownloadmanager.desktop.window.custom.rememberWindowController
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
import com.abdownloadmanager.shared.util.ui.MyColors
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import io.github.oikvpqya.compose.fastscroller.rememberScrollbarAdapter
import io.github.vinceglb.filekit.dialogs.FileKitType
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.ifThen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

data class ThemeEditorUiState(
    val isCreating: Boolean,
    val sourceTheme: MyColors,
)

private enum class ThemeEditorTab {
    COLORS,
    BACKGROUND,
}

private data class ThemeSlotItem(
    val label: @Composable () -> String,
    val getter: (MyColors) -> Color,
    val setter: (MyColors, Color) -> MyColors,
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
    appearanceManager: DesktopAppearanceManager,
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
    var selectedTab by remember(uiState) { mutableStateOf(ThemeEditorTab.COLORS) }
    var selectedSlotIndex by remember(uiState) { mutableStateOf(0) }

    val presetThumbnails by appearanceManager.presetThumbnails.collectAsState()
    var previewBackdropBitmap by remember(uiState) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(draft.backgroundPresetId, draft.customBackgroundPath) {
        previewBackdropBitmap = withContext(Dispatchers.IO) {
            appearanceManager.loadPreviewBitmap(draft.backgroundPresetId, draft.customBackgroundPath)
        }
    }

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

    val editorTitle = if (uiState.isCreating) {
        myStringResource(Res.string.theme_editor_create_title)
    } else {
        myStringResource(Res.string.theme_editor_edit_title)
    }

    val windowState = rememberWindowState(
        initialBoundsProvider = WindowBoundsProvider(
            sizeProvider = WindowSizeProvider.Fixed(DpSize(880.dp, 660.dp)),
            positionProvider = WindowPositionProvider.CenteredOnScreen,
        )
    )

    CustomWindow(
        state = windowState,
        onCloseRequest = onDismiss,
        resizable = true,
        minSize = DpSize(740.dp, 540.dp),
        windowController = rememberWindowController(title = editorTitle),
    ) {
        val shape = myShapes.defaultRounded
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.linearGradient(listOf(myColors.surface, myColors.background)))
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 顶部控制条：主题名称 + 深浅模式 + 配色/背景 Tab 切换
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WithContentAlpha(0.75f) {
                        Text(myStringResource(Res.string.theme_editor_name_label), fontSize = myTextSizes.sm)
                    }
                    MyTextField(
                        text = draft.name,
                        onTextChange = { draft = draft.copy(name = it) },
                        placeholder = myStringResource(Res.string.theme_editor_name_placeholder),
                        modifier = Modifier.weight(1f),
                        fontSize = myTextSizes.base,
                    )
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
                        fontSize = myTextSizes.sm,
                    )
                }

                // 分段 Tab 切换器
                Row(
                    modifier = Modifier
                        .clip(shape)
                        .background(myColors.surface / 0.7f)
                        .border(1.dp, myColors.onBackground / 10, shape)
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    EditorTabChip(
                        title = myStringResource(Res.string.theme_editor_tab_colors),
                        selected = selectedTab == ThemeEditorTab.COLORS,
                        onClick = { selectedTab = ThemeEditorTab.COLORS },
                    )
                    EditorTabChip(
                        title = myStringResource(Res.string.theme_editor_tab_background),
                        selected = selectedTab == ThemeEditorTab.BACKGROUND,
                        onClick = { selectedTab = ThemeEditorTab.BACKGROUND },
                    )
                }
            }

            // 主体内容区（随 Window 大小弹性伸缩，杜绝小框双滚动）
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (selectedTab) {
                    ThemeEditorTab.COLORS -> {
                        ThemeColorsTabContent(
                            draft = draft,
                            previewBitmap = previewBackdropBitmap,
                            slots = colorSlots,
                            selectedSlotIndex = selectedSlotIndex.coerceIn(0, colorSlots.lastIndex),
                            onSelectSlot = { selectedSlotIndex = it },
                            onUpdateDraft = { draft = it },
                        )
                    }

                    ThemeEditorTab.BACKGROUND -> {
                        ThemeBackgroundTabContent(
                            draft = draft,
                            previewBitmap = previewBackdropBitmap,
                            presetThumbnails = presetThumbnails,
                            appearanceManager = appearanceManager,
                            onUpdateDraft = { draft = it },
                        )
                    }
                }
            }

            // 底部操作栏（固定于窗口底部）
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
                                appearanceManager.followThemeBackground()
                                onDismiss()
                            },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                        )
                    } else if (!isBuiltIn && !uiState.isCreating) {
                        ActionButton(
                            text = myStringResource(Res.string.delete),
                            onClick = {
                                themeManager.deleteCustomTheme(draft.id)
                                appearanceManager.followThemeBackground()
                                onDismiss()
                            },
                            contentColor = myColors.error,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton(
                        text = myStringResource(Res.string.cancel),
                        onClick = onDismiss,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                    )
                    ActionButton(
                        text = myStringResource(Res.string.theme_editor_save_apply),
                        onClick = {
                            themeManager.saveTheme(draft, selectAfterSave = true)
                            appearanceManager.followThemeBackground()
                            onDismiss()
                        },
                        backgroundColor = Brush.linearGradient(listOf(myColors.primary, myColors.primaryVariant)),
                        contentColor = myColors.onPrimary,
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EditorTabChip(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = myShapes.defaultRounded
    Box(
        modifier = Modifier
            .clip(shape)
            .ifThen(selected) {
                background(Brush.linearGradient(listOf(myColors.primary, myColors.primaryVariant)))
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            fontSize = myTextSizes.sm,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) myColors.onPrimary else myColors.onSurface,
        )
    }
}

@Composable
private fun ThemeColorsTabContent(
    draft: MyColors,
    previewBitmap: ImageBitmap?,
    slots: List<ThemeSlotItem>,
    selectedSlotIndex: Int,
    onSelectSlot: (Int) -> Unit,
    onUpdateDraft: (MyColors) -> Unit,
) {
    val shape = myShapes.defaultRounded
    val activeSlot = slots[selectedSlotIndex]
    val activeColor = activeSlot.getter(draft)

    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 左栏：紧凑颜色槽位清单（唯一列表滚动，永不原地折叠抖动）
        Box(
            modifier = Modifier
                .width(268.dp)
                .fillMaxHeight()
                .clip(shape)
                .border(1.dp, myColors.onBackground / 10, shape)
                .background(myColors.surface / 0.45f)
        ) {
            val scrollState = rememberScrollState()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                slots.forEachIndexed { index, slot ->
                    val color = slot.getter(draft)
                    val isSelected = index == selectedSlotIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(if (isSelected) myColors.primary / 0.16f else myColors.surface / 0.55f)
                            .border(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) myColors.primary else myColors.onBackground / 0.08f,
                                shape = shape,
                            )
                            .clickable { onSelectSlot(index) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(color)
                                    .border(1.dp, myColors.onBackground / 0.25f, CircleShape),
                            )
                            Text(
                                text = slot.label(),
                                fontSize = myTextSizes.sm,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = color.toHexRgb(),
                            fontSize = myTextSizes.xs,
                            fontFamily = FontFamily.Monospace,
                            color = myColors.onSurface / 0.7f,
                        )
                    }
                }
            }
            MultiplatformVerticalScrollbar(
                rememberScrollbarAdapter(scrollState),
                modifier = Modifier.matchParentSize().padding(2.dp),
            )
        }

        // 右栏：上半融合主题预览 + 下半选中槽位专属编辑面板
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ThemeLivePreviewCard(
                draft = draft,
                backdropBitmap = previewBitmap,
                previewHeight = 148.dp,
            )

            SelectedSlotEditorPanel(
                label = activeSlot.label(),
                color = activeColor,
                onColorChange = { newColor ->
                    onUpdateDraft(activeSlot.setter(draft, newColor))
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SelectedSlotEditorPanel(
    label: String,
    color: Color,
    onColorChange: (Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = myShapes.defaultRounded
    var hexInput by remember(label, color) { mutableStateOf(color.toHexRgb()) }

    Column(
        modifier = modifier
            .clip(shape)
            .border(1.dp, myColors.onBackground / 10, shape)
            .background(myColors.surface / 0.55f)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(shape)
                        .background(color)
                        .border(1.dp, myColors.onBackground / 0.25f, shape),
                )
                Column {
                    Text(label, fontSize = myTextSizes.base, fontWeight = FontWeight.Bold)
                    WithContentAlpha(0.65f) {
                        Text(color.toHexRgb(), fontSize = myTextSizes.xs, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            MyTextField(
                text = hexInput,
                onTextChange = { raw ->
                    hexInput = raw
                    parseHexColorOrNull(raw)?.let(onColorChange)
                },
                placeholder = "#RRGGBB",
                modifier = Modifier.width(120.dp),
                fontSize = myTextSizes.sm,
            )
        }

        // 快捷推荐色卡（分两行舒展排列）
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QUICK_COLOR_SWATCHES.chunked(7).forEach { rowSwatches ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowSwatches.forEach { swatch ->
                        val isCurrent = swatch.toHexRgb() == color.toHexRgb()
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(swatch)
                                .border(
                                    width = if (isCurrent) 2.5.dp else 1.dp,
                                    color = if (isCurrent) myColors.primary else myColors.onBackground / 0.2f,
                                    shape = CircleShape,
                                )
                                .clickable { onColorChange(swatch) },
                        )
                    }
                }
            }
        }

        // R/G/B 三通道精细调节滑块
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
private fun ThemeBackgroundTabContent(
    draft: MyColors,
    previewBitmap: ImageBitmap?,
    presetThumbnails: Map<String, ImageBitmap>,
    appearanceManager: DesktopAppearanceManager,
    onUpdateDraft: (MyColors) -> Unit,
) {
    val shape = myShapes.defaultRounded
    val hasBackdrop = previewBitmap != null
    val effectiveTuning = resolveDraftBackdropTuning(draft)
    val ioScope = rememberCoroutineScope()
    val currentDraft by rememberUpdatedState(draft)

    LaunchedEffect(Unit) {
        appearanceManager.ensurePresetThumbnailsLoaded()
    }

    val imagePicker = rememberMyFilePickerLauncher(
        title = myStringResource(Res.string.background_custom_import_title),
        fileTypes = FileKitType.File(extensions = listOf("png", "jpg", "jpeg", "webp", "bmp")),
        onResult = { selectedPath ->
            if (!selectedPath.isNullOrBlank()) {
                ioScope.launch {
                    val importedPath = withContext(Dispatchers.IO) {
                        appearanceManager.importThemeBackgroundFile(File(selectedPath))
                    }
                    if (importedPath != null) {
                        val latestDraft = currentDraft
                        onUpdateDraft(
                            latestDraft.copy(
                                backgroundPresetId = null,
                                customBackgroundPath = importedPath,
                                backgroundOpacity = latestDraft.backgroundOpacity ?: 0.45f,
                                backgroundBlurRadiusDp = latestDraft.backgroundBlurRadiusDp ?: 0f,
                                backgroundReadabilityOverlay = latestDraft.backgroundReadabilityOverlay ?: 0.18f,
                            )
                        )
                    }
                }
            }
        },
    )

    val scrollState = rememberScrollState()
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 实时主题+背景融合预览窗
            ThemeLivePreviewCard(
                draft = draft,
                backdropBitmap = previewBitmap,
                previewHeight = 160.dp,
            )

            // 快捷来源操作栏：无背景 / 导入本地图片
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val isNone = draft.backgroundPresetId.isNullOrBlank() && draft.customBackgroundPath.isNullOrBlank()
                ActionButton(
                    text = myStringResource(Res.string.background_custom_none),
                    onClick = {
                        onUpdateDraft(
                            draft.copy(
                                backgroundPresetId = null,
                                customBackgroundPath = null,
                            )
                        )
                    },
                    borderColor = Brush.linearGradient(
                        listOf(
                            if (isNone) myColors.primary else myColors.onBackground / 10,
                            if (isNone) myColors.primary else myColors.onBackground / 10,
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
                if (!draft.customBackgroundPath.isNullOrBlank()) {
                    WithContentAlpha(0.75f) {
                        Text(
                            text = File(draft.customBackgroundPath!!).name,
                            fontSize = myTextSizes.sm,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }
            }

            // 5 款内置艺术背景预设（单行 5 张高清缩略卡片，在大窗口下一目了然）
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = myStringResource(Res.string.background_custom_presets_title),
                    fontSize = myTextSizes.base,
                    fontWeight = FontWeight.Medium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BUILTIN_BACKGROUND_PRESETS.forEach { preset ->
                        val selected = draft.customBackgroundPath.isNullOrBlank() && draft.backgroundPresetId == preset.id
                        PresetThumbnailCard(
                            label = presetDisplayName(preset.id),
                            bitmap = presetThumbnails[preset.id],
                            selected = selected,
                            onClick = {
                                onUpdateDraft(
                                    draft.copy(
                                        backgroundPresetId = preset.id,
                                        customBackgroundPath = null,
                                        backgroundOpacity = preset.defaultOpacity,
                                        backgroundReadabilityOverlay = preset.defaultReadabilityOverlay,
                                    )
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // 背景精细调节参数区：透明度、模糊度、可读性遮罩
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(myColors.surface / 0.45f)
                    .border(1.dp, myColors.onBackground / 10, shape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = myStringResource(Res.string.background_custom_dialog_title),
                        fontSize = myTextSizes.sm,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (hasBackdrop) {
                        Text(
                            text = myStringResource(Res.string.theme_editor_reset_backdrop_tuning),
                            fontSize = myTextSizes.xs,
                            color = myColors.primary,
                            modifier = Modifier
                                .clip(shape)
                                .clickable {
                                    onUpdateDraft(
                                        draft.copy(
                                            backgroundOpacity = null,
                                            backgroundBlurRadiusDp = null,
                                            backgroundReadabilityOverlay = null,
                                        )
                                    )
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }

                SliderParameterRow(
                    label = myStringResource(Res.string.background_custom_opacity),
                    valueText = "${(effectiveTuning.opacity * 100).roundToInt()}%",
                    value = effectiveTuning.opacity,
                    valueRange = 0f..1f,
                    enabled = hasBackdrop,
                    onChange = { onUpdateDraft(draft.copy(backgroundOpacity = it)) },
                )
                SliderParameterRow(
                    label = myStringResource(Res.string.background_custom_blur),
                    valueText = "${effectiveTuning.blurDp.roundToInt()} dp",
                    value = effectiveTuning.blurDp,
                    valueRange = 0f..24f,
                    enabled = hasBackdrop,
                    onChange = { onUpdateDraft(draft.copy(backgroundBlurRadiusDp = it)) },
                )
                SliderParameterRow(
                    label = myStringResource(Res.string.background_custom_overlay),
                    valueText = "${(effectiveTuning.overlay * 100).roundToInt()}%",
                    value = effectiveTuning.overlay,
                    valueRange = 0f..0.85f,
                    enabled = hasBackdrop,
                    onChange = { onUpdateDraft(draft.copy(backgroundReadabilityOverlay = it)) },
                )
            }
        }
        MultiplatformVerticalScrollbar(
            rememberScrollbarAdapter(scrollState),
            modifier = Modifier.matchParentSize().padding(2.dp),
        )
    }
}

private data class DraftBackdropTuning(
    val opacity: Float,
    val blurDp: Float,
    val overlay: Float,
)

private fun resolveDraftBackdropTuning(draft: MyColors): DraftBackdropTuning {
    val preset = findBuiltinBackgroundPreset(draft.backgroundPresetId)
    val defaultOpacity = when {
        !draft.customBackgroundPath.isNullOrBlank() -> 0.45f
        preset != null -> preset.defaultOpacity
        else -> 0.45f
    }
    val defaultOverlay = when {
        !draft.customBackgroundPath.isNullOrBlank() -> 0.18f
        preset != null -> preset.defaultReadabilityOverlay
        else -> 0.18f
    }
    return DraftBackdropTuning(
        opacity = (draft.backgroundOpacity ?: defaultOpacity).coerceIn(0f, 1f),
        blurDp = (draft.backgroundBlurRadiusDp ?: 0f).coerceIn(0f, 24f),
        overlay = (draft.backgroundReadabilityOverlay ?: defaultOverlay).coerceIn(0f, 0.85f),
    )
}

@Composable
private fun ThemeLivePreviewCard(
    draft: MyColors,
    backdropBitmap: ImageBitmap?,
    previewHeight: androidx.compose.ui.unit.Dp,
) {
    val shape = myShapes.defaultRounded
    val tuning = resolveDraftBackdropTuning(draft)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(previewHeight)
            .clip(shape)
            .background(draft.background)
            .border(1.dp, draft.onBackground / 0.16f, shape),
    ) {
        if (backdropBitmap != null) {
            Image(
                bitmap = backdropBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .ifThen(tuning.blurDp > 0f) {
                        blur(tuning.blurDp.dp)
                    }
                    .alpha(tuning.opacity),
            )
            if (tuning.overlay > 0f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(draft.background / tuning.overlay)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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
                    .background(draft.surface / 0.88f)
                    .border(1.dp, draft.onBackground / 0.10f, shape)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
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
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SliderParameterRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onChange: (Float) -> Unit,
) {
    Column(
        modifier = Modifier.alpha(if (enabled) 1f else 0.45f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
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
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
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
