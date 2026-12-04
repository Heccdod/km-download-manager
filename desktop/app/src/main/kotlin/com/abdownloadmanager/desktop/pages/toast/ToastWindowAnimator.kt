package com.abdownloadmanager.desktop.pages.toast

import com.sun.jna.Native
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.win32.StdCallLibrary
import java.awt.Dialog
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Window
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 纯 Kotlin 三次贝塞尔缓动曲线求解器，零 Compose 依赖，供 Windows 120Hz DWM 直通与跨平台降级共享。
 */
internal class ToastCubicBezier(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
) {
    private val ax = 3f * x1 - 3f * x2 + 1f
    private val bx = 3f * x2 - 6f * x1
    private val cx = 3f * x1

    private val ay = 3f * y1 - 3f * y2 + 1f
    private val by = 3f * y2 - 6f * y1
    private val cy = 3f * y1

    private fun sampleX(u: Float): Float = ((ax * u + bx) * u + cx) * u
    private fun sampleY(u: Float): Float = ((ay * u + by) * u + cy) * u
    private fun sampleDerivativeX(u: Float): Float = (3f * ax * u + 2f * bx) * u + cx

    fun transform(fraction: Float): Float {
        if (fraction <= 0f) return 0f
        if (fraction >= 1f) return 1f
        // 先用牛顿迭代快速收敛
        var u = fraction
        repeat(8) {
            val err = sampleX(u) - fraction
            if (abs(err) < 1e-6f) {
                return sampleY(u)
            }
            val d = sampleDerivativeX(u)
            if (abs(d) < 1e-6f) {
                return@repeat
            }
            val next = (u - err / d).coerceIn(0f, 1f)
            if (abs(next - u) < 1e-6f) {
                u = next
                return sampleY(u)
            }
            u = next
        }
        // 牛顿迭代不收敛时退化为二分法，保证严格单调高精度收敛
        var lo = 0f
        var hi = 1f
        u = fraction
        repeat(24) {
            val x = sampleX(u)
            if (abs(x - fraction) < 1e-6f) {
                return sampleY(u)
            }
            if (x < fraction) {
                lo = u
            } else {
                hi = u
            }
            u = (lo + hi) * 0.5f
        }
        return sampleY(u)
    }
}

/**
 * Windows 11 Fluent Design 官方通知动效曲线。
 */
internal object ToastMotionEasings {
    /** WinUI 3 EntranceThemeTransition：迅捷起步、丝滑指数减速落位 */
    val Entrance = ToastCubicBezier(0.1f, 0.9f, 0.2f, 1.0f)

    /** 轻快向右滑出并淡出 */
    val Exit = ToastCubicBezier(0.7f, 0.0f, 1.0f, 0.5f)

    /** 下方卡片消失后的堆叠平滑补位曲线 */
    val Reposition = ToastCubicBezier(0.1f, 0.9f, 0.2f, 1.0f)
}

/**
 * 将 AWT 逻辑像素坐标换算为 Win32 SetWindowPos 所需的物理像素坐标，
 * 精确兼容 100%/125%/150%/175%/200% DPI 缩放及多屏原点偏移。
 */
internal fun logicalToPhysicalCoordinates(
    logicalX: Float,
    logicalY: Float,
    scaleX: Double,
    scaleY: Double,
    originOffsetPhysicalX: Int = 0,
    originOffsetPhysicalY: Int = 0,
): Pair<Int, Int> {
    val sx = if (scaleX.isFinite() && scaleX > 0.0) scaleX else 1.0
    val sy = if (scaleY.isFinite() && scaleY > 0.0) scaleY else 1.0
    val physX = originOffsetPhysicalX + (logicalX * sx).roundToInt()
    val physY = originOffsetPhysicalY + (logicalY * sy).roundToInt()
    return physX to physY
}

internal fun alphaToWin32Byte(alpha: Float): Int {
    return (alpha.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
}

internal data class ToastMotionSample(
    val x: Float,
    val y: Float,
    val alpha: Float,
    val isActive: Boolean,
    val exitCompleted: Boolean,
)

/**
 * 提示窗独立双轴运动时间线（确定性纯函数状态机，便于单测验证任意时刻的位移与透明度）。
 * - X 与 Alpha 控制进场（340ms 滑入 / 前 170ms 淡入）和退场（220ms 常规 / 150ms 点击）；
 * - Y 独立控制堆叠补位（240ms），与进/退场互不冲突且无跳变。
 */
internal class ToastMotionTimeline(
    initialTargetX: Int,
    initialTargetY: Int,
    initialSlideInOffset: Int,
    initialSlideOutOffset: Int,
) {
    private enum class Phase {
        InitialHidden,
        Entering,
        Settled,
        Exiting,
        Exited,
    }

    private var phase: Phase = Phase.InitialHidden
    private var targetX: Float = initialTargetX.toFloat()
    private var slideInOffset: Float = initialSlideInOffset.toFloat()
    private var slideOutOffset: Float = initialSlideOutOffset.toFloat()

    private var currentX: Float = targetX + slideInOffset
    private var currentAlpha: Float = 0f

    private var phaseStartNanos: Long = 0L
    private var exitStartX: Float = targetX
    private var exitStartAlpha: Float = 1f
    private var exitDurationNanos: Long = SilentDownloadToastDefaults.EXIT_DURATION_MS * 1_000_000L

    private var currentY: Float = initialTargetY.toFloat()
    private var startY: Float = initialTargetY.toFloat()
    private var targetY: Float = initialTargetY.toFloat()
    private var yStartNanos: Long = 0L
    private var yDurationNanos: Long = SilentDownloadToastDefaults.REPOSITION_DURATION_MS * 1_000_000L
    private var yAnimating: Boolean = false

    val isAnimating: Boolean
        get() = phase == Phase.Entering || phase == Phase.Exiting || yAnimating

    /**
     * 槽位复用前重置时间线到新的目标几何与初始隐藏态（右侧偏移、透明度 0、无残留补位动画）。
     */
    fun resetForPlacement(placement: ToastWindowPlacement) {
        phase = Phase.InitialHidden
        targetX = placement.targetX.toFloat()
        slideInOffset = placement.slideInOffset.toFloat()
        slideOutOffset = placement.slideOutOffset.toFloat()
        currentX = targetX + slideInOffset
        currentAlpha = 0f
        phaseStartNanos = 0L
        exitStartX = targetX
        exitStartAlpha = 1f

        currentY = placement.targetY.toFloat()
        startY = currentY
        targetY = currentY
        yStartNanos = 0L
        yAnimating = false
    }

    /**
     * 槽位进入空闲隐藏态时重置为静止零透明度。
     */
    fun resetToHiddenIdle() {
        phase = Phase.InitialHidden
        currentX = targetX + slideInOffset
        currentAlpha = 0f
        yAnimating = false
    }

    fun startEntrance(nowNanos: Long) {
        if (phase != Phase.InitialHidden) return
        phase = Phase.Entering
        phaseStartNanos = nowNanos
        currentX = targetX + slideInOffset
        currentAlpha = 0f
    }

    fun startExit(
        nowNanos: Long,
        durationMs: Int,
    ) {
        if (phase == Phase.Exiting || phase == Phase.Exited) return
        // 先采样当前真实位置与透明度，即使在进场中途关闭也绝不跳帧
        if (phase == Phase.Entering) {
            sample(nowNanos)
        }
        phase = Phase.Exiting
        phaseStartNanos = nowNanos
        exitStartX = currentX
        exitStartAlpha = currentAlpha
        exitDurationNanos = durationMs.coerceAtLeast(1) * 1_000_000L
    }

    fun animateToY(
        newTargetY: Int,
        nowNanos: Long,
        durationMs: Int = SilentDownloadToastDefaults.REPOSITION_DURATION_MS,
    ): Boolean {
        val nextY = newTargetY.toFloat()
        if (abs(targetY - nextY) < 0.5f) return false
        if (yAnimating) {
            updateY(nowNanos)
        }
        startY = currentY
        targetY = nextY
        yStartNanos = nowNanos
        yDurationNanos = durationMs.coerceAtLeast(1) * 1_000_000L
        yAnimating = true
        return true
    }

    fun updateHorizontalPlacement(
        newTargetX: Int,
        newSlideInOffset: Int,
        newSlideOutOffset: Int,
    ) {
        targetX = newTargetX.toFloat()
        slideInOffset = newSlideInOffset.toFloat()
        slideOutOffset = newSlideOutOffset.toFloat()
        when (phase) {
            Phase.InitialHidden -> currentX = targetX + slideInOffset
            Phase.Settled -> currentX = targetX
            else -> Unit
        }
    }

    private fun updateY(nowNanos: Long) {
        if (!yAnimating) return
        val elapsedNanos = (nowNanos - yStartNanos).coerceAtLeast(0L)
        val fraction = (elapsedNanos.toDouble() / yDurationNanos.toDouble()).toFloat().coerceIn(0f, 1f)
        val eased = ToastMotionEasings.Reposition.transform(fraction)
        currentY = startY + (targetY - startY) * eased
        if (fraction >= 1f) {
            currentY = targetY
            yAnimating = false
        }
    }

    fun sample(nowNanos: Long): ToastMotionSample {
        updateY(nowNanos)
        var exitCompleted = false
        when (phase) {
            Phase.InitialHidden -> {
                currentX = targetX + slideInOffset
                currentAlpha = 0f
            }

            Phase.Entering -> {
                val elapsedNanos = (nowNanos - phaseStartNanos).coerceAtLeast(0L)
                val posDurationNanos = SilentDownloadToastDefaults.ENTER_DURATION_MS * 1_000_000.0
                val alphaDurationNanos = SilentDownloadToastDefaults.ENTER_ALPHA_DURATION_MS * 1_000_000.0

                val posFraction = (elapsedNanos / posDurationNanos).toFloat().coerceIn(0f, 1f)
                val posProgress = ToastMotionEasings.Entrance.transform(posFraction)
                currentX = targetX + (1f - posProgress) * slideInOffset

                val alphaFraction = (elapsedNanos / alphaDurationNanos).toFloat().coerceIn(0f, 1f)
                currentAlpha = ToastMotionEasings.Entrance.transform(alphaFraction).coerceIn(0f, 1f)

                if (posFraction >= 1f && alphaFraction >= 1f) {
                    currentX = targetX
                    currentAlpha = 1f
                    phase = Phase.Settled
                }
            }

            Phase.Settled -> {
                currentX = targetX
                currentAlpha = 1f
            }

            Phase.Exiting -> {
                val elapsedNanos = (nowNanos - phaseStartNanos).coerceAtLeast(0L)
                val exitFraction = (elapsedNanos.toDouble() / exitDurationNanos.toDouble()).toFloat().coerceIn(0f, 1f)
                val exitProgress = ToastMotionEasings.Exit.transform(exitFraction)
                val exitEndX = targetX + slideOutOffset
                currentX = exitStartX + (exitEndX - exitStartX) * exitProgress
                currentAlpha = (exitStartAlpha * (1f - exitProgress)).coerceIn(0f, 1f)
                if (exitFraction >= 1f) {
                    currentX = exitEndX
                    currentAlpha = 0f
                    phase = Phase.Exited
                    exitCompleted = true
                }
            }

            Phase.Exited -> {
                currentX = targetX + slideOutOffset
                currentAlpha = 0f
            }
        }
        return ToastMotionSample(
            x = currentX,
            y = currentY,
            alpha = currentAlpha,
            isActive = isAnimating,
            exitCompleted = exitCompleted,
        )
    }
}

/**
 * 窗口位姿与透明度渲染驱动抽象：Windows 走 Win32 DWM 硬件直通，macOS/Linux 降级至 AWT。
 */
internal interface ToastWindowDriver {
    fun applyFrame(logicalX: Float, logicalY: Float, alpha: Float): Boolean
    fun applyBounds(
        logicalX: Float,
        logicalY: Float,
        logicalWidth: Int,
        logicalHeight: Int,
        alpha: Float,
    ): Boolean = applyFrame(logicalX, logicalY, alpha)
    fun showNoActivate(): Boolean = true
    fun hideWindow(): Boolean = true
    fun dispose()
}

private interface ToastUser32 : StdCallLibrary {
    fun SetWindowPos(
        hWnd: WinDef.HWND,
        hWndInsertAfter: WinDef.HWND?,
        x: Int,
        y: Int,
        cx: Int,
        cy: Int,
        uFlags: Int,
    ): Boolean

    fun ShowWindow(
        hWnd: WinDef.HWND,
        nCmdShow: Int,
    ): Boolean

    fun GetWindowLongW(
        hWnd: WinDef.HWND,
        nIndex: Int,
    ): Int

    fun SetWindowLongW(
        hWnd: WinDef.HWND,
        nIndex: Int,
        dwNewLong: Int,
    ): Int

    fun SetLayeredWindowAttributes(
        hwnd: WinDef.HWND,
        crKey: Int,
        bAlpha: Byte,
        dwFlags: Int,
    ): Boolean

    companion object {
        const val GWL_EXSTYLE = -20
        const val WS_EX_LAYERED = 0x00080000
        const val LWA_ALPHA = 0x00000002

        const val SW_HIDE = 0
        const val SW_SHOWNOACTIVATE = 4

        const val SWP_NOSIZE = 0x0001
        const val SWP_NOZORDER = 0x0004
        const val SWP_NOACTIVATE = 0x0010
        const val SWP_NOOWNERZORDER = 0x0200
        const val SWP_MOVE_ONLY_FLAGS = SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE or SWP_NOOWNERZORDER
        const val SWP_MOVE_AND_RESIZE_FLAGS = SWP_NOZORDER or SWP_NOACTIVATE or SWP_NOOWNERZORDER

        val instance: ToastUser32? by lazy {
            runCatching { Native.load("user32", ToastUser32::class.java) }.getOrNull()
        }
    }
}

/**
 * Windows 硬件 DWM 直通驱动：
 * 绕开 AWT setLocation/opacity -> Compose WindowState 重组反馈循环，
 * 直接通过 SetWindowPos + SetLayeredWindowAttributes + ShowWindow(SW_HIDE/SW_SHOWNOACTIVATE)
 * 驱动 DWM 合成器实现 120fps 丝滑动画与常驻槽位零闪现复用（保留 HWND 与 Skiko WGL 上下文不销毁）。
 * 缩放基准统一取自与 maximumWindowBounds 一致的主屏 defaultTransform（主屏物理原点恒为 0,0），
 * 杜绝卡片右移伸出主屏边界进入异构 DPI 副屏时的坐标突跳。
 */
internal class WindowsDwmToastWindowDriver(
    private val window: Window,
) : ToastWindowDriver {
    @Volatile
    private var hwnd: WinDef.HWND? = null
    private var layeredStylePrepared = false

    private var lastPhysX = Int.MIN_VALUE
    private var lastPhysY = Int.MIN_VALUE
    private var lastPhysW = Int.MIN_VALUE
    private var lastPhysH = Int.MIN_VALUE
    private var lastAlphaByte = -1

    private fun ensureHwnd(): WinDef.HWND? {
        if (!window.isDisplayable) return null
        hwnd?.let { return it }
        val pointer = runCatching { Native.getComponentPointer(window) }.getOrNull() ?: return null
        val resolved = WinDef.HWND(pointer)
        hwnd = resolved
        return resolved
    }

    private fun ensureLayeredStyle(user32: ToastUser32, targetHwnd: WinDef.HWND) {
        if (layeredStylePrepared) return
        val exStyle = runCatching {
            user32.GetWindowLongW(targetHwnd, ToastUser32.GWL_EXSTYLE)
        }.getOrDefault(0)
        if ((exStyle and ToastUser32.WS_EX_LAYERED) == 0) {
            runCatching {
                user32.SetWindowLongW(
                    targetHwnd,
                    ToastUser32.GWL_EXSTYLE,
                    exStyle or ToastUser32.WS_EX_LAYERED,
                )
            }
        }
        layeredStylePrepared = true
    }

    private fun resolvePrimaryMonitorScale(): Pair<Double, Double> {
        return runCatching {
            val transform = GraphicsEnvironment
                .getLocalGraphicsEnvironment()
                .defaultScreenDevice
                .defaultConfiguration
                .defaultTransform
            val scaleX = transform.scaleX.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            val scaleY = transform.scaleY.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            scaleX to scaleY
        }.getOrDefault(1.0 to 1.0)
    }

    override fun applyFrame(logicalX: Float, logicalY: Float, alpha: Float): Boolean {
        return runCatching {
            if (!window.isDisplayable) return@runCatching false
            val user32 = ToastUser32.instance ?: return@runCatching false
            val targetHwnd = ensureHwnd() ?: return@runCatching false
            ensureLayeredStyle(user32, targetHwnd)

            val (scaleX, scaleY) = resolvePrimaryMonitorScale()
            val (physX, physY) = logicalToPhysicalCoordinates(
                logicalX = logicalX,
                logicalY = logicalY,
                scaleX = scaleX,
                scaleY = scaleY,
                originOffsetPhysicalX = 0,
                originOffsetPhysicalY = 0,
            )
            val alphaByte = alphaToWin32Byte(alpha)

            if (physX != lastPhysX || physY != lastPhysY) {
                runCatching {
                    user32.SetWindowPos(
                        targetHwnd,
                        null,
                        physX,
                        physY,
                        0,
                        0,
                        ToastUser32.SWP_MOVE_ONLY_FLAGS,
                    )
                }
                lastPhysX = physX
                lastPhysY = physY
            }
            if (alphaByte != lastAlphaByte) {
                runCatching {
                    user32.SetLayeredWindowAttributes(
                        targetHwnd,
                        0,
                        alphaByte.toByte(),
                        ToastUser32.LWA_ALPHA,
                    )
                }
                lastAlphaByte = alphaByte
            }
            true
        }.getOrDefault(false)
    }

    override fun applyBounds(
        logicalX: Float,
        logicalY: Float,
        logicalWidth: Int,
        logicalHeight: Int,
        alpha: Float,
    ): Boolean {
        return runCatching {
            if (!window.isDisplayable) return@runCatching false
            val user32 = ToastUser32.instance ?: return@runCatching false
            val targetHwnd = ensureHwnd() ?: return@runCatching false
            ensureLayeredStyle(user32, targetHwnd)

            val (scaleX, scaleY) = resolvePrimaryMonitorScale()
            val (physX, physY) = logicalToPhysicalCoordinates(
                logicalX = logicalX,
                logicalY = logicalY,
                scaleX = scaleX,
                scaleY = scaleY,
                originOffsetPhysicalX = 0,
                originOffsetPhysicalY = 0,
            )
            val (physW, physH) = logicalToPhysicalCoordinates(
                logicalX = logicalWidth.coerceAtLeast(1).toFloat(),
                logicalY = logicalHeight.coerceAtLeast(1).toFloat(),
                scaleX = scaleX,
                scaleY = scaleY,
                originOffsetPhysicalX = 0,
                originOffsetPhysicalY = 0,
            )
            val alphaByte = alphaToWin32Byte(alpha)
            val shouldApplyAlphaFirst = alphaByte != lastAlphaByte && (alphaByte == 0 || alphaByte < lastAlphaByte)
            if (shouldApplyAlphaFirst) {
                runCatching {
                    user32.SetLayeredWindowAttributes(
                        targetHwnd,
                        0,
                        alphaByte.toByte(),
                        ToastUser32.LWA_ALPHA,
                    )
                }
                lastAlphaByte = alphaByte
            }

            val sizeChanged = physW != lastPhysW || physH != lastPhysH
            if (sizeChanged) {
                runCatching {
                    user32.SetWindowPos(
                        targetHwnd,
                        null,
                        physX,
                        physY,
                        physW,
                        physH,
                        ToastUser32.SWP_MOVE_AND_RESIZE_FLAGS,
                    )
                }
                lastPhysX = physX
                lastPhysY = physY
                lastPhysW = physW
                lastPhysH = physH
            } else if (physX != lastPhysX || physY != lastPhysY) {
                runCatching {
                    user32.SetWindowPos(
                        targetHwnd,
                        null,
                        physX,
                        physY,
                        0,
                        0,
                        ToastUser32.SWP_MOVE_ONLY_FLAGS,
                    )
                }
                lastPhysX = physX
                lastPhysY = physY
            }
            if (alphaByte != lastAlphaByte) {
                runCatching {
                    user32.SetLayeredWindowAttributes(
                        targetHwnd,
                        0,
                        alphaByte.toByte(),
                        ToastUser32.LWA_ALPHA,
                    )
                }
                lastAlphaByte = alphaByte
            }
            true
        }.getOrDefault(false)
    }

    override fun showNoActivate(): Boolean {
        return runCatching {
            if (!window.isDisplayable) return@runCatching false
            val user32 = ToastUser32.instance ?: return@runCatching false
            val targetHwnd = ensureHwnd() ?: return@runCatching false
            ensureLayeredStyle(user32, targetHwnd)
            user32.ShowWindow(targetHwnd, ToastUser32.SW_SHOWNOACTIVATE)
            true
        }.getOrDefault(false)
    }

    override fun hideWindow(): Boolean {
        return runCatching {
            if (!window.isDisplayable) return@runCatching false
            val user32 = ToastUser32.instance ?: return@runCatching false
            val targetHwnd = ensureHwnd() ?: return@runCatching false
            ensureLayeredStyle(user32, targetHwnd)
            runCatching {
                user32.SetLayeredWindowAttributes(
                    targetHwnd,
                    0,
                    0.toByte(),
                    ToastUser32.LWA_ALPHA,
                )
            }
            lastAlphaByte = 0
            user32.ShowWindow(targetHwnd, ToastUser32.SW_HIDE)
            true
        }.getOrDefault(false)
    }

    override fun dispose() {
        hwnd = null
    }
}

/**
 * macOS / Linux 跨平台降级驱动：复用同一套 120Hz 贝塞尔时间线，通过 EDT 更新 AWT 位置、尺寸与透明度。
 */
internal class AwtFallbackToastWindowDriver(
    private val window: Window,
) : ToastWindowDriver {
    private var lastX = Int.MIN_VALUE
    private var lastY = Int.MIN_VALUE
    private var lastW = Int.MIN_VALUE
    private var lastH = Int.MIN_VALUE
    private var lastAlpha = -1f

    private fun isWindowUndecorated(): Boolean = when (window) {
        is Frame -> window.isUndecorated
        is Dialog -> window.isUndecorated
        else -> true
    }

    private fun runOnEdt(task: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) {
            task()
        } else {
            SwingUtilities.invokeLater(task)
        }
    }

    override fun applyFrame(logicalX: Float, logicalY: Float, alpha: Float): Boolean {
        return runCatching {
            if (!window.isDisplayable) return@runCatching false
            val x = logicalX.roundToInt()
            val y = logicalY.roundToInt()
            val clampedAlpha = alpha.coerceIn(0f, 1f)
            val needMove = x != lastX || y != lastY
            val needOpacity = abs(clampedAlpha - lastAlpha) > 0.002f
            if (!needMove && !needOpacity) return@runCatching true
            lastX = x
            lastY = y
            lastAlpha = clampedAlpha

            runOnEdt {
                runCatching {
                    if (!window.isDisplayable) return@runCatching
                    if (needMove && (window.x != x || window.y != y)) {
                        window.setLocation(x, y)
                    }
                    if (needOpacity && isWindowUndecorated()) {
                        window.opacity = clampedAlpha
                    }
                }
            }
            true
        }.getOrDefault(false)
    }

    override fun applyBounds(
        logicalX: Float,
        logicalY: Float,
        logicalWidth: Int,
        logicalHeight: Int,
        alpha: Float,
    ): Boolean {
        return runCatching {
            if (!window.isDisplayable) return@runCatching false
            val x = logicalX.roundToInt()
            val y = logicalY.roundToInt()
            val w = logicalWidth.coerceAtLeast(1)
            val h = logicalHeight.coerceAtLeast(1)
            val clampedAlpha = alpha.coerceIn(0f, 1f)
            val needMove = x != lastX || y != lastY
            val needResize = w != lastW || h != lastH
            val needOpacity = abs(clampedAlpha - lastAlpha) > 0.002f
            if (!needMove && !needResize && !needOpacity) return@runCatching true
            lastX = x
            lastY = y
            lastW = w
            lastH = h
            lastAlpha = clampedAlpha

            runOnEdt {
                runCatching {
                    if (!window.isDisplayable) return@runCatching
                    if (needResize && (window.width != w || window.height != h)) {
                        window.setSize(w, h)
                    }
                    if (needMove && (window.x != x || window.y != y)) {
                        window.setLocation(x, y)
                    }
                    if (needOpacity && isWindowUndecorated()) {
                        window.opacity = clampedAlpha
                    }
                }
            }
            true
        }.getOrDefault(false)
    }

    override fun showNoActivate(): Boolean {
        runOnEdt {
            runCatching {
                if (!window.isVisible) {
                    window.isVisible = true
                }
            }
        }
        return true
    }

    override fun hideWindow(): Boolean {
        lastAlpha = 0f
        runOnEdt {
            runCatching {
                if (window.isVisible) {
                    window.isVisible = false
                }
            }
        }
        return true
    }

    override fun dispose() = Unit
}

/**
 * 单张提示窗槽位的 120Hz 高精度动画驱动器（支持常驻槽位反复进场/退场/隐藏复用）：
 * - 动画运行时按 ~8ms 周期基于 System.nanoTime() 推进并直推 DWM；
 * - 动画静止或槽位空闲隐藏时立即挂起定时任务（0% CPU 占用），窗口销毁时彻底释放防泄漏。
 */
internal class ToastWindowAnimator(
    initialPlacement: ToastWindowPlacement,
    private val driver: ToastWindowDriver,
) {
    private val lock = Any()
    private val timeline = ToastMotionTimeline(
        initialTargetX = initialPlacement.targetX,
        initialTargetY = initialPlacement.targetY,
        initialSlideInOffset = initialPlacement.slideInOffset,
        initialSlideOutOffset = initialPlacement.slideOutOffset,
    )
    private var tickFuture: ScheduledFuture<*>? = null
    private var exitCallback: (() -> Unit)? = null
    private var disposed = false
    private var entranceStarted = false

    internal val isTickerActiveForTest: Boolean
        get() = synchronized(lock) { tickFuture != null }

    fun applyHiddenInitialState(): Boolean {
        synchronized(lock) {
            if (disposed) return false
            val sample = timeline.sample(System.nanoTime())
            return runCatching { driver.applyFrame(sample.x, sample.y, sample.alpha) }.getOrDefault(false)
        }
    }

    /**
     * 为即将显示在该槽位的新提示卡重置运动时间线并同步应用物理位姿/尺寸与 0 透明度。
     */
    fun prepareForToast(placement: ToastWindowPlacement): Boolean {
        synchronized(lock) {
            if (disposed) return false
            stopTickerLocked()
            exitCallback = null
            entranceStarted = false
            timeline.resetForPlacement(placement)
            val sample = timeline.sample(System.nanoTime())
            return runCatching {
                driver.applyBounds(
                    logicalX = sample.x,
                    logicalY = sample.y,
                    logicalWidth = placement.width,
                    logicalHeight = placement.height,
                    alpha = sample.alpha,
                )
            }.getOrDefault(false)
        }
    }

    /**
     * 激活隐藏槽位（Win32 SW_SHOWNOACTIVATE）并立即启动 120Hz 进场滑入动画。
     */
    fun showAndStartEntrance() {
        synchronized(lock) {
            if (disposed) return
            runCatching { driver.showNoActivate() }
            if (entranceStarted) return
            entranceStarted = true
            val now = System.nanoTime()
            timeline.startEntrance(now)
            val initialSample = timeline.sample(now)
            runCatching { driver.applyFrame(initialSample.x, initialSample.y, initialSample.alpha) }
            ensureTickerRunningLocked()
        }
    }

    /**
     * 将槽位回收到空闲隐藏态：立即停止 120Hz 调度器（0% CPU）、置透明并隐藏原生窗口（保留 HWND/WGL 上下文）。
     */
    fun hideToIdle() {
        synchronized(lock) {
            if (disposed) return
            stopTickerLocked()
            exitCallback = null
            entranceStarted = false
            timeline.resetToHiddenIdle()
            runCatching { driver.hideWindow() }
        }
    }

    fun startEntranceIfNeeded() {
        synchronized(lock) {
            if (disposed || entranceStarted) return
            entranceStarted = true
            val now = System.nanoTime()
            timeline.startEntrance(now)
            val initialSample = timeline.sample(now)
            runCatching { driver.applyFrame(initialSample.x, initialSample.y, initialSample.alpha) }
            ensureTickerRunningLocked()
        }
    }

    fun animateToY(newTargetY: Int) {
        synchronized(lock) {
            if (disposed) return
            val started = timeline.animateToY(newTargetY, System.nanoTime())
            if (started) {
                ensureTickerRunningLocked()
            }
        }
    }

    fun updateHorizontalPlacement(placement: ToastWindowPlacement) {
        synchronized(lock) {
            if (disposed) return
            timeline.updateHorizontalPlacement(
                newTargetX = placement.targetX,
                newSlideInOffset = placement.slideInOffset,
                newSlideOutOffset = placement.slideOutOffset,
            )
            if (!timeline.isAnimating) {
                val sample = timeline.sample(System.nanoTime())
                runCatching {
                    driver.applyBounds(
                        logicalX = sample.x,
                        logicalY = sample.y,
                        logicalWidth = placement.width,
                        logicalHeight = placement.height,
                        alpha = sample.alpha,
                    )
                }
            }
        }
    }

    fun startExit(
        durationMs: Int,
        onComplete: () -> Unit,
    ) {
        synchronized(lock) {
            if (disposed) {
                SwingUtilities.invokeLater { onComplete() }
                return
            }
            exitCallback = onComplete
            val now = System.nanoTime()
            timeline.startExit(now, durationMs)
            val sample = timeline.sample(now)
            runCatching { driver.applyFrame(sample.x, sample.y, sample.alpha) }
            ensureTickerRunningLocked()
        }
    }

    private fun ensureTickerRunningLocked() {
        if (disposed || tickFuture != null) return
        tickFuture = sharedScheduler.scheduleAtFixedRate(
            { onTick() },
            SilentDownloadToastDefaults.ANIMATION_FRAME_INTERVAL_MS,
            SilentDownloadToastDefaults.ANIMATION_FRAME_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun stopTickerLocked() {
        tickFuture?.cancel(false)
        tickFuture = null
    }

    private fun onTick() {
        var callbackToInvoke: (() -> Unit)? = null
        try {
            synchronized(lock) {
                if (disposed) {
                    stopTickerLocked()
                    return
                }
                val sample = timeline.sample(System.nanoTime())
                // 异常隔离：即使某一帧原生渲染失败，也绝不阻断时间线推进与退场回调派发
                runCatching { driver.applyFrame(sample.x, sample.y, sample.alpha) }
                if (!sample.isActive) {
                    stopTickerLocked()
                }
                if (sample.exitCompleted) {
                    callbackToInvoke = exitCallback
                    exitCallback = null
                    stopTickerLocked()
                }
            }
        } catch (_: Throwable) {
            // 保护 ScheduledExecutorService 永不因单帧未捕获异常静默终止
        }
        callbackToInvoke?.let { callback ->
            SwingUtilities.invokeLater {
                runCatching { callback() }
            }
        }
    }

    fun dispose() {
        synchronized(lock) {
            if (disposed) return
            disposed = true
            exitCallback = null
            stopTickerLocked()
            runCatching { driver.dispose() }
        }
    }

    companion object {
        private val sharedScheduler: ScheduledExecutorService =
            Executors.newSingleThreadScheduledExecutor { runnable ->
                Thread(runnable, "kmdm-toast-120hz-animator").apply {
                    isDaemon = true
                    priority = (Thread.NORM_PRIORITY + 1).coerceAtMost(Thread.MAX_PRIORITY)
                }
            }
    }
}
