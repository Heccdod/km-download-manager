package com.abdownloadmanager.desktop.pages.toast

import com.abdownloadmanager.desktop.DownloadToastKind
import com.abdownloadmanager.desktop.SilentDownloadToastItem
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
        assertEquals(bottom.targetX + SilentDownloadToastDefaults.SLIDE_IN_OFFSET_DP, bottom.initialX)
        assertEquals(120, bottom.slideInOffset)
        assertEquals(96, bottom.slideOutOffset)

        // 第二张卡应位于第一张卡正上方，间距为 10
        assertEquals(bottom.targetX, second.targetX)
        assertEquals(bottom.targetY - (106 + 10), second.targetY)
    }

    @Test
    fun mixedHeightStackSupportsNormalAndPersistentDuplicateCards() {
        val workArea = WorkAreaBounds(x = 0, y = 0, width = 1920, height = 1040)
        assertEquals(138, SilentDownloadToastDefaults.DUPLICATE_CARD_HEIGHT_DP)

        val placements = calculateToastStackPlacements(
            workArea = workArea,
            cardHeightsDp = listOf(
                SilentDownloadToastDefaults.CARD_HEIGHT_DP,
                SilentDownloadToastDefaults.DUPLICATE_CARD_HEIGHT_DP,
                SilentDownloadToastDefaults.CARD_HEIGHT_DP,
            ),
            uiScale = 1f,
        )

        assertEquals(3, placements.size)
        val p0 = placements[0]
        val p1 = placements[1]
        val p2 = placements[2]

        assertEquals(106, p0.height)
        assertEquals(138, p1.height)
        assertEquals(106, p2.height)
        assertEquals(1040 - 14 - 106, p0.targetY)
        assertEquals(p0.targetY - 10 - 138, p1.targetY)
        assertEquals(p1.targetY - 10 - 106, p2.targetY)
        assertEquals(p0.targetX, p1.targetX)
        assertEquals(p0.targetX, p2.targetX)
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
    fun cubicBezierCurvesMatchWin11FluentCharacteristics() {
        val entrance = ToastMotionEasings.Entrance
        val exit = ToastMotionEasings.Exit

        // 严格边界精确值
        assertEquals(0f, entrance.transform(0f), absoluteTolerance = 1e-5f)
        assertEquals(1f, entrance.transform(1f), absoluteTolerance = 1e-5f)
        assertEquals(0f, exit.transform(0f), absoluteTolerance = 1e-5f)
        assertEquals(1f, exit.transform(1f), absoluteTolerance = 1e-5f)

        // WinUI 3 EntranceThemeTransition(0.1, 0.9, 0.2, 1.0)：前段急速到位、后段丝滑缓出
        val entranceQuarter = entrance.transform(0.25f)
        val entranceHalf = entrance.transform(0.5f)
        assertTrue(entranceQuarter > 0.7f, "Entrance 25% should already cover >70% distance, was $entranceQuarter")
        assertTrue(entranceHalf > 0.9f, "Entrance 50% should already cover >90% distance, was $entranceHalf")

        // Exit(0.7, 0.0, 1.0, 0.5)：起步轻缓、后段加速滑出
        val exitHalf = exit.transform(0.5f)
        assertTrue(exitHalf < 0.35f, "Exit 50% should ease-in below 0.35, was $exitHalf")

        // 全程严格单调递增
        var prevEntrance = -1f
        var prevExit = -1f
        for (i in 0..100) {
            val t = i / 100f
            val e = entrance.transform(t)
            val x = exit.transform(t)
            assertTrue(e >= prevEntrance - 1e-5f)
            assertTrue(x >= prevExit - 1e-5f)
            prevEntrance = e
            prevExit = x
        }
    }

    @Test
    fun motionTimelineHandlesEntranceAlphaLeadExitAndIndependentReposition() {
        val timeline = ToastMotionTimeline(
            initialTargetX = 1558,
            initialTargetY = 920,
            initialSlideInOffset = 120,
            initialSlideOutOffset = 96,
        )

        val t0 = 1_000_000_000L
        // 初始隐藏态位于右侧 +120 偏移且完全透明
        val initial = timeline.sample(t0)
        assertEquals(1678f, initial.x, absoluteTolerance = 0.01f)
        assertEquals(920f, initial.y, absoluteTolerance = 0.01f)
        assertEquals(0f, initial.alpha, absoluteTolerance = 0.001f)
        assertFalse(initial.isActive)

        // 启动 340ms 进场：在 170ms 时透明度已达 100%，而 X 仍在向 1558 丝滑减速逼近
        timeline.startEntrance(t0)
        val midEnter = timeline.sample(t0 + 170L * 1_000_000L)
        assertTrue(midEnter.isActive)
        assertEquals(1f, midEnter.alpha, absoluteTolerance = 0.001f)
        assertTrue(midEnter.x > 1558f && midEnter.x < 1575f, "Expected smooth deceleration near targetX, was ${midEnter.x}")

        // 340ms 后完全落位并进入静止态（0% CPU 挂起）
        val settled = timeline.sample(t0 + 340L * 1_000_000L)
        assertEquals(1558f, settled.x, absoluteTolerance = 0.01f)
        assertEquals(1f, settled.alpha, absoluteTolerance = 0.001f)
        assertFalse(settled.isActive)

        // 下方卡片消失 -> 独立 Y 轴 240ms 平滑补位至 1036
        val tRepo = t0 + 500L * 1_000_000L
        assertTrue(timeline.animateToY(1036, tRepo))
        val midRepo = timeline.sample(tRepo + 120L * 1_000_000L)
        assertTrue(midRepo.isActive)
        assertTrue(midRepo.y > 920f && midRepo.y < 1036f)
        assertEquals(1558f, midRepo.x, absoluteTolerance = 0.01f)
        val endRepo = timeline.sample(tRepo + 240L * 1_000_000L)
        assertEquals(1036f, endRepo.y, absoluteTolerance = 0.01f)
        assertFalse(endRepo.isActive)

        // 触发 220ms 退场：向右滑出 96dp 并同步淡出至 0，结束时触发 exitCompleted
        val tExit = tRepo + 400L * 1_000_000L
        timeline.startExit(tExit, durationMs = SilentDownloadToastDefaults.EXIT_DURATION_MS)
        val midExit = timeline.sample(tExit + 110L * 1_000_000L)
        assertTrue(midExit.isActive)
        assertFalse(midExit.exitCompleted)
        assertTrue(midExit.x > 1558f && midExit.x < 1654f)
        assertTrue(midExit.alpha > 0f && midExit.alpha < 1f)

        val endExit = timeline.sample(tExit + 220L * 1_000_000L)
        assertEquals(1654f, endExit.x, absoluteTolerance = 0.01f)
        assertEquals(0f, endExit.alpha, absoluteTolerance = 0.001f)
        assertTrue(endExit.exitCompleted)
        assertFalse(endExit.isActive)
    }

    @Test
    fun motionTimelineExitDuringEntranceDoesNotJump() {
        val timeline = ToastMotionTimeline(
            initialTargetX = 1500,
            initialTargetY = 800,
            initialSlideInOffset = 120,
            initialSlideOutOffset = 96,
        )
        val t0 = 5_000_000_000L
        timeline.startEntrance(t0)
        val tInterrupt = t0 + 80L * 1_000_000L
        val beforeExit = timeline.sample(tInterrupt)
        timeline.startExit(tInterrupt, durationMs = SilentDownloadToastDefaults.CLICK_EXIT_DURATION_MS)
        val rightAtExitStart = timeline.sample(tInterrupt)

        // 中途点击关闭时，首帧位置与透明度必须与当前进场位置无缝衔接，无闪烁跳变
        assertEquals(beforeExit.x, rightAtExitStart.x, absoluteTolerance = 0.01f)
        assertEquals(beforeExit.alpha, rightAtExitStart.alpha, absoluteTolerance = 0.001f)

        val done = timeline.sample(tInterrupt + SilentDownloadToastDefaults.CLICK_EXIT_DURATION_MS * 1_000_000L)
        assertTrue(done.exitCompleted)
        assertEquals(0f, done.alpha, absoluteTolerance = 0.001f)
    }

    @Test
    fun animatorIsolatesDriverExceptionsAndStillFiresExitCallback() {
        val placement = ToastWindowPlacement(
            width = 348,
            height = 106,
            targetX = 1558,
            targetY = 920,
            slideInOffset = 120,
            slideOutOffset = 96,
        )
        val attemptedFrames = AtomicInteger(0)
        val throwingDriver = object : ToastWindowDriver {
            override fun applyFrame(logicalX: Float, logicalY: Float, alpha: Float): Boolean {
                attemptedFrames.incrementAndGet()
                throw IllegalStateException("simulated window peer failure")
            }

            override fun dispose() = Unit
        }
        val animator = ToastWindowAnimator(
            initialPlacement = placement,
            driver = throwingDriver,
        )
        val latch = CountDownLatch(1)
        try {
            assertFalse(animator.applyHiddenInitialState())
            animator.startEntranceIfNeeded()
            animator.startExit(durationMs = 24) {
                latch.countDown()
            }
            assertTrue(
                latch.await(2, TimeUnit.SECONDS),
                "即使驱动每帧抛异常，120Hz 调度器也不得终止且必须触发退场回调",
            )
            assertTrue(attemptedFrames.get() >= 2)
        } finally {
            animator.dispose()
        }

        // 已 dispose 后再调用 startExit 仍应安全派发回调避免上层状态永久挂起
        val disposedLatch = CountDownLatch(1)
        animator.startExit(durationMs = 20) {
            disposedLatch.countDown()
        }
        assertTrue(disposedLatch.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun logicalToPhysicalCoordinatesScalesAccuratelyAcrossDpiAndMultiMonitor() {
        assertEquals(1558 to 920, logicalToPhysicalCoordinates(1558f, 920f, 1.0, 1.0))
        assertEquals(1948 to 1150, logicalToPhysicalCoordinates(1558f, 920f, 1.25, 1.25))
        assertEquals(2337 to 1380, logicalToPhysicalCoordinates(1558f, 920f, 1.5, 1.5))
        assertEquals(2727 to 1610, logicalToPhysicalCoordinates(1558f, 920f, 1.75, 1.75))
        assertEquals(3116 to 1840, logicalToPhysicalCoordinates(1558f, 920f, 2.0, 2.0))
        // 副屏偏移叠加
        assertEquals(
            -1920 + 1500 to 900,
            logicalToPhysicalCoordinates(1000f, 600f, 1.5, 1.5, originOffsetPhysicalX = -1920, originOffsetPhysicalY = 0),
        )
        // 非法缩放值保护回退 1.0
        assertEquals(100 to 200, logicalToPhysicalCoordinates(100f, 200f, Double.NaN, -1.0))

        assertEquals(0, alphaToWin32Byte(-0.2f))
        assertEquals(0, alphaToWin32Byte(0f))
        assertEquals(128, alphaToWin32Byte(0.5f))
        assertEquals(255, alphaToWin32Byte(1f))
        assertEquals(255, alphaToWin32Byte(1.5f))
    }

    @Test
    fun enqueueToastWithCapacityProtectsPersistentDuplicateCards() {
        val dup1 = SilentDownloadToastItem(
            toastId = "dup-1",
            downloadId = -1L,
            fileName = "app.exe",
            downloadUrl = "https://example.com/app.exe",
            saveFolder = "E:\\downloads\\ABDM\\Programs",
            kind = DownloadToastKind.DuplicatePrompt,
            duplicateDialogId = "dlg-1",
        )
        val n1 = SilentDownloadToastItem(toastId = "n-1", downloadId = 1L, fileName = "1.bin", downloadUrl = "https://e/1")
        val n2 = SilentDownloadToastItem(toastId = "n-2", downloadId = 2L, fileName = "2.bin", downloadUrl = "https://e/2")
        val n3 = SilentDownloadToastItem(toastId = "n-3", downloadId = 3L, fileName = "3.bin", downloadUrl = "https://e/3")
        val n4 = SilentDownloadToastItem(toastId = "n-4", downloadId = 4L, fileName = "4.bin", downloadUrl = "https://e/4")

        // 满载 4 张（含 1 张常驻重名卡）再进新普通卡时，应淘汰最旧普通卡 n-1，保留常驻重名卡 dup-1
        val r1 = enqueueToastWithCapacity(listOf(dup1, n1, n2, n3), n4, maxSize = 4)
        assertEquals(listOf("dup-1", "n-2", "n-3", "n-4"), r1.retained.map { it.toastId })
        assertEquals(listOf("n-1"), r1.evicted.map { it.toastId })

        // 同 duplicateDialogId 重新提示应原地替换去重，不重复堆积
        val dup1Reprompt = dup1.copy(toastId = "dup-1-re")
        val r2 = enqueueToastWithCapacity(r1.retained, dup1Reprompt, maxSize = 4)
        assertEquals(listOf("n-2", "n-3", "n-4", "dup-1-re"), r2.retained.map { it.toastId })
        assertTrue(r2.evicted.isEmpty())

        // 全部为常驻卡且超限时，淘汰最旧常驻卡并在 evicted 中返回以便调用方安全触发 Skip
        val d2 = dup1.copy(toastId = "dup-2", duplicateDialogId = "dlg-2")
        val d3 = dup1.copy(toastId = "dup-3", duplicateDialogId = "dlg-3")
        val d4 = dup1.copy(toastId = "dup-4", duplicateDialogId = "dlg-4")
        val d5 = dup1.copy(toastId = "dup-5", duplicateDialogId = "dlg-5")
        val r3 = enqueueToastWithCapacity(listOf(dup1, d2, d3, d4), d5, maxSize = 4)
        assertEquals(listOf("dup-2", "dup-3", "dup-4", "dup-5"), r3.retained.map { it.toastId })
        assertEquals(listOf("dup-1"), r3.evicted.map { it.toastId })
    }

    @Test
    fun animatedHorizontalPositionUsesSeparateEnterAndExitOffsets() {
        val targetX = 1500
        assertEquals(
            1620,
            calculateAnimatedToastX(targetX, progress = 0f, exitMode = ToastExitMode.None, slideInOffset = 120, slideOutOffset = 96),
        )
        assertEquals(
            1560,
            calculateAnimatedToastX(targetX, progress = 0.5f, exitMode = ToastExitMode.None, slideInOffset = 120, slideOutOffset = 96),
        )
        assertEquals(
            1500,
            calculateAnimatedToastX(targetX, progress = 1f, exitMode = ToastExitMode.None, slideInOffset = 120, slideOutOffset = 96),
        )
        assertEquals(
            1596,
            calculateAnimatedToastX(targetX, progress = 0f, exitMode = ToastExitMode.Dismiss, slideInOffset = 120, slideOutOffset = 96),
        )
        assertEquals(
            1548,
            calculateAnimatedToastX(targetX, progress = 0.5f, exitMode = ToastExitMode.Click, slideInOffset = 120, slideOutOffset = 96),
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

    @Test
    fun trilingualLocalePropertiesAre100PercentKeyAligned() {
        val localesDir = locateLocalesDirectory()
        fun parseKeysAndValues(file: File): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            file.readLines(Charsets.UTF_8).forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) return@forEach
                val eqIndex = line.indexOf('=')
                if (eqIndex > 0) {
                    result[line.substring(0, eqIndex).trim()] = line.substring(eqIndex + 1)
                }
            }
            return result
        }

        val enUs = parseKeysAndValues(File(localesDir, "en_US.properties"))
        val zhCn = parseKeysAndValues(File(localesDir, "zh_CN.properties"))
        val zhTw = parseKeysAndValues(File(localesDir, "zh_TW.properties"))

        assertTrue(enUs.isNotEmpty())
        assertEquals(enUs.keys, zhCn.keys, "zh_CN.properties 键集合应与 en_US.properties 100% 对齐")
        assertEquals(enUs.keys, zhTw.keys, "zh_TW.properties 键集合应与 en_US.properties 100% 对齐")
        assertEquals(enUs.size, zhCn.size)
        assertEquals(enUs.size, zhTw.size)

        // 核验重名通知核心文案存在且自然准确
        assertEquals("Same-named file already exists", enUs["duplicate_download_toast_title"])
        assertEquals("同名文件已存在", zhCn["duplicate_download_toast_title"])
        assertEquals("同名檔案已存在", zhTw["duplicate_download_toast_title"])
        assertEquals("替换", zhCn["duplicate_download_action_overwrite"])
        assertEquals("新文件", zhCn["duplicate_download_action_new_file"])
        assertEquals("跳过", zhCn["duplicate_download_action_skip"])
    }

    private fun locateLocalesDirectory(): File {
        var dir: File? = File(System.getProperty("user.dir")).canonicalFile
        while (dir != null) {
            val candidate = File(
                dir,
                "shared/resources/src/commonMain/resources/com/abdownloadmanager/resources/locales",
            )
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile
        }
        error("无法定位 shared/resources locales 目录，当前工作目录: ${System.getProperty("user.dir")}")
    }
}
