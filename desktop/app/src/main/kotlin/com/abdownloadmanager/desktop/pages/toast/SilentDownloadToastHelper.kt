package com.abdownloadmanager.desktop.pages.toast

import com.abdownloadmanager.desktop.SilentDownloadToastItem
import com.sun.jna.Native
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import ir.amirab.util.desktop.screen.applyUiScale
import java.awt.Dialog
import java.awt.Frame
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.geom.RoundRectangle2D
import kotlin.math.roundToInt

/**
 * 悬浮提示窗的视觉、布局、动画与倒计时常量。
 */
internal object SilentDownloadToastDefaults {
    const val CARD_WIDTH_DP = 348
    const val CARD_HEIGHT_DP = 106
    const val DUPLICATE_CARD_HEIGHT_DP = 138
    const val STACK_SPACING_DP = 10
    const val SCREEN_MARGIN_DP = 14
    const val SLIDE_IN_OFFSET_DP = 120
    const val SLIDE_OUT_OFFSET_DP = 96
    const val WIN11_CORNER_RADIUS_DP = 8f

    const val ENTER_DURATION_MS = 340
    const val ENTER_ALPHA_DURATION_MS = 170
    const val REPOSITION_DURATION_MS = 240
    const val EXIT_DURATION_MS = 220
    const val CLICK_EXIT_DURATION_MS = 150
    const val ANIMATION_FRAME_INTERVAL_MS = 8L

    const val DISPLAY_DURATION_MS = 3_000L
    const val HOVER_RESUME_MIN_REMAINING_MS = 700L
    const val COUNTDOWN_TICK_MS = 16L

    /** Windows 11 桌面窗口管理器属性常量 */
    const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
    const val DWMWCP_ROUND = 2
    const val DWMWA_BORDER_COLOR = 34
    const val DWMWA_COLOR_NONE = 0xFFFFFFFE.toInt()
}

internal data class WorkAreaBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

internal data class ToastWindowPlacement(
    val width: Int,
    val height: Int,
    val targetX: Int,
    val targetY: Int,
    val slideInOffset: Int,
    val slideOutOffset: Int,
) {
    val initialX: Int get() = targetX + slideInOffset
}

internal enum class ToastExitMode {
    None,
    Dismiss,
    Click,
}

internal data class ToastQueueEnqueueResult(
    val retained: List<SilentDownloadToastItem>,
    val evicted: List<SilentDownloadToastItem>,
)

/**
 * 向自绘回退通知队列追加卡片并控制最大容量（默认 4 张）：
 * 优先淘汰最旧的非定时常驻普通通知（!isPersistent），保护常驻重名选择卡片不被挤掉；
 * 仅当常驻卡片自身数量超出上限时，才淘汰最旧的常驻卡并在 evicted 中返回以便调用方清理并触发 Skip。
 */
internal fun enqueueToastWithCapacity(
    current: List<SilentDownloadToastItem>,
    incoming: SilentDownloadToastItem,
    maxSize: Int = 4,
): ToastQueueEnqueueResult {
    val safeMax = maxSize.coerceAtLeast(1)
    val base = if (incoming.duplicateDialogId != null) {
        current.filterNot { it.duplicateDialogId == incoming.duplicateDialogId }
    } else {
        current
    }
    val combined = (base + incoming).toMutableList()
    val evicted = mutableListOf<SilentDownloadToastItem>()
    while (combined.size > safeMax) {
        val nonPersistentIdx = combined.indexOfFirst { !it.isPersistent }
        val removeIdx = if (nonPersistentIdx >= 0) nonPersistentIdx else 0
        evicted += combined.removeAt(removeIdx)
    }
    return ToastQueueEnqueueResult(
        retained = combined,
        evicted = evicted,
    )
}

/**
 * 计算单张提示卡在屏幕工作区右下角的目标几何位置（单位：AWT 逻辑像素）。
 * [stackIndexFromBottom] 为 0 表示最底部卡片，向上递增堆叠。
 */
internal fun calculateToastWindowPlacement(
    workArea: WorkAreaBounds,
    stackIndexFromBottom: Int,
    uiScale: Float,
): ToastWindowPlacement {
    val safeIndex = stackIndexFromBottom.coerceAtLeast(0)
    val cardWidth = SilentDownloadToastDefaults.CARD_WIDTH_DP.applyUiScale(uiScale)
    val cardHeight = SilentDownloadToastDefaults.CARD_HEIGHT_DP.applyUiScale(uiScale)
    val spacing = SilentDownloadToastDefaults.STACK_SPACING_DP.applyUiScale(uiScale)
    val margin = SilentDownloadToastDefaults.SCREEN_MARGIN_DP.applyUiScale(uiScale)
    val slideInOffset = SilentDownloadToastDefaults.SLIDE_IN_OFFSET_DP.applyUiScale(uiScale)
    val slideOutOffset = SilentDownloadToastDefaults.SLIDE_OUT_OFFSET_DP.applyUiScale(uiScale)

    val targetX = (workArea.x + workArea.width - cardWidth - margin)
        .coerceAtLeast(workArea.x)
    val targetY = (workArea.y + workArea.height - margin - cardHeight - safeIndex * (cardHeight + spacing))
        .coerceAtLeast(workArea.y)

    return ToastWindowPlacement(
        width = cardWidth,
        height = cardHeight,
        targetX = targetX,
        targetY = targetY,
        slideInOffset = slideInOffset,
        slideOutOffset = slideOutOffset,
    )
}

/**
 * 为支持不同高度（如普通通知与常驻重名三按钮通知）的卡片列表计算从底向上的堆叠位置。
 */
internal fun calculateToastStackPlacements(
    workArea: WorkAreaBounds,
    cardHeightsDp: List<Int>,
    uiScale: Float,
): List<ToastWindowPlacement> {
    if (cardHeightsDp.isEmpty()) return emptyList()
    val cardWidth = SilentDownloadToastDefaults.CARD_WIDTH_DP.applyUiScale(uiScale)
    val spacing = SilentDownloadToastDefaults.STACK_SPACING_DP.applyUiScale(uiScale)
    val margin = SilentDownloadToastDefaults.SCREEN_MARGIN_DP.applyUiScale(uiScale)
    val slideInOffset = SilentDownloadToastDefaults.SLIDE_IN_OFFSET_DP.applyUiScale(uiScale)
    val slideOutOffset = SilentDownloadToastDefaults.SLIDE_OUT_OFFSET_DP.applyUiScale(uiScale)
    val targetX = (workArea.x + workArea.width - cardWidth - margin).coerceAtLeast(workArea.x)

    var bottomEdgeY = workArea.y + workArea.height - margin
    return cardHeightsDp.map { heightDp ->
        val cardHeight = heightDp.applyUiScale(uiScale)
        val targetY = (bottomEdgeY - cardHeight).coerceAtLeast(workArea.y)
        bottomEdgeY = targetY - spacing
        ToastWindowPlacement(
            width = cardWidth,
            height = cardHeight,
            targetX = targetX,
            targetY = targetY,
            slideInOffset = slideInOffset,
            slideOutOffset = slideOutOffset,
        )
    }
}

/**
 * 根据当前进/退场进度（0f~1f）计算窗口水平坐标，进场与退场使用各自对应的滑动距离。
 */
internal fun calculateAnimatedToastX(
    targetX: Int,
    progress: Float,
    exitMode: ToastExitMode,
    slideInOffset: Int,
    slideOutOffset: Int,
): Int {
    val clamped = progress.coerceIn(0f, 1f)
    val offset = if (exitMode == ToastExitMode.None) slideInOffset else slideOutOffset
    return targetX + ((1f - clamped) * offset).roundToInt()
}

/**
 * 提示卡停留倒计时状态计算（支持悬停暂停与移出后短缓冲，不重头计时）。
 */
internal object ToastCountdownLogic {
    fun advanceRemainingMs(remainingMs: Long, elapsedMs: Long): Long {
        if (remainingMs <= 0L) return 0L
        val safeElapsed = elapsedMs.coerceAtLeast(0L)
        return (remainingMs - safeElapsed).coerceAtLeast(0L)
    }

    fun resumeAfterHover(
        remainingMs: Long,
        minResumeMs: Long = SilentDownloadToastDefaults.HOVER_RESUME_MIN_REMAINING_MS,
    ): Long {
        if (remainingMs <= 0L) return 0L
        return remainingMs.coerceAtLeast(minResumeMs)
    }

    fun progressFraction(
        remainingMs: Long,
        totalDurationMs: Long = SilentDownloadToastDefaults.DISPLAY_DURATION_MS,
    ): Float {
        if (totalDurationMs <= 0L) return 0f
        return (remainingMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    }
}

internal enum class WindowsCornerApplyResult {
    /** Windows 11 原生 DWM 圆角与去灰框均生效 */
    DwmRounded,
    /** 非 Win11 或 DWM 不支持，回退至 AWT RoundRectangle2D 窗口裁切 */
    FallbackShape,
    /** 窗口尚未创建原生句柄，待显示后再试 */
    NotReady,
}

/**
 * 轻量 JNA Dwmapi 绑定，用于为无边框非透明窗口开启 Win11 原生抗锯齿圆角与去系统灰框。
 */
private interface ToastDwmapi : StdCallLibrary {
    fun DwmSetWindowAttribute(
        hwnd: WinDef.HWND,
        dwAttribute: Int,
        pvAttribute: IntByReference,
        cbAttribute: Int,
    ): Int

    companion object {
        val instance: ToastDwmapi? by lazy {
            runCatching { Native.load("dwmapi", ToastDwmapi::class.java) }.getOrNull()
        }
    }
}

/**
 * 抽象原生圆角策略，便于在跨平台/单元测试中验证 Win11 成功与 Win10 回退分支。
 */
internal fun interface WindowsDwmCornerApplier {
    /** 返回 true 表示 DWMWA_WINDOW_CORNER_PREFERENCE 设置成功（S_OK） */
    fun tryApplyNativeRoundCorners(): Boolean
}

internal fun resolveWindowsCornerStrategy(
    isDisplayable: Boolean,
    dwmApplier: WindowsDwmCornerApplier,
    applyFallbackShape: () -> Unit,
): WindowsCornerApplyResult {
    if (!isDisplayable) return WindowsCornerApplyResult.NotReady
    val dwmSucceeded = runCatching { dwmApplier.tryApplyNativeRoundCorners() }.getOrDefault(false)
    if (dwmSucceeded) {
        return WindowsCornerApplyResult.DwmRounded
    }
    runCatching { applyFallbackShape() }
    return WindowsCornerApplyResult.FallbackShape
}

/**
 * 为 Windows 无边框提示窗应用原生圆角（Win11 DWM 优先，Win10 自动回退 RoundRectangle2D）。
 * 返回清理回调，供 Compose DisposableEffect.onDispose 释放监听器。
 */
internal fun installWindowsToastCornerDecoration(
    window: Window,
    cornerRadiusLogicalPx: Double = SilentDownloadToastDefaults.WIN11_CORNER_RADIUS_DP.toDouble(),
): () -> Unit {
    val arcDiameter = cornerRadiusLogicalPx * 2.0
    var fallbackActive = false
    var dwmApplied = false

    fun isWindowUndecorated(): Boolean = when (window) {
        is Frame -> window.isUndecorated
        is Dialog -> window.isUndecorated
        else -> true
    }

    fun applyFallbackShape() {
        if (!isWindowUndecorated()) return
        val w = window.width
        val h = window.height
        if (w <= 0 || h <= 0) return
        runCatching {
            window.shape = RoundRectangle2D.Double(
                0.0,
                0.0,
                w.toDouble(),
                h.toDouble(),
                arcDiameter,
                arcDiameter,
            )
        }
    }

    fun tryApplyDwm(): Boolean {
        val dwmapi = ToastDwmapi.instance ?: return false
        val pointer = runCatching { Native.getComponentPointer(window) }.getOrNull() ?: return false
        val hwnd = WinDef.HWND(pointer)
        val cornerResult = dwmapi.DwmSetWindowAttribute(
            hwnd,
            SilentDownloadToastDefaults.DWMWA_WINDOW_CORNER_PREFERENCE,
            IntByReference(SilentDownloadToastDefaults.DWMWCP_ROUND),
            Int.SIZE_BYTES,
        )
        if (cornerResult != 0) {
            return false
        }
        // 隐藏系统默认的 1px 灰框，交由 Compose 内部主题描边统一渲染
        runCatching {
            dwmapi.DwmSetWindowAttribute(
                hwnd,
                SilentDownloadToastDefaults.DWMWA_BORDER_COLOR,
                IntByReference(SilentDownloadToastDefaults.DWMWA_COLOR_NONE),
                Int.SIZE_BYTES,
            )
        }
        return true
    }

    fun applyDecorationIfNeeded() {
        if (dwmApplied) return
        val result = resolveWindowsCornerStrategy(
            isDisplayable = window.isDisplayable,
            dwmApplier = WindowsDwmCornerApplier { tryApplyDwm() },
            applyFallbackShape = {
                fallbackActive = true
                applyFallbackShape()
            },
        )
        if (result == WindowsCornerApplyResult.DwmRounded) {
            dwmApplied = true
            fallbackActive = false
        }
    }

    val componentListener = object : ComponentAdapter() {
        override fun componentShown(e: ComponentEvent?) {
            applyDecorationIfNeeded()
            if (fallbackActive) {
                applyFallbackShape()
            }
        }

        override fun componentResized(e: ComponentEvent?) {
            if (!dwmApplied && !fallbackActive) {
                applyDecorationIfNeeded()
            } else if (fallbackActive) {
                applyFallbackShape()
            }
        }
    }

    val windowListener = object : WindowAdapter() {
        override fun windowOpened(e: WindowEvent?) {
            applyDecorationIfNeeded()
            if (fallbackActive) {
                applyFallbackShape()
            }
        }
    }

    window.addComponentListener(componentListener)
    window.addWindowListener(windowListener)
    // 如果窗口已具备原生句柄，立即生效，避免首帧闪过方角
    applyDecorationIfNeeded()

    return {
        window.removeComponentListener(componentListener)
        window.removeWindowListener(windowListener)
    }
}
