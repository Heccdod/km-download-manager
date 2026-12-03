package com.abdownloadmanager.desktop.pages.toast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SilentDownloadToastHelperTest {

    @Test
    fun stackPlacementComputesBottomRightUpwardAndRepositionDelta() {
        val workArea = WorkAreaBounds(x = 0, y = 0, width = 1920, height = 1040)

        val bottom = calculateToastWindowPlacement(
            workArea = workArea,
            stackIndexFromBottom = 0,
            uiScale = 1f,
        )
        val second = calculateToastWindowPlacement(
            workArea = workArea,
            stackIndexFromBottom = 1,
            uiScale = 1f,
        )

        assertEquals(348, bottom.width)
        assertEquals(106, bottom.height)
        assertEquals(1920 - 348 - 14, bottom.targetX)
        assertEquals(1040 - 14 - 106, bottom.targetY)
        assertEquals(bottom.targetX + 24, bottom.initialX)

        // 第二张卡应位于第一张卡正上方，间距为 10
        assertEquals(bottom.targetX, second.targetX)
        assertEquals(bottom.targetY - (106 + 10), second.targetY)
    }

    @Test
    fun stackPlacementRespectsUiScaleAndClampsSmallWorkArea() {
        val workArea = WorkAreaBounds(x = 60, y = 40, width = 300, height = 200)
        val scaled = calculateToastWindowPlacement(
            workArea = workArea,
            stackIndexFromBottom = 3,
            uiScale = 1.25f,
        )

        assertEquals((348 * 1.25f).toInt(), scaled.width)
        assertEquals((106 * 1.25f).toInt(), scaled.height)
        // 超出工作区时应夹紧到工作区左上边界，不出现屏幕外负坐标
        assertEquals(workArea.x, scaled.targetX)
        assertEquals(workArea.y, scaled.targetY)
    }

    @Test
    fun animatedHorizontalPositionUsesSeparateEnterAndExitOffsets() {
        val targetX = 1500
        assertEquals(
            1524,
            calculateAnimatedToastX(targetX, progress = 0f, exitMode = ToastExitMode.None, slideInOffset = 24, slideOutOffset = 12),
        )
        assertEquals(
            1512,
            calculateAnimatedToastX(targetX, progress = 0.5f, exitMode = ToastExitMode.None, slideInOffset = 24, slideOutOffset = 12),
        )
        assertEquals(
            1500,
            calculateAnimatedToastX(targetX, progress = 1f, exitMode = ToastExitMode.None, slideInOffset = 24, slideOutOffset = 12),
        )
        assertEquals(
            1512,
            calculateAnimatedToastX(targetX, progress = 0f, exitMode = ToastExitMode.Dismiss, slideInOffset = 24, slideOutOffset = 12),
        )
        assertEquals(
            1506,
            calculateAnimatedToastX(targetX, progress = 0.5f, exitMode = ToastExitMode.Click, slideInOffset = 24, slideOutOffset = 12),
        )
    }

    @Test
    fun countdownTicksAndResumesWithMinBufferWithoutResettingFullDuration() {
        assertEquals(3_000L, SilentDownloadToastDefaults.DISPLAY_DURATION_MS)
        assertEquals(700L, SilentDownloadToastDefaults.HOVER_RESUME_MIN_REMAINING_MS)

        // 正常推进 1200ms -> 剩余 1800ms
        val afterFirstTick = ToastCountdownLogic.advanceRemainingMs(3_000L, 1_200L)
        assertEquals(1_800L, afterFirstTick)
        assertEquals(0.6f, ToastCountdownLogic.progressFraction(afterFirstTick), absoluteTolerance = 0.0001f)

        // 悬停后移出：剩余 1800ms >= 700ms，保持 1800ms，不重置回 3000ms
        assertEquals(1_800L, ToastCountdownLogic.resumeAfterHover(afterFirstTick))

        // 剩余不足 700ms 时移出：补齐至 700ms 短缓冲
        assertEquals(700L, ToastCountdownLogic.resumeAfterHover(250L))

        // 已归零不再复活
        assertEquals(0L, ToastCountdownLogic.resumeAfterHover(0L))
        assertEquals(0L, ToastCountdownLogic.advanceRemainingMs(100L, 500L))
        assertEquals(0f, ToastCountdownLogic.progressFraction(0L))
    }

    @Test
    fun windowsCornerStrategyPrefersDwmAndFallsBackWhenUnsupported() {
        var fallbackInvoked = false
        val notReady = resolveWindowsCornerStrategy(
            isDisplayable = false,
            dwmApplier = WindowsDwmCornerApplier { true },
            applyFallbackShape = { fallbackInvoked = true },
        )
        assertEquals(WindowsCornerApplyResult.NotReady, notReady)
        assertFalse(fallbackInvoked)

        val dwmOk = resolveWindowsCornerStrategy(
            isDisplayable = true,
            dwmApplier = WindowsDwmCornerApplier { true },
            applyFallbackShape = { fallbackInvoked = true },
        )
        assertEquals(WindowsCornerApplyResult.DwmRounded, dwmOk)
        assertFalse(fallbackInvoked)

        val dwmFailed = resolveWindowsCornerStrategy(
            isDisplayable = true,
            dwmApplier = WindowsDwmCornerApplier { false },
            applyFallbackShape = { fallbackInvoked = true },
        )
        assertEquals(WindowsCornerApplyResult.FallbackShape, dwmFailed)
        assertTrue(fallbackInvoked)

        var fallbackOnException = false
        val dwmThrew = resolveWindowsCornerStrategy(
            isDisplayable = true,
            dwmApplier = WindowsDwmCornerApplier { error("unsupported os") },
            applyFallbackShape = { fallbackOnException = true },
        )
        assertEquals(WindowsCornerApplyResult.FallbackShape, dwmThrew)
        assertTrue(fallbackOnException)
    }
}
