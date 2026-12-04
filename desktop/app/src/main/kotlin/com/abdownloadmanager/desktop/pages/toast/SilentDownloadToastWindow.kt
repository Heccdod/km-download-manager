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
import com.abdownloadmanager.desktop.utils.FirstFrameSignal
import com.abdownloadmanager.desktop.utils.ForbiddenToastAction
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
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.GraphicsEnvironment
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.RootPaneContainer
import javax.swing.SwingUtilities

private class ToastPoolStateHolder(
    var value: ToastSlotPoolState = ToastSlotPoolState(),
)

private class ToastCornerHandleHolder(
    var handle: WindowsToastCornerDecorationHandle? = null,
)

private class ToastIdTracker(
    var lastToastId: String? = null,
)

@Composable
fun SilentDownloadToastWindow(appComponent: AppComponent) {
    val toasts by appComponent.silentDownloadToasts.collectAsState()

    // 仅在主窗口首帧完成后静默预热 1 个常驻隐藏槽位，绝不拖慢冷启动；若首帧前已有通知则立即按需建槽
    var warmedUp by remember { mutableStateOf(FirstFrameSignal.isDone()) }
    LaunchedEffect(Unit) {
        if (!warmedUp) {
            withTimeoutOrNull(8_000L) {
                FirstFrameSignal.awaitDone()
            }
            delay(200L)
            warmedUp = true
        }
    }

    val poolHolder = remember { ToastPoolStateHolder() }
    val poolState = remember(toasts, warmedUp) {
        reconcileToastSlotPool(
            current = poolHolder.value,
            activeToasts = toasts,
            warmedUp = warmedUp,
            maxSlots = SilentDownloadToastDefaults.MAX_TOAST_SLOTS,
        ).also { poolHolder.value = it }
    }
    if (poolState.slots.isEmpty()) return

    val uiScale = LocalUiScale.current
    val workArea = remember(toasts.size, uiScale, poolState.slots.size) {
        val rect = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        WorkAreaBounds(
            x = rect.x,
            y = rect.y,
            width = rect.width,
            height = rect.height,
        )
    }

    val placementsByToastId = remember(workArea, toasts, uiScale) {
        val heights = toasts.map { toast -> cardHeightDpFor(toast.kind) }
        val list = calculateToastStackPlacements(
            workArea = workArea,
            cardHeightsDp = heights,
            uiScale = uiScale,
        )
        buildMap(toasts.size) {
            toasts.forEachIndexed { index, item ->
                put(item.toastId, list[index])
            }
        }
    }
    val defaultIdlePlacement = remember(workArea, uiScale) {
        calculateToastWindowPlacement(
            workArea = workArea,
            stackIndexFromBottom = 0,
            uiScale = uiScale,
        )
    }

    // 固定按 slotIndex 常驻复用 1~4 个独立 Window（Windows 下 SW_HIDE 保留 HWND 与 Skiko WGL 上下文，复用零建窗开销）
    poolState.slots.forEach { slot ->
        key(slot.slotIndex) {
            val activeToast = slot.assignedToast
            val placement = activeToast?.let { placementsByToastId[it.toastId] } ?: defaultIdlePlacement
            PooledSilentDownloadToastWindow(
                toast = activeToast,
                placement = placement,
                uiScale = uiScale,
                onOpenDownload = { item ->
                    if (!item.isPersistent) {
                        appComponent.openDownloadDialog(item.downloadId)
                        PlatformAppActivator.active()
                    }
                },
                onDuplicateDecision = { item, action ->
                    appComponent.onDuplicateToastDecision(item, action)
                },
                onForbiddenAction = { item, action ->
                    appComponent.onForbiddenToastAction(item, action)
                },
                onDismiss = { item ->
                    when (item.kind) {
                        DownloadToastKind.DuplicatePrompt -> {
                            appComponent.onDuplicateToastDecision(item, DuplicateDownloadAction.Skip)
                        }

                        DownloadToastKind.ForbiddenPrompt -> {
                            appComponent.onForbiddenToastAction(item, ForbiddenToastAction.Ignore)
                        }

                        DownloadToastKind.Started,
                        DownloadToastKind.Completed -> {
                            appComponent.dismissSilentDownloadToast(item.toastId)
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun PooledSilentDownloadToastWindow(
    toast: SilentDownloadToastItem?,
    placement: ToastWindowPlacement,
    uiScale: Float,
    onOpenDownload: (SilentDownloadToastItem) -> Unit,
    onDuplicateDecision: (SilentDownloadToastItem, DuplicateDownloadAction) -> Unit,
    onForbiddenAction: (SilentDownloadToastItem, ForbiddenToastAction) -> Unit,
    onDismiss: (SilentDownloadToastItem) -> Unit,
) {
    val isWindows = remember { Platform.isWindows() }

    val windowState = rememberWindowState(
        position = WindowPosition(placement.initialX.dp, placement.targetY.dp),
        size = DpSize(placement.width.dp, placement.height.dp),
    )

    // Windows 上初始 visible=false，待 addNotify() 创建 HWND 并完成圆角与 LWA_ALPHA=0 后置 visible=true 完成一次 WGL 预热，
    // 此后空闲/激活均通过 Win32 SW_HIDE / SW_SHOWNOACTIVATE 瞬时切换，保留 HWND 与 WGL 上下文不销毁；
    // 非 Windows 平台直接按 toast != null 控制窗口显隐。
    var isWindowVisible by remember { mutableStateOf(if (isWindows) false else toast != null) }
    // 将退场状态保留为 State 对象传入子组件内部读取，避免点击/退场时触发外层 Window 重组引发位置回写微抖
    val isExitingState = remember { mutableStateOf(false) }

    val latestToast by rememberUpdatedState(toast)
    val latestPlacement by rememberUpdatedState(placement)
    val latestOnOpenDownload by rememberUpdatedState(onOpenDownload)
    val latestOnDuplicateDecision by rememberUpdatedState(onDuplicateDecision)
    val latestOnForbiddenAction by rememberUpdatedState(onForbiddenAction)
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    // 在 Windows 上关闭 transparent 以彻底规避 OpenGL 无法 per-pixel alpha 混合造成的纯黑边框与黑角
    Window(
        onCloseRequest = {
            val active = latestToast
            if (active != null && !isExitingState.value) {
                latestOnDismiss(active)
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
        val cornerHandleHolder = remember(window) { ToastCornerHandleHolder() }
        val toastIdTracker = remember(window) { ToastIdTracker() }

        val animator = remember(window, isWindows) {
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

        fun syncWindowSizeIfNeeded(target: ToastWindowPlacement) {
            val targetSize = DpSize(target.width.dp, target.height.dp)
            if (windowState.size != targetSize) {
                windowState.size = targetSize
            }
            if (isWindows && window.isDisplayable) {
                runCatching {
                    if (window.width != target.width || window.height != target.height) {
                        window.setSize(target.width, target.height)
                        window.validate()
                    }
                    cornerHandleHolder.handle?.refresh()
                }
            }
        }

        fun startExit(
            activeToast: SilentDownloadToastItem,
            durationMs: Int,
            invokeOpenFirst: Boolean = false,
            duplicateAction: DuplicateDownloadAction? = null,
            forbiddenAction: ForbiddenToastAction? = null,
        ) {
            if (isExitingState.value) return
            isExitingState.value = true
            if (invokeOpenFirst) {
                latestOnOpenDownload(activeToast)
            }
            animator.startExit(durationMs = durationMs) {
                when {
                    duplicateAction != null -> latestOnDuplicateDecision(activeToast, duplicateAction)
                    forbiddenAction != null -> latestOnForbiddenAction(activeToast, forbiddenAction)
                    else -> latestOnDismiss(activeToast)
                }
            }
        }

        // 槽位生命周期初始化：Windows 上完成一次隐形（LWA_ALPHA=0）HWND + DWM 圆角 + WGL 预热，空闲即 SW_HIDE 待命
        DisposableEffect(window, isWindows, animator) {
            if (isWindows) {
                runCatching {
                    window.background = surfaceAwtColor
                    (window as? RootPaneContainer)?.contentPane?.background = surfaceAwtColor
                    if (!window.isDisplayable) {
                        window.addNotify()
                    }
                }
            }
            val cornerHandle = if (isWindows) {
                installWindowsToastCornerDecoration(window).also {
                    cornerHandleHolder.handle = it
                }
            } else {
                null
            }

            fun onNativeWindowShown() {
                if (latestToast != null) {
                    animator.showAndStartEntrance()
                } else if (isWindows) {
                    // 延后一个 EDT 轮次确保 Skiko 完成首帧 WGL 上下文初始化后再 SW_HIDE（全程 LWA_ALPHA=0 不可见）
                    SwingUtilities.invokeLater {
                        if (latestToast == null) {
                            animator.hideToIdle()
                        }
                    }
                }
            }

            val lifecycleComponentListener = object : ComponentAdapter() {
                override fun componentShown(e: ComponentEvent?) {
                    onNativeWindowShown()
                }
            }
            val lifecycleWindowListener = object : WindowAdapter() {
                override fun windowOpened(e: WindowEvent?) {
                    onNativeWindowShown()
                }
            }

            window.addComponentListener(lifecycleComponentListener)
            window.addWindowListener(lifecycleWindowListener)

            if (isWindows) {
                if (window.isDisplayable) {
                    animator.prepareForToast(latestPlacement)
                    if (!isWindowVisible) {
                        isWindowVisible = true
                    }
                    if (window.isVisible) {
                        onNativeWindowShown()
                    }
                } else if (!isWindowVisible) {
                    isWindowVisible = true
                }
            } else if (latestToast != null) {
                animator.prepareForToast(latestPlacement)
                isWindowVisible = true
                if (window.isVisible) {
                    animator.showAndStartEntrance()
                }
            }

            onDispose {
                window.removeComponentListener(lifecycleComponentListener)
                window.removeWindowListener(lifecycleWindowListener)
                animator.dispose()
                cornerHandle?.dispose()
                cornerHandleHolder.handle = null
            }
        }

        // 槽位分配切换：空闲 -> SW_HIDE（0% CPU，保留 WGL）；新卡片到达 -> 同步尺寸/圆角 + SetWindowPos + SW_SHOWNOACTIVATE 瞬时滑入
        LaunchedEffect(toast?.toastId, window, animator, isWindows) {
            val activeToast = toast
            if (activeToast == null) {
                toastIdTracker.lastToastId = null
                isExitingState.value = false
                if (isWindows) {
                    animator.hideToIdle()
                } else {
                    animator.hideToIdle()
                    isWindowVisible = false
                }
                return@LaunchedEffect
            }
            toastIdTracker.lastToastId = activeToast.toastId
            isExitingState.value = false
            val targetPlacement = latestPlacement
            animator.prepareForToast(targetPlacement)
            syncWindowSizeIfNeeded(targetPlacement)
            if (isWindows && window.isDisplayable) {
                runCatching { window.repaint() }
            }
            if (!isWindowVisible) {
                isWindowVisible = true
            }
            if (window.isVisible) {
                animator.showAndStartEntrance()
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

        // 活跃卡片的尺寸变化（如运行时调整 UI 缩放）同步更新物理窗口尺寸与 Win10 回退圆角
        LaunchedEffect(toast?.toastId, placement.width, placement.height, animator) {
            if (toast == null) return@LaunchedEffect
            syncWindowSizeIfNeeded(placement)
            animator.updateHorizontalPlacement(placement)
        }

        // 同一张活跃卡片在堆叠补位时经 120Hz DWM 管线 240ms 丝滑滑落
        LaunchedEffect(toast?.toastId, placement.targetY, animator) {
            val activeToast = toast ?: return@LaunchedEffect
            if (toastIdTracker.lastToastId == activeToast.toastId) {
                animator.animateToY(placement.targetY)
            }
        }

        // 工作区横向变化时保持右对齐
        LaunchedEffect(toast?.toastId, placement.targetX, placement.slideInOffset, placement.slideOutOffset, animator) {
            if (toast != null) {
                animator.updateHorizontalPlacement(placement)
            }
        }

        UiScaledContent {
            if (toast == null) {
                // 空闲隐藏槽位仅保持极简背景占位，零倒计时、零悬停监听、零 CPU 开销
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(myColors.surface),
                )
            } else {
                key(toast.toastId) {
                    SilentDownloadToastCard(
                        toast = toast,
                        isWindows = isWindows,
                        uiScale = uiScale,
                        isExitingState = isExitingState,
                        onClick = {
                            if (!toast.isPersistent) {
                                startExit(
                                    activeToast = toast,
                                    durationMs = SilentDownloadToastDefaults.CLICK_EXIT_DURATION_MS,
                                    invokeOpenFirst = true,
                                )
                            }
                        },
                        onDuplicateDecision = { action ->
                            startExit(
                                activeToast = toast,
                                durationMs = SilentDownloadToastDefaults.CLICK_EXIT_DURATION_MS,
                                duplicateAction = action,
                            )
                        },
                        onForbiddenAction = { action ->
                            startExit(
                                activeToast = toast,
                                durationMs = SilentDownloadToastDefaults.CLICK_EXIT_DURATION_MS,
                                forbiddenAction = action,
                            )
                        },
                        onDismiss = {
                            startExit(
                                activeToast = toast,
                                durationMs = SilentDownloadToastDefaults.EXIT_DURATION_MS,
                            )
                        },
                    )
                }
            }
        }
    }
}

private enum class ToastActionButtonStyle {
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
    onForbiddenAction: (ForbiddenToastAction) -> Unit,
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

    // 普通通知 3 秒停留倒计时；常驻操作通知（重名选择 / 403 交回浏览器）不倒计时，等待用户点击按钮或关闭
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
    val isForbiddenPrompt = toast.kind == DownloadToastKind.ForbiddenPrompt
    // Windows 上使用与 DWMWCP_ROUND（8 logical px）严丝合缝的圆角，消除黑角与锯齿
    val shape = if (isWindows) {
        val cornerDp = SilentDownloadToastDefaults.WIN11_CORNER_RADIUS_DP / uiScale.coerceAtLeast(0.5f)
        RoundedCornerShape(cornerDp.dp)
    } else {
        myShapes.defaultRounded
    }
    val borderColor = when {
        isForbiddenPrompt -> if (isHovered) myColors.error else myColors.error / 0.55f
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

    val interactiveCardModifier = if (toast.isPersistent) {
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
                        DownloadToastKind.ForbiddenPrompt -> MyIcons.info
                        DownloadToastKind.Started -> MyIcons.download
                    },
                    contentDescription = null,
                    tint = when (toast.kind) {
                        DownloadToastKind.Completed -> myColors.success
                        DownloadToastKind.DuplicatePrompt -> myColors.warning
                        DownloadToastKind.ForbiddenPrompt -> myColors.error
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
                            DownloadToastKind.ForbiddenPrompt -> Res.string.forbidden_download_toast_title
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
                val secondaryText = when {
                    isForbiddenPrompt -> {
                        val displaySite = toast.siteHost?.takeIf { it.isNotBlank() } ?: toast.downloadUrl
                        "${myStringResource(Res.string.forbidden_download_toast_site_label)}: $displaySite"
                    }

                    isDuplicatePrompt && !toast.saveFolder.isNullOrBlank() -> {
                        "${myStringResource(Res.string.location)}: ${toast.saveFolder}"
                    }

                    else -> {
                        "${myStringResource(Res.string.silent_download_toast_url_label)}: ${toast.downloadUrl}"
                    }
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
                if (isForbiddenPrompt) {
                    WithContentAlpha(0.62f) {
                        Text(
                            text = myStringResource(Res.string.forbidden_download_toast_hint),
                            fontSize = myTextSizes.xs,
                            color = myColors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            when (toast.kind) {
                DownloadToastKind.DuplicatePrompt -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ToastCardActionButton(
                            text = myStringResource(Res.string.duplicate_download_action_overwrite),
                            style = ToastActionButtonStyle.Primary,
                            modifier = Modifier.weight(1f),
                            onClick = { onDuplicateDecision(DuplicateDownloadAction.Overwrite) },
                        )
                        ToastCardActionButton(
                            text = myStringResource(Res.string.duplicate_download_action_new_file),
                            style = ToastActionButtonStyle.Secondary,
                            modifier = Modifier.weight(1f),
                            onClick = { onDuplicateDecision(DuplicateDownloadAction.AddNumbered) },
                        )
                        ToastCardActionButton(
                            text = myStringResource(Res.string.duplicate_download_action_skip),
                            style = ToastActionButtonStyle.Outlined,
                            modifier = Modifier.weight(1f),
                            onClick = { onDuplicateDecision(DuplicateDownloadAction.Skip) },
                        )
                    }
                }

                DownloadToastKind.ForbiddenPrompt -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ToastCardActionButton(
                            text = myStringResource(Res.string.forbidden_download_action_handoff_and_disable),
                            style = ToastActionButtonStyle.Primary,
                            modifier = Modifier.weight(1.75f),
                            onClick = { onForbiddenAction(ForbiddenToastAction.HandoffAndDisableAutoCapture) },
                        )
                        ToastCardActionButton(
                            text = myStringResource(Res.string.forbidden_download_action_handoff_only),
                            style = ToastActionButtonStyle.Secondary,
                            modifier = Modifier.weight(1.25f),
                            onClick = { onForbiddenAction(ForbiddenToastAction.HandoffOnly) },
                        )
                        ToastCardActionButton(
                            text = myStringResource(Res.string.forbidden_download_action_ignore),
                            style = ToastActionButtonStyle.Outlined,
                            modifier = Modifier.weight(0.75f),
                            onClick = { onForbiddenAction(ForbiddenToastAction.Ignore) },
                        )
                    }
                }

                DownloadToastKind.Started,
                DownloadToastKind.Completed -> {
                    Text(
                        text = myStringResource(Res.string.silent_download_toast_click_hint),
                        fontSize = myTextSizes.xs,
                        color = myColors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 普通通知底部贴边 2dp 精致倒计时进度条；常驻操作通知不显示倒计时
        if (!toast.isPersistent) {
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
private fun ToastCardActionButton(
    text: String,
    style: ToastActionButtonStyle,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val buttonShape = RoundedCornerShape(6.dp)
    val bgColor = when (style) {
        ToastActionButtonStyle.Primary -> if (isHovered) myColors.primary / 0.88f else myColors.primary
        ToastActionButtonStyle.Secondary -> if (isHovered) myColors.onSurface / 0.16f else myColors.onSurface / 0.10f
        ToastActionButtonStyle.Outlined -> if (isHovered) myColors.onSurface / 0.08f else Color.Transparent
    }
    val textColor = when (style) {
        ToastActionButtonStyle.Primary -> myColors.onPrimary
        ToastActionButtonStyle.Secondary -> myColors.onSurface
        ToastActionButtonStyle.Outlined -> if (isHovered) myColors.onSurface else myColors.onSurface / 0.82f
    }
    val borderModifier = if (style == ToastActionButtonStyle.Outlined) {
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
            )
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = myTextSizes.xs,
            fontWeight = if (style == ToastActionButtonStyle.Primary) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
