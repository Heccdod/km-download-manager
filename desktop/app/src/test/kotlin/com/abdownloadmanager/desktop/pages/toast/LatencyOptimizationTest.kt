package com.abdownloadmanager.desktop.pages.toast

import com.abdownloadmanager.desktop.DownloadToastKind
import com.abdownloadmanager.desktop.SilentDownloadToastItem
import com.abdownloadmanager.desktop.integration.IntegrationHandlerImp
import com.abdownloadmanager.integration.model.AddDownloadsFromIntegration
import com.abdownloadmanager.integration.model.HttpDownloadCredentialsFromIntegration
import com.abdownloadmanager.integration.model.IDownloadCredentialsFromIntegration
import com.abdownloadmanager.shared.pages.adddownload.single.evaluateCanAddToDownloads
import ir.amirab.downloader.utils.OnDuplicateStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LatencyOptimizationTest {

    private val integrationJson = Json {
        ignoreUnknownKeys = true
        serializersModule = SerializersModule {
            polymorphic(IDownloadCredentialsFromIntegration::class) {
                subclass(
                    HttpDownloadCredentialsFromIntegration::class,
                    HttpDownloadCredentialsFromIntegration.serializer(),
                )
            }
        }
    }

    @Test
    fun silentImportBypassesBlockAddWhenLoadingWhileInteractiveDialogRespectsIt() {
        // 静默导入 + 合法直链 + 有效文件名：即使旧配置 blockAddWhenLoading=true 且探针仍在加载，也立即放行
        assertTrue(
            evaluateCanAddToDownloads(
                canAdd = true,
                isDuplicate = false,
                onDuplicateStrategy = null,
                isLinkLoading = true,
                blockAddWhenLoading = true,
                isSilentImport = true,
                hasValidLink = true,
                hasValidFileName = true,
            )
        )

        // 静默导入但尚未拿到合法直链或文件名时，仍等待解析
        assertFalse(
            evaluateCanAddToDownloads(
                canAdd = true,
                isDuplicate = false,
                onDuplicateStrategy = null,
                isLinkLoading = true,
                blockAddWhenLoading = true,
                isSilentImport = true,
                hasValidLink = true,
                hasValidFileName = false,
            )
        )

        // 非静默（交互式手动添加弹窗）：保留原有 blockAddWhenLoading 阻塞语义
        assertFalse(
            evaluateCanAddToDownloads(
                canAdd = true,
                isDuplicate = false,
                onDuplicateStrategy = null,
                isLinkLoading = true,
                blockAddWhenLoading = true,
                isSilentImport = false,
                hasValidLink = true,
                hasValidFileName = true,
            )
        )

        // 交互式弹窗关闭 blockAddWhenLoading 时正常放行
        assertTrue(
            evaluateCanAddToDownloads(
                canAdd = true,
                isDuplicate = false,
                onDuplicateStrategy = null,
                isLinkLoading = true,
                blockAddWhenLoading = false,
                isSilentImport = false,
                hasValidLink = true,
                hasValidFileName = true,
            )
        )

        // 静默重名已选策略时同样免受 blockAddWhenLoading 阻塞
        assertTrue(
            evaluateCanAddToDownloads(
                canAdd = false,
                isDuplicate = true,
                onDuplicateStrategy = OnDuplicateStrategy.AddNumbered,
                isLinkLoading = true,
                blockAddWhenLoading = true,
                isSilentImport = true,
                hasValidLink = true,
                hasValidFileName = true,
            )
        )
    }

    @Test
    fun integrationCredentialsJsonIsBackwardCompatibleAndBuildsAccuratePreseedResponse() {
        // 旧版扩展报文（不含新增的 5 个响应元信息字段）100% 向后兼容
        val legacyPayload = """
            {
              "items": [
                {
                  "type": "http",
                  "link": "https://cdn.example.com/old.zip",
                  "downloadPage": "https://example.com/page",
                  "suggestedName": "old.zip"
                }
              ],
              "options": { "silentAdd": true, "silentStart": true }
            }
        """.trimIndent()
        val legacyParsed = AddDownloadsFromIntegration.createFromRequest(integrationJson, legacyPayload)
        val legacyItem = legacyParsed.items.single() as HttpDownloadCredentialsFromIntegration
        assertEquals("https://cdn.example.com/old.zip", legacyItem.link)
        assertNull(legacyItem.contentLength)
        assertNull(legacyItem.acceptRanges)
        assertNull(legacyItem.etag)
        assertNull(legacyItem.lastModified)
        assertNull(legacyItem.contentType)
        assertNull(IntegrationHandlerImp.buildPreseedResponseInfo(legacyItem))

        // 新版扩展报文（携带完整响应元信息）精确反序列化并生成 206 可续传预热响应
        val enrichedPayload = """
            {
              "items": [
                {
                  "type": "http",
                  "link": "https://cdn.example.com/game.iso",
                  "headers": { "Referer": "https://example.com/" },
                  "downloadPage": "https://example.com/download",
                  "suggestedName": "game.iso",
                  "contentLength": 52428800,
                  "acceptRanges": true,
                  "etag": "\"v2-etag\"",
                  "lastModified": "Wed, 21 Oct 2025 07:28:00 GMT",
                  "contentType": "application/octet-stream"
                }
              ],
              "options": { "silentAdd": true, "silentStart": true }
            }
        """.trimIndent()
        val enrichedParsed = AddDownloadsFromIntegration.createFromRequest(integrationJson, enrichedPayload)
        val enrichedItem = enrichedParsed.items.single() as HttpDownloadCredentialsFromIntegration
        assertEquals(52_428_800L, enrichedItem.contentLength)
        assertEquals(true, enrichedItem.acceptRanges)
        assertEquals("\"v2-etag\"", enrichedItem.etag)
        assertEquals("Wed, 21 Oct 2025 07:28:00 GMT", enrichedItem.lastModified)
        assertEquals("application/octet-stream", enrichedItem.contentType)

        val preseed206 = IntegrationHandlerImp.buildPreseedResponseInfo(enrichedItem)
        assertNotNull(preseed206)
        assertEquals(206, preseed206.statusCode)
        assertTrue(preseed206.isSuccessFul)
        assertTrue(preseed206.resumeSupport)
        assertEquals(52_428_800L, preseed206.totalLength)
        assertEquals("\"v2-etag\"", preseed206.etag)
        assertEquals("Wed, 21 Oct 2025 07:28:00 GMT", preseed206.lastModified)

        // acceptRanges = false 构造 200 不可断点续传响应
        val preseed200 = IntegrationHandlerImp.buildPreseedResponseInfo(enrichedItem.copy(acceptRanges = false))
        assertNotNull(preseed200)
        assertEquals(200, preseed200.statusCode)
        assertFalse(preseed200.resumeSupport)
        assertEquals(52_428_800L, preseed200.totalLength)

        // 网页响应或非法长度安全跳过预填
        assertNull(IntegrationHandlerImp.buildPreseedResponseInfo(enrichedItem.copy(contentType = "text/html; charset=utf-8")))
        assertNull(IntegrationHandlerImp.buildPreseedResponseInfo(enrichedItem.copy(contentLength = 0L)))
        assertNull(IntegrationHandlerImp.buildPreseedResponseInfo(enrichedItem.copy(acceptRanges = null)))
    }

    @Test
    fun toastSlotPoolWarmsLazilyReusesIdleSlotsAndAnimatorHandlesSizeChangesWithZeroIdleLeak() {
        // 1. 首帧未完成且无活跃通知：保持 0 槽位，零冷启动开销
        val initial = reconcileToastSlotPool(
            current = ToastSlotPoolState(),
            activeToasts = emptyList(),
            warmedUp = false,
        )
        assertTrue(initial.slots.isEmpty())

        // 2. 首帧完成后：预热 1 个空闲隐藏槽位
        val warmed = reconcileToastSlotPool(
            current = initial,
            activeToasts = emptyList(),
            warmedUp = true,
        )
        assertEquals(1, warmed.slots.size)
        assertTrue(warmed.slots[0].isIdle)

        // 3. 首张普通卡到达：直接复用已预热的 Slot 0，无需建新窗
        val t1 = SilentDownloadToastItem(toastId = "t-1", downloadId = 1L, fileName = "a.zip", downloadUrl = "https://e/a.zip")
        val s1 = reconcileToastSlotPool(warmed, listOf(t1), warmedUp = true)
        assertEquals(1, s1.slots.size)
        assertEquals("t-1", s1.slots[0].assignedToast?.toastId)

        // 4. 并发涌入 4 张（含重名与 403 卡）：按需扩至 4 槽，且 t-1 原地绑定 Slot 0 不迁移
        val t2 = SilentDownloadToastItem(
            toastId = "t-2",
            downloadId = -1L,
            fileName = "dup.exe",
            downloadUrl = "https://e/dup.exe",
            kind = DownloadToastKind.DuplicatePrompt,
            duplicateDialogId = "d-1",
        )
        val t3 = SilentDownloadToastItem(
            toastId = "t-3",
            downloadId = 3L,
            fileName = "map.zip",
            downloadUrl = "https://cdn.e/map.zip",
            siteHost = "www.minecraftmaps.com",
            kind = DownloadToastKind.ForbiddenPrompt,
        )
        val t4 = SilentDownloadToastItem(toastId = "t-4", downloadId = 4L, fileName = "d.bin", downloadUrl = "https://e/d.bin")
        val s4 = reconcileToastSlotPool(s1, listOf(t1, t2, t3, t4), warmedUp = true)
        assertEquals(4, s4.slots.size)
        assertEquals(listOf("t-1", "t-2", "t-3", "t-4"), s4.slots.map { it.assignedToast?.toastId })

        // 5. t-1 与 t-3 退场：Slot 0/2 立即释放为空闲，Slot 1/3 保持原地绑定
        val sReleased = reconcileToastSlotPool(s4, listOf(t2, t4), warmedUp = true)
        assertEquals(4, sReleased.slots.size)
        assertNull(sReleased.slots[0].assignedToast)
        assertEquals("t-2", sReleased.slots[1].assignedToast?.toastId)
        assertNull(sReleased.slots[2].assignedToast)
        assertEquals("t-4", sReleased.slots[3].assignedToast?.toastId)

        // 6. 新 403 卡 t-5 到达：优先复用最靠前的空闲 Slot 0，总槽位数严格锁定 <= 4
        val t5 = t3.copy(toastId = "t-5", downloadId = 5L)
        val sReused = reconcileToastSlotPool(sReleased, listOf(t2, t4, t5), warmedUp = true)
        assertEquals(4, sReused.slots.size)
        assertEquals("t-5", sReused.slots[0].assignedToast?.toastId)
        assertEquals("t-2", sReused.slots[1].assignedToast?.toastId)
        assertNull(sReused.slots[2].assignedToast)
        assertEquals("t-4", sReused.slots[3].assignedToast?.toastId)

        // 7. 验证 ToastWindowAnimator 槽位复用时的尺寸同步（106dp -> 156dp）、SW_SHOWNOACTIVATE / SW_HIDE 与空闲 0 定时任务
        val recordedBounds = CopyOnWriteArrayList<Pair<Int, Int>>()
        val showCount = AtomicInteger(0)
        val hideCount = AtomicInteger(0)
        val disposeCount = AtomicInteger(0)
        val fakeDriver = object : ToastWindowDriver {
            override fun applyFrame(logicalX: Float, logicalY: Float, alpha: Float): Boolean = true
            override fun applyBounds(
                logicalX: Float,
                logicalY: Float,
                logicalWidth: Int,
                logicalHeight: Int,
                alpha: Float,
            ): Boolean {
                recordedBounds += (logicalWidth to logicalHeight)
                return true
            }

            override fun showNoActivate(): Boolean {
                showCount.incrementAndGet()
                return true
            }

            override fun hideWindow(): Boolean {
                hideCount.incrementAndGet()
                return true
            }

            override fun dispose() {
                disposeCount.incrementAndGet()
            }
        }

        val normalPlacement = ToastWindowPlacement(348, 106, 1558, 920, 120, 96)
        val forbiddenPlacement = ToastWindowPlacement(348, 156, 1558, 870, 120, 96)
        val animator = ToastWindowAnimator(normalPlacement, fakeDriver)
        try {
            assertTrue(animator.prepareForToast(normalPlacement))
            animator.showAndStartEntrance()
            assertEquals(1, showCount.get())
            assertTrue(animator.isTickerActiveForTest)

            // 回收至空闲：必须立刻隐藏原生窗口并停止 120Hz 定时器（0% CPU）
            animator.hideToIdle()
            assertEquals(1, hideCount.get())
            assertFalse(animator.isTickerActiveForTest)

            // 复用同一槽位展示 156dp 403 卡片：同步更新物理尺寸并重新启动进场
            assertTrue(animator.prepareForToast(forbiddenPlacement))
            animator.showAndStartEntrance()
            assertEquals(2, showCount.get())
            assertEquals(listOf(348 to 106, 348 to 156), recordedBounds)
            assertTrue(animator.isTickerActiveForTest)

            animator.hideToIdle()
            assertEquals(2, hideCount.get())
            assertFalse(animator.isTickerActiveForTest)
        } finally {
            animator.dispose()
        }
        assertEquals(1, disposeCount.get())
        assertFalse(animator.isTickerActiveForTest)
    }
}
