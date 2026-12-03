package com.abdownloadmanager.desktop.pages.toast

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch
import java.awt.GraphicsEnvironment
import javax.swing.RootPaneContainer
import kotlin.math.roundToInt

private val ToastEnterEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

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

    // 每张提示卡独占一个独立 Window，从屏幕右下角工作区向上堆叠，避免 Windows OpenGL 下多卡间隙渲染黑条
    toasts.forEachIndexed { index, toast ->
        key(toast.toastId) {
            val placement = remember(workArea, index, uiScale) {
                calculateToastWindowPlacement(
                    workArea = workArea,
                    stackIndexFromBottom = index,
                    uiScale = uiScale,
                )
            }
            SingleSilentDownloadToastWindow(
                toast = toast,
                placement = placement,
                uiScale = uiScale,
                onOpenDownload = {
                    appComponent.openDownloadDialog(toast.downloadId)
                    PlatformAppActivator.active()
                },
                onDismiss = {
                    appComponent.dismissSilentDownloadToast(toast.toastId)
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
    onDismiss: () -> Unit,
) {
    val isWindows = remember { Platform.isWindows() }
    val coroutineScope = rememberCoroutineScope()

    val windowState = rememberWindowState(
        position = WindowPosition(placement.initialX.dp, placement.targetY.dp),
        size = DpSize(placement.width.dp, placement.height.dp),
    )

    val appearProgress = remember(toast.toastId) { Animatable(0f) }
    val animatedY = remember(toast.toastId) { Animatable(placement.targetY.toFloat()) }
    var exitMode by remember(toast.toastId) { mutableStateOf(ToastExitMode.None) }

    val latestPlacement by rememberUpdatedState(placement)
    val latestOnOpenDownload by rememberUpdatedState(onOpenDownload)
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
            if (exitMode == ToastExitMode.None) {
                latestOnDismiss()
            }
        },
        state = windowState,
        decoration = WindowDecoration.Undecorated(),
        transparent = !isWindows,
        resizable = false,
        focusable = false,
        alwaysOnTop = true,
    ) {
        val surfaceAwtColor = myColors.surface.toAwtColor()

        // 统一将当前动画进度与纵坐标同步到原生 AWT Window，避免 X/Y 两个协程互相覆盖位置
        fun syncWindowTransform() {
            val currentPlacement = latestPlacement
            val progress = appearProgress.value.coerceIn(0f, 1f)
            val currentX = calculateAnimatedToastX(
                targetX = currentPlacement.targetX,
                progress = progress,
                exitMode = exitMode,
                slideInOffset = currentPlacement.slideInOffset,
                slideOutOffset = currentPlacement.slideOutOffset,
            )
            val currentY = animatedY.value.roundToInt()
            if (window.x != currentX || window.y != currentY) {
                window.setLocation(currentX, currentY)
            }
            if (window.isUndecorated) {
                runCatching { window.opacity = progress }
            }
        }

        fun startExit(mode: ToastExitMode, durationMs: Int, invokeOpenFirst: Boolean = false) {
            if (exitMode != ToastExitMode.None) return
            exitMode = mode
            if (invokeOpenFirst) {
                latestOnOpenDownload()
            }
            coroutineScope.launch {
                appearProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = durationMs,
                        easing = FastOutLinearInEasing,
                    ),
                ) {
                    syncWindowTransform()
                }
                latestOnDismiss()
            }
        }

        // 防首帧闪屏 + Windows 11 原生 DWM 圆角（Win10 自动回退 RoundRectangle2D）
        DisposableEffect(window, isWindows) {
            if (window.isUndecorated) {
                runCatching { window.opacity = 0f }
            }
            if (isWindows) {
                runCatching {
                    window.background = surfaceAwtColor
                    (window as? RootPaneContainer)?.contentPane?.background = surfaceAwtColor
                }
            }
            syncWindowTransform()
            val disposeDecoration = if (isWindows) {
                installWindowsToastCornerDecoration(window)
            } else {
                {}
            }
            onDispose {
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

        // 丝滑进场动画：260ms 淡入并从右侧轻滑入位
        LaunchedEffect(toast.toastId, window) {
            syncWindowTransform()
            appearProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = SilentDownloadToastDefaults.ENTER_DURATION_MS,
                    easing = ToastEnterEasing,
                ),
            ) {
                syncWindowTransform()
            }
        }

        // 堆叠补位平滑移动：下方卡片消失或新排布变化时 200ms 缓动滑落
        LaunchedEffect(placement.targetY, window) {
            if (animatedY.targetValue != placement.targetY.toFloat()) {
                animatedY.animateTo(
                    targetValue = placement.targetY.toFloat(),
                    animationSpec = tween(
                        durationMillis = SilentDownloadToastDefaults.REPOSITION_DURATION_MS,
                        easing = FastOutSlowInEasing,
                    ),
                ) {
                    syncWindowTransform()
                }
            }
        }

        // 工作区横向变化时保持右对齐
        LaunchedEffect(placement.targetX, window) {
            syncWindowTransform()
        }

        UiScaledContent {
            SilentDownloadToastCard(
                toast = toast,
                isWindows = isWindows,
                uiScale = uiScale,
                isExiting = exitMode != ToastExitMode.None,
                onClick = {
                    startExit(
                        mode = ToastExitMode.Click,
                        durationMs = SilentDownloadToastDefaults.CLICK_EXIT_DURATION_MS,
                        invokeOpenFirst = true,
                    )
                },
                onDismiss = {
                    startExit(
                        mode = ToastExitMode.Dismiss,
                        durationMs = SilentDownloadToastDefaults.EXIT_DURATION_MS,
                    )
                },
            )
        }
    }
}

@Composable
private fun SilentDownloadToastCard(
    toast: SilentDownloadToastItem,
    isWindows: Boolean,
    uiScale: Float,
    isExiting: Boolean,
    onClick: () -> Unit,
    onDismiss: () -> Unit,
) {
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

    // 3 秒停留倒计时：悬停暂停，移出继续剩余时间（不足 700ms 补齐至 700ms 缓冲）
    LaunchedEffect(toast.toastId, isHovered, isExiting) {
        if (isExiting) return@LaunchedEffect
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
    // Windows 上使用与 DWMWCP_ROUND（8 logical px）严丝合缝的圆角，消除黑角与锯齿
    val shape = if (isWindows) {
        val cornerDp = SilentDownloadToastDefaults.WIN11_CORNER_RADIUS_DP / uiScale.coerceAtLeast(0.5f)
        RoundedCornerShape(cornerDp.dp)
    } else {
        myShapes.defaultRounded
    }
    val borderColor = if (isHovered) myColors.primary else myColors.menuBorderColor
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

    Box(
        modifier = cardModifier
            .hoverable(cardInteractionSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                interactionSource = cardInteractionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 12.dp, end = 12.dp, top = 9.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MyIcon(
                    icon = if (isCompleted) MyIcons.check else MyIcons.download,
                    contentDescription = null,
                    tint = if (isCompleted) myColors.success else myColors.primary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = myStringResource(
                        if (isCompleted) {
                            Res.string.download_finish_toast_title
                        } else {
                            Res.string.download_start_toast_title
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
                WithContentAlpha(0.72f) {
                    Text(
                        text = "${myStringResource(Res.string.silent_download_toast_url_label)}: ${toast.downloadUrl}",
                        fontSize = myTextSizes.xs,
                        color = myColors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Text(
                text = myStringResource(Res.string.silent_download_toast_click_hint),
                fontSize = myTextSizes.xs,
                color = myColors.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // 底部贴边 2dp 精致倒计时进度条，随剩余停留时间平滑缩减，悬停时暂停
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
