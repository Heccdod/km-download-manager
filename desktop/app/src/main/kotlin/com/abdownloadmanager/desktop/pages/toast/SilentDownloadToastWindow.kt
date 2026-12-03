package com.abdownloadmanager.desktop.pages.toast

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.awt.toAwtColor
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.abdownloadmanager.desktop.AppComponent
import com.abdownloadmanager.desktop.DownloadToastKind
import com.abdownloadmanager.desktop.SilentDownloadToastItem
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.pages.adddownload.single.DuplicateDownloadAction
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.WithContentAlpha
import com.abdownloadmanager.shared.util.ui.icon.MyIcons
import com.abdownloadmanager.shared.util.ui.myColors
import com.abdownloadmanager.shared.util.ui.theme.LocalUiScale
import com.abdownloadmanager.shared.util.ui.theme.UiScaledContent
import com.abdownloadmanager.shared.util.ui.theme.myShapes
import com.abdownloadmanager.shared.util.ui.theme.myTextSizes
import com.abdownloadmanager.shared.util.ui.widget.MyIcon
import ir.amirab.util.compose.resources.myStringResource
import ir.amirab.util.desktop.PlatformAppActivator
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isWindows
import kotlinx.coroutines.delay
import java.awt.GraphicsEnvironment
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.RootPaneContainer

@Composable
fun SilentDownloadToastWindow(appComponent: AppComponent) {
    val toasts by appComponent.silentDownloadToasts.collectAsState()
    if (toasts.isEmpty()) return

    val uiScale = LocalUiScale.current
    val workArea = remember(toasts.size, uiScale) {
        val rect = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        WorkAreaBounds(
            x = rect.x,
            y = rect.y,
            width = rect.width,
            height = rect.height,
        )
    }

    val placements = remember(workArea, toasts, uiScale) {
        val heights = toasts.map { toast ->
            if (toast.kind == DownloadToastKind.DuplicatePrompt) {
                SilentDownloadToastDefaults.DUPLICATE_CARD_HEIGHT_DP
            } else {
                SilentDownloadToastDefaults.CARD_HEIGHT_DP
            }
        }
        calculateToastStackPlacements(
            workArea = workArea,
            cardHeightsDp = heights,
            uiScale = uiScale,
        )
    }

    // 每张提示卡独占一个独立 Window，从屏幕右下角工作区向上堆叠，避免 Windows OpenGL 下多卡间隙渲染黑条
    toasts.forEachIndexed { index, toast ->
        key(toast.toastId) {
            val placement = placements[index]
            SingleSilentDownloadToastWindow(
                toast = toast,
                placement = placement,
                uiScale = uiScale,
                onOpenDownload = {
                    if (toast.kind != DownloadToastKind.DuplicatePrompt) {
                        appComponent.openDownloadDialog(toast.downloadId)
                        PlatformAppActivator.active()
                    }
                },
                onDuplicateDecision = { action ->
                    appComponent.onDuplicateToastDecision(toast, action)
                },
                onDismiss = {
                    if (toast.kind == DownloadToastKind.DuplicatePrompt) {
                        appComponent.onDuplicateToastDecision(toast, DuplicateDownloadAction.Skip)
                    } else {
                        appComponent.dismissSilentDownloadToast(toast.toastId)
                    }
                },
            )
        }
    }
}

@Composable
private fun SingleSilentDownloadToastWindow(
    toast: SilentDownloadToastItem,
    placement: ToastWindowPlacement,
    uiScale: Float,
    onOpenDownload: () -> Unit,
    onDuplicateDecision: (DuplicateDownloadAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val isWindows = remember { Platform.isWindows() }

    val windowState = rememberWindowState(
        position = WindowPosition(placement.initialX.dp, placement.targetY.dp),
        size = DpSize(placement.width.dp, placement.height.dp),
    )

    // Windows 上初始 visible=false，待 addNotify() 创建 HWND 并完成圆角与 LWA_ALPHA=0 后再显示，彻底杜绝首帧不透明闪现
    var isWindowVisible by remember(toast.toastId) { mutableStateOf(!isWindows) }
    // 将退场状态保留为 State 对象传入子组件内部读取，避免点击/退场时触发外层 Window 重组引发位置回写微抖
    val isExitingState = remember(toast.toastId) { mutableStateOf(false) }

    val latestPlacement by rememberUpdatedState(placement)
    val latestOnOpenDownload by rememberUpdatedState(onOpenDownload)
    val latestOnDuplicateDecision by rememberUpdatedState(onDuplicateDecision)
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(placement.width, placement.height) {
        val targetSize = DpSize(placement.width.dp, placement.height.dp)
        if (windowState.size != targetSize) {
            windowState.size = targetSize
        }
    }

    // 在 Windows 上关闭 transparent 以彻底规避 OpenGL 无法 per-pixel alpha 混合造成的纯黑边框与黑角
    Window(
        onCloseRequest = {
            if (!isExitingState.value) {
                latestOnDismiss()
            }
        },
        state = windowState,
        visible = isWindowVisible,
        decoration = WindowDecoration.Undecorated(),
        transparent = !isWindows,
        resizable = false,
        focusable = false,
        alwaysOnTop = true,
    ) {
        val surfaceAwtColor = myColors.surface.toAwtColor()
        val animator = remember(toast.toastId, window, isWindows) {
            val driver: ToastWindowDriver = if (isWindows) {
                WindowsDwmToastWindowDriver(window)
            } else {
                AwtFallbackToastWindowDriver(window)
            }
            ToastWindowAnimator(
                initialPlacement = latestPlacement,
                driver = driver,
            )
        }

        fun startExit(
            durationMs: Int,
            invokeOpenFirst: Boolean = false,
            duplicateAction: DuplicateDownloadAction? = null,
        ) {
            if (isExitingState.value) return
            isExitingState.value = true
            if (invokeOpenFirst) {
                latestOnOpenDownload()
            }
            animator.startExit(durationMs = durationMs) {
                if (duplicateAction != null) {
                    latestOnDuplicateDecision(duplicateAction)
                } else {
                    latestOnDismiss()
                }
            }
        }

        // 防首帧闪屏 + Windows 11 原生 DWM 圆角（Win10 自动回退 RoundRectangle2D）+ 120Hz DWM 进场驱动
        DisposableEffect(window, isWindows, animator) {
            if (isWindows) {
                runCatching {
                    window.background = surfaceAwtColor
                    (window as? RootPaneContainer)?.contentPane?.background = surfaceAwtColor
                    // 先在隐藏态创建原生 HWND，随后立即应用圆角与 LWA_ALPHA=0，再切换 visible=true，确保首帧 0 闪现
                    if (!window.isDisplayable) {
                        window.addNotify()
                    }
                }
            }
            val disposeDecoration = if (isWindows) {
                installWindowsToastCornerDecoration(window)
            } else {
                {}
            }

            fun beginEntranceWhenReady() {
                if (window.isDisplayable) {
                    animator.applyHiddenInitialState()
                    if (!isWindowVisible) {
                        isWindowVisible = true
                    }
                    if (window.isVisible) {
                        animator.startEntranceIfNeeded()
                    }
                }
            }

            val lifecycleComponentListener = object : ComponentAdapter() {
                override fun componentShown(e: ComponentEvent?) {
                    animator.startEntranceIfNeeded()
                }
            }
            val lifecycleWindowListener = object : WindowAdapter() {
                override fun windowOpened(e: WindowEvent?) {
                    animator.startEntranceIfNeeded()
                }
            }

            window.addComponentListener(lifecycleComponentListener)
            window.addWindowListener(lifecycleWindowListener)
            // 已拿到原生句柄：先隐藏态置 WS_EX_LAYERED + LWA_ALPHA=0 + 右偏物理坐标，再显示并启动 120Hz 进场滑入
            if (window.isDisplayable) {
                beginEntranceWhenReady()
            } else if (!isWindowVisible) {
                // 极端环境下 addNotify 未就绪时的安全兜底，确保窗口可见后由 componentShown 启动进场
                isWindowVisible = true
            }

            onDispose {
                window.removeComponentListener(lifecycleComponentListener)
                window.removeWindowListener(lifecycleWindowListener)
                animator.dispose()
                disposeDecoration()
            }
        }

        // 主题切换时同步更新非透明 Windows 窗口背景色
        LaunchedEffect(window, isWindows, surfaceAwtColor) {
            if (isWindows) {
                runCatching {
                    window.background = surfaceAwtColor
                    (window as? RootPaneContainer)?.contentPane?.background = surfaceAwtColor
                }
            }
        }

        // 堆叠补位平滑移动：下方卡片消失或排布变化时经同一 120Hz DWM 管线 240ms 丝滑滑落
        LaunchedEffect(placement.targetY, animator) {
            animator.animateToY(placement.targetY)
        }

        // 工作区横向变化时保持右对齐
        LaunchedEffect(placement.targetX, placement.slideInOffset, placement.slideOutOffset, animator) {
            animator.updateHorizontalPlacement(placement)
        }

        UiScaledContent {
            SilentDownloadToastCard(
                toast = toast,
                isWindows = isWindows,
                uiScale = uiScale,
                isExitingState = isExitingState,
                onClick = {
                    if (!toast.isPersistent) {
                        startExit(
                            durationMs = SilentDownloadToastDefaults.CLICK_EXIT_DURATION_MS,
                            invokeOpenFirst = true,
                        )
                    }
                },
                onDuplicateDecision = { action ->
                    startExit(
                        durationMs = SilentDownloadToastDefaults.CLICK_EXIT_DURATION_MS,
                        duplicateAction = action,
                    )
                },
                onDismiss = {
                    startExit(
                        durationMs = SilentDownloadToastDefaults.EXIT_DURATION_MS,
                    )
                },
            )
        }
    }
}

private enum class DuplicateButtonStyle {
    Primary,
    Secondary,
    Outlined,
}

@Composable
private fun SilentDownloadToastCard(
    toast: SilentDownloadToastItem,
    isWindows: Boolean,
    uiScale: Float,
    isExitingState: State<Boolean>,
    onClick: () -> Unit,
    onDuplicateDecision: (DuplicateDownloadAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val isExiting by isExitingState
    val cardInteractionSource = remember { MutableInteractionSource() }
    val closeInteractionSource = remember { MutableInteractionSource() }
    val isCardHovered by cardInteractionSource.collectIsHoveredAsState()
    val isCloseHovered by closeInteractionSource.collectIsHoveredAsState()
    val isHovered = isCardHovered || isCloseHovered

    var remainingMs by remember(toast.toastId) {
        mutableLongStateOf(SilentDownloadToastDefaults.DISPLAY_DURATION_MS)
    }
    var wasHovered by remember(toast.toastId) { mutableStateOf(false) }

    val latestOnDismiss by rememberUpdatedState(onDismiss)

    // 普通通知 3 秒停留倒计时；常驻重名选择通知不倒计时，等待用户点击按钮或关闭
    LaunchedEffect(toast.toastId, toast.isPersistent, isHovered, isExiting) {
        if (toast.isPersistent || isExiting) return@LaunchedEffect
        if (isHovered) {
            wasHovered = true
            return@LaunchedEffect
        }
        if (wasHovered) {
            wasHovered = false
            remainingMs = ToastCountdownLogic.resumeAfterHover(remainingMs)
        }
        var lastNanos = System.nanoTime()
        var carryNanos = 0L
        while (remainingMs > 0L) {
            delay(SilentDownloadToastDefaults.COUNTDOWN_TICK_MS)
            val nowNanos = System.nanoTime()
            val deltaNanos = (nowNanos - lastNanos).coerceAtLeast(0L) + carryNanos
            lastNanos = nowNanos
            val elapsedMs = deltaNanos / 1_000_000L
            carryNanos = deltaNanos % 1_000_000L
            if (elapsedMs > 0L) {
                remainingMs = ToastCountdownLogic.advanceRemainingMs(remainingMs, elapsedMs)
            }
        }
        latestOnDismiss()
    }

    val isCompleted = toast.kind == DownloadToastKind.Completed
    val isDuplicatePrompt = toast.kind == DownloadToastKind.DuplicatePrompt
    // Windows 上使用与 DWMWCP_ROUND（8 logical px）严丝合缝的圆角，消除黑角与锯齿
    val shape = if (isWindows) {
        val cornerDp = SilentDownloadToastDefaults.WIN11_CORNER_RADIUS_DP / uiScale.coerceAtLeast(0.5f)
        RoundedCornerShape(cornerDp.dp)
    } else {
        myShapes.defaultRounded
    }
    val borderColor = when {
        isDuplicatePrompt -> if (isHovered) myColors.warning else myColors.warning / 0.55f
        isHovered -> myColors.primary
        else -> myColors.menuBorderColor
    }
    val progressColor = if (isCompleted) myColors.success / 0.65f else myColors.primary / 0.65f
    val progressFraction = ToastCountdownLogic.progressFraction(remainingMs)

    val cardModifier = if (isWindows) {
        // Windows 非透明窗口下直接 100% 铺满 OpenGL 帧缓冲，杜绝高 DPI 亚像素舍入在圆角外露 1px 黑底；
        // 圆角外裁完全交由 Win11 DWM DWMWCP_ROUND 或 Win10 window.shape 完成
        Modifier
            .fillMaxSize()
            .background(myColors.menuGradientBackground)
            .border(1.dp, borderColor, shape)
    } else {
        Modifier
            .fillMaxSize()
            .clip(shape)
            .background(myColors.menuGradientBackground, shape)
            .border(1.dp, borderColor, shape)
    }

    val interactiveCardModifier = if (isDuplicatePrompt) {
        cardModifier.hoverable(cardInteractionSource)
    } else {
        cardModifier
            .hoverable(cardInteractionSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = cardInteractionSource,
                indication = null,
                onClick = onClick,
            )
    }

    Box(
        modifier = interactiveCardModifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MyIcon(
                    icon = when (toast.kind) {
                        DownloadToastKind.Completed -> MyIcons.check
                        DownloadToastKind.DuplicatePrompt -> MyIcons.info
                        DownloadToastKind.Started -> MyIcons.download
                    },
                    contentDescription = null,
                    tint = when (toast.kind) {
                        DownloadToastKind.Completed -> myColors.success
                        DownloadToastKind.DuplicatePrompt -> myColors.warning
                        DownloadToastKind.Started -> myColors.primary
                    },
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = myStringResource(
                        when (toast.kind) {
                            DownloadToastKind.Completed -> Res.string.download_finish_toast_title
                            DownloadToastKind.DuplicatePrompt -> Res.string.duplicate_download_toast_title
                            DownloadToastKind.Started -> Res.string.download_start_toast_title
                        }
                    ),
                    fontSize = myTextSizes.base,
                    fontWeight = FontWeight.Bold,
                    color = myColors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (isCloseHovered) myColors.onSurface / 0.1f else Color.Transparent
                        )
                        .hoverable(closeInteractionSource)
                        .pointerHoverIcon(PointerIcon.Default)
                        .clickable(
                            interactionSource = closeInteractionSource,
                            indication = null,
                            onClick = onDismiss,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    MyIcon(
                        icon = MyIcons.windowClose,
                        contentDescription = null,
                        tint = if (isCloseHovered) myColors.onSurface else myColors.onSurface / 0.65f,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                WithContentAlpha(0.92f) {
                    Text(
                        text = "${myStringResource(Res.string.silent_download_toast_file_label)}: ${toast.fileName}",
                        fontSize = myTextSizes.sm,
                        color = myColors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val secondaryText = if (isDuplicatePrompt && !toast.saveFolder.isNullOrBlank()) {
                    "${myStringResource(Res.string.location)}: ${toast.saveFolder}"
                } else {
                    "${myStringResource(Res.string.silent_download_toast_url_label)}: ${toast.downloadUrl}"
                }
                WithContentAlpha(0.72f) {
                    Text(
                        text = secondaryText,
                        fontSize = myTextSizes.xs,
                        color = myColors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isDuplicatePrompt) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DuplicateToastActionButton(
                        text = myStringResource(Res.string.duplicate_download_action_overwrite),
                        style = DuplicateButtonStyle.Primary,
                        modifier = Modifier.weight(1f),
                        onClick = { onDuplicateDecision(DuplicateDownloadAction.Overwrite) },
                    )
                    DuplicateToastActionButton(
                        text = myStringResource(Res.string.duplicate_download_action_new_file),
                        style = DuplicateButtonStyle.Secondary,
                        modifier = Modifier.weight(1f),
                        onClick = { onDuplicateDecision(DuplicateDownloadAction.AddNumbered) },
                    )
                    DuplicateToastActionButton(
                        text = myStringResource(Res.string.duplicate_download_action_skip),
                        style = DuplicateButtonStyle.Outlined,
                        modifier = Modifier.weight(1f),
                        onClick = { onDuplicateDecision(DuplicateDownloadAction.Skip) },
                    )
                }
            } else {
                Text(
                    text = myStringResource(Res.string.silent_download_toast_click_hint),
                    fontSize = myTextSizes.xs,
                    color = myColors.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // 普通通知底部贴边 2dp 精致倒计时进度条；常驻重名选择通知不显示倒计时
        if (!isDuplicatePrompt) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(myColors.onSurface / 0.08f),
                ) {
                    if (progressFraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progressFraction)
                                .fillMaxHeight()
                                .background(progressColor),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DuplicateToastActionButton(
    text: String,
    style: DuplicateButtonStyle,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val buttonShape = RoundedCornerShape(6.dp)
    val bgColor = when (style) {
        DuplicateButtonStyle.Primary -> if (isHovered) myColors.primary / 0.88f else myColors.primary
        DuplicateButtonStyle.Secondary -> if (isHovered) myColors.onSurface / 0.16f else myColors.onSurface / 0.10f
        DuplicateButtonStyle.Outlined -> if (isHovered) myColors.onSurface / 0.08f else Color.Transparent
    }
    val textColor = when (style) {
        DuplicateButtonStyle.Primary -> myColors.onPrimary
        DuplicateButtonStyle.Secondary -> myColors.onSurface
        DuplicateButtonStyle.Outlined -> if (isHovered) myColors.onSurface else myColors.onSurface / 0.82f
    }
    val borderModifier = if (style == DuplicateButtonStyle.Outlined) {
        Modifier.border(
            width = 1.dp,
            color = if (isHovered) myColors.onSurface / 0.35f else myColors.onSurface / 0.20f,
            shape = buttonShape,
        )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .height(28.dp)
            .clip(buttonShape)
            .background(bgColor, buttonShape)
            .then(borderModifier)
            .hoverable(interactionSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = myTextSizes.xs,
            fontWeight = if (style == DuplicateButtonStyle.Primary) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
