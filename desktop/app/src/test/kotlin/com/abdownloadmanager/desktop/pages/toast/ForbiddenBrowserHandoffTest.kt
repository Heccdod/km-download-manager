package com.abdownloadmanager.desktop.pages.toast

import com.abdownloadmanager.desktop.DownloadToastKind
import com.abdownloadmanager.desktop.SilentDownloadToastItem
import com.abdownloadmanager.desktop.integration.SiteSyncBridge
import com.abdownloadmanager.desktop.storage.ExtensionSyncStorage
import com.abdownloadmanager.desktop.utils.ForbiddenBrowserHandoff
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorMapper
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.downloaderror.definederrors.HttpStatusDownloadErrorMapper
import com.abdownloadmanager.shared.util.perhostsettings.IPerHostSettingsStorage
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsItem
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsManager
import ir.amirab.downloader.exception.PartTooManyErrorException
import ir.amirab.downloader.exception.TooManyErrorException
import ir.amirab.downloader.exception.UnSuccessfulResponseException
import ir.amirab.downloader.part.RangedPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForbiddenBrowserHandoffTest {

    private class FakeHostStorage(initial: List<PerHostSettingsItem> = emptyList()) : IPerHostSettingsStorage {
        override val perHostSettingsFlow = MutableStateFlow(initial)
    }

    @Test
    fun detectsHttp403DirectlyAndThroughNestedCauseChainsWithoutFalsePositives() {
        val direct403 = UnSuccessfulResponseException(403, "Forbidden")
        val wrappedOnce = TooManyErrorException(direct403)
        val wrappedPart = TooManyErrorException(
            PartTooManyErrorException(RangedPart(0L, 1023L, 0L), direct403)
        )
        val deepNested = RuntimeException("outer", IOException("mid", direct403))

        assertEquals(403, ForbiddenBrowserHandoff.extractHttpStatusCode(direct403))
        assertTrue(ForbiddenBrowserHandoff.isHttp403Error(direct403))
        assertTrue(ForbiddenBrowserHandoff.isHttp403Error(wrappedOnce))
        assertTrue(ForbiddenBrowserHandoff.isHttp403Error(wrappedPart))
        assertTrue(ForbiddenBrowserHandoff.isHttp403Error(deepNested))

        // 非 403（404 / 401 / 500 / 503 / 超时 / 普通 IO / 正常手动取消）不得误判
        assertFalse(ForbiddenBrowserHandoff.isHttp403Error(UnSuccessfulResponseException(404, "Not Found")))
        assertFalse(ForbiddenBrowserHandoff.isHttp403Error(UnSuccessfulResponseException(401, "Unauthorized")))
        assertFalse(ForbiddenBrowserHandoff.isHttp403Error(UnSuccessfulResponseException(500, "Internal Server Error")))
        assertFalse(ForbiddenBrowserHandoff.isHttp403Error(TooManyErrorException(UnSuccessfulResponseException(503, "Service Unavailable"))))
        assertFalse(ForbiddenBrowserHandoff.isHttp403Error(SocketTimeoutException("connect timed out")))
        assertFalse(ForbiddenBrowserHandoff.isHttp403Error(IOException("reset by peer")))
        assertFalse(ForbiddenBrowserHandoff.isHttp403Error(CancellationException("user paused")))
        assertFalse(ForbiddenBrowserHandoff.isHttp403Error(null))

        // DownloadErrorReason 识别：新字段 httpStatusCode 与历史消息格式兜底均应准确
        assertTrue(HttpStatusDownloadErrorMapper.accept(direct403))
        val mapped403 = DownloadErrorMapper.createErrorReason(
            title = "Access Denied",
            description = "Blocked",
            suggestion = "Check permission",
            throwable = direct403,
            httpStatusCode = direct403.code,
        )
        assertEquals(403, mapped403.httpStatusCode)
        assertTrue(ForbiddenBrowserHandoff.isHttp403Reason(mapped403))

        val err404 = UnSuccessfulResponseException(404, "Not Found")
        assertTrue(HttpStatusDownloadErrorMapper.accept(err404))
        val mapped404 = DownloadErrorMapper.createErrorReason(
            title = "Not Found",
            description = "Missing",
            suggestion = "Check link",
            throwable = err404,
            httpStatusCode = err404.code,
        )
        assertEquals(404, mapped404.httpStatusCode)
        assertFalse(ForbiddenBrowserHandoff.isHttp403Reason(mapped404))

        val legacy403Reason = DownloadErrorReason(
            title = "Access Denied",
            description = "Blocked",
            suggestion = "Check permission",
            throwableName = "ir.amirab.downloader.exception.UnSuccessfulResponseException",
            throwableMessage = "403 | Forbidden",
            httpStatusCode = null,
        )
        val legacy500Reason = legacy403Reason.copy(throwableMessage = "500 | Server Error")
        assertTrue(ForbiddenBrowserHandoff.isHttp403Reason(legacy403Reason))
        assertFalse(ForbiddenBrowserHandoff.isHttp403Reason(legacy500Reason))
    }

    @Test
    fun extractsTargetSiteHostWithPagePriorityFallbackIpv6AndPortHandling() {
        // 优先提取来源页 downloadPage 主机，确保扩展 findSiteRuleForUrl(pageUrl) 优先命中
        assertEquals(
            "www.minecraftmaps.com",
            ForbiddenBrowserHandoff.extractTargetSiteHost(
                downloadPage = "https://WWW.MinecraftMaps.com:8443/adventure-maps/the-dropper",
                downloadUrl = "https://cdn.files-host.net:443/maps/the-dropper.zip",
            ),
        )

        // downloadPage 为空或非 HTTP(S) 伪协议时，安全回退到 downloadUrl 主机
        assertEquals(
            "cdn.example.com",
            ForbiddenBrowserHandoff.extractTargetSiteHost(
                downloadPage = null,
                downloadUrl = "https://CDN.Example.com:9443/files/pkg.zip",
            ),
        )
        assertEquals(
            "cdn.example.com",
            ForbiddenBrowserHandoff.extractTargetSiteHost(
                downloadPage = "about:blank",
                downloadUrl = "https://cdn.example.com/files/pkg.zip",
            ),
        )
        assertEquals(
            "cdn.example.com",
            ForbiddenBrowserHandoff.extractTargetSiteHost(
                downloadPage = "blob:https://www.minecraftmaps.com/uuid-1234",
                downloadUrl = "https://cdn.example.com/files/pkg.zip",
            ),
        )

        // IPv6 字面量与端口处理（RFC 5952 压缩规范化 + 带方括号返回）
        assertEquals(
            "[::1]",
            ForbiddenBrowserHandoff.extractTargetSiteHost(
                downloadPage = "http://[::1]:8080/page",
                downloadUrl = "http://example.com/a.bin",
            ),
        )
        assertEquals(
            "[2001:db8::1]",
            ForbiddenBrowserHandoff.extractTargetSiteHost(
                downloadPage = null,
                downloadUrl = "https://[2001:0db8::0001]:443/files/map.zip",
            ),
        )
        assertEquals("[2001:db8::2]", ForbiddenBrowserHandoff.extractHostFromUrl("2001:0db8:0000:0000::0002"))
        assertEquals("cdn.local", ForbiddenBrowserHandoff.extractHostFromUrl("cdn.local:9000/dl/a.zip"))
        assertNull(ForbiddenBrowserHandoff.extractHostFromUrl("javascript:void(0)"))
        assertNull(ForbiddenBrowserHandoff.extractTargetSiteHost(null, "   "))

        // 浏览器交回链接决策：优先 downloadUrl，为空/无效时回退 downloadPage
        assertEquals(
            "https://cdn.minecraftmaps.com/files/map.zip",
            ForbiddenBrowserHandoff.resolveBrowserHandoffUrl(
                downloadUrl = "https://cdn.minecraftmaps.com/files/map.zip",
                downloadPage = "https://www.minecraftmaps.com/maps/1",
            ),
        )
        assertEquals(
            "https://www.minecraftmaps.com/maps/1",
            ForbiddenBrowserHandoff.resolveBrowserHandoffUrl(
                downloadUrl = "   ",
                downloadPage = "https://www.minecraftmaps.com/maps/1",
            ),
        )

        // 安全拦截：严格拒绝非 http/https 伪协议（file://、ms-msdt:、javascript:、blob: 等）
        val dangerousSchemes = listOf(
            "file:///C:/Windows/win.ini",
            "FILE://localhost/c$/Windows/System32/cmd.exe",
            "ms-msdt:/id PCWDiagnostic /skip force",
            "javascript:alert(1)",
            "blob:https://www.minecraftmaps.com/uuid-1234",
        )
        dangerousSchemes.forEach { badUrl ->
            assertNull(
                ForbiddenBrowserHandoff.resolveBrowserHandoffUrl(
                    downloadUrl = badUrl,
                    downloadPage = null,
                ),
                "应严格拦截伪协议 downloadUrl: $badUrl",
            )
            assertNull(
                ForbiddenBrowserHandoff.resolveBrowserHandoffUrl(
                    downloadUrl = badUrl,
                    downloadPage = "javascript:void(0)",
                ),
                "downloadUrl 与 downloadPage 均为伪协议时必须返回 null: $badUrl",
            )
            assertEquals(
                "https://www.minecraftmaps.com/maps/1",
                ForbiddenBrowserHandoff.resolveBrowserHandoffUrl(
                    downloadUrl = badUrl,
                    downloadPage = "https://www.minecraftmaps.com/maps/1",
                ),
                "downloadUrl 为伪协议时应安全回退至有效 https downloadPage: $badUrl",
            )
        }
        assertNull(
            ForbiddenBrowserHandoff.resolveBrowserHandoffUrl(
                downloadUrl = null,
                downloadPage = "file:///etc/passwd",
            ),
        )
        assertNull(
            ForbiddenBrowserHandoff.resolveBrowserHandoffUrl(
                downloadUrl = "   ",
                downloadPage = "ms-msdt:/id PCWDiagnostic",
            ),
        )
    }

    @Test
    fun disableAutoCapturePreservesExistingFieldsAndSyncsThroughSiteSyncBridge() = runBlocking {
        val tempFile = Files.createTempFile("kmdm-forbidden-sync", ".json").toFile().apply {
            delete()
            deleteOnExit()
        }
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val syncStorage = ExtensionSyncStorage(tempFile, json)
        val existingRule = PerHostSettingsItem(
            host = "www.minecraftmaps.com",
            username = "steve",
            password = "secret-password",
            userAgent = "CustomUA/1.0",
            threadCount = 8,
            speedLimit = 512_000L,
            maxConcurrentDownloads = 2,
            customHeaders = mapOf("X-Api-Key" to "keep-header"),
            autoCapture = true,
            showFloatingBar = true,
        )
        val wildcardRule = PerHostSettingsItem(
            host = "*.minecraftmaps.com",
            threadCount = 4,
            autoCapture = true,
        )
        val manager = PerHostSettingsManager(FakeHostStorage(listOf(existingRule, wildcardRule)))
        val bridgeScope = CoroutineScope(SupervisorJob())
        try {
            val bridge = SiteSyncBridge(bridgeScope, manager, syncStorage)
            bridge.boot()
            delay(60)
            val revBefore = syncStorage.getState().revision

            // 对已有精确主机规则局部关闭 autoCapture：其余字段必须完整保留，通配符规则不得被误改
            val updated = manager.disableAutoCaptureForHost("https://WWW.MINECRAFTMAPS.COM:443/maps/abc")
            assertNotNull(updated)
            assertEquals(false, updated.autoCapture)
            assertEquals("steve", updated.username)
            assertEquals("secret-password", updated.password)
            assertEquals("CustomUA/1.0", updated.userAgent)
            assertEquals(8, updated.threadCount)
            assertEquals(512_000L, updated.speedLimit)
            assertEquals(2, updated.maxConcurrentDownloads)
            assertEquals(mapOf("X-Api-Key" to "keep-header"), updated.customHeaders)
            assertEquals(true, updated.showFloatingBar)

            // 通配符规则保持原样
            assertEquals(true, manager.getStorageData().first { it.host == "*.minecraftmaps.com" }.autoCapture)

            // 全新站点自动新增一条仅关闭 autoCapture 的精确规则
            val createdNew = manager.disableAutoCaptureForHost("[2001:0db8::0001]:8443")
            assertNotNull(createdNew)
            assertEquals("[2001:db8::1]", createdNew.host)
            assertEquals(false, createdNew.autoCapture)
            assertEquals(3, manager.getStorageData().size)

            // 确认 SiteSyncBridge 自动将更新投影到 ExtensionSyncStorage
            delay(100)
            val syncedState = syncStorage.getState()
            assertTrue(syncedState.revision > revBefore, "SiteSyncBridge 应递增同步版本号以通知扩展即时同步")
            val syncedRules = syncedState.profile!!.siteRules
            val syncedMapsRule = syncedRules.first { it.host == "www.minecraftmaps.com" }
            assertEquals(false, syncedMapsRule.autoCapture)
            assertEquals(2, syncedMapsRule.maxConcurrentDownloads)
            assertEquals(8, syncedMapsRule.threadCount)
            assertTrue(syncedMapsRule.hasPassword)
            assertTrue(syncedMapsRule.hasCustomHeaders)
            assertNull(syncedMapsRule.password)

            val syncedIpv6Rule = syncedRules.first { it.host == "[2001:db8::1]" }
            assertEquals(false, syncedIpv6Rule.autoCapture)
        } finally {
            bridgeScope.cancel()
        }
    }

    @Test
    fun persistentForbiddenAndDuplicateToastsShareCapacityProtectionDeduplicationAndMixedHeightStack() {
        val dup1 = SilentDownloadToastItem(
            toastId = "dup-1",
            downloadId = -1L,
            fileName = "app.exe",
            downloadUrl = "https://example.com/app.exe",
            saveFolder = "D:\\Downloads",
            kind = DownloadToastKind.DuplicatePrompt,
            duplicateDialogId = "dlg-1",
        )
        val forb1 = SilentDownloadToastItem(
            toastId = "forb-1",
            downloadId = 101L,
            fileName = "map.zip",
            downloadUrl = "https://cdn.minecraftmaps.com/map.zip",
            downloadPage = "https://www.minecraftmaps.com/maps/1",
            siteHost = "www.minecraftmaps.com",
            kind = DownloadToastKind.ForbiddenPrompt,
        )
        val n1 = SilentDownloadToastItem(toastId = "n-1", downloadId = 1L, fileName = "1.bin", downloadUrl = "https://e/1")
        val n2 = SilentDownloadToastItem(toastId = "n-2", downloadId = 2L, fileName = "2.bin", downloadUrl = "https://e/2")
        val n3 = SilentDownloadToastItem(toastId = "n-3", downloadId = 3L, fileName = "3.bin", downloadUrl = "https://e/3")

        assertTrue(dup1.isPersistent)
        assertTrue(forb1.isPersistent)
        assertFalse(n1.isPersistent)

        // 满载 4 张（1 重名 + 1 403 + 2 普通）再进新普通卡时，优先淘汰最旧普通卡 n-1，保护两张常驻卡
        val r1 = enqueueToastWithCapacity(listOf(dup1, forb1, n1, n2), n3, maxSize = 4)
        assertEquals(listOf("dup-1", "forb-1", "n-2", "n-3"), r1.retained.map { it.toastId })
        assertEquals(listOf("n-1"), r1.evicted.map { it.toastId })

        // 同 downloadId 再次触发 403 提示应原地去重替换，防止刷屏
        val forb1Retry = forb1.copy(toastId = "forb-1-retry")
        val r2 = enqueueToastWithCapacity(r1.retained, forb1Retry, maxSize = 4)
        assertEquals(listOf("dup-1", "n-2", "n-3", "forb-1-retry"), r2.retained.map { it.toastId })
        assertTrue(r2.evicted.isEmpty())

        // 混合高度堆叠验证：Started(106) + DuplicatePrompt(138) + ForbiddenPrompt(156)
        assertEquals(106, cardHeightDpFor(DownloadToastKind.Started))
        assertEquals(138, cardHeightDpFor(DownloadToastKind.DuplicatePrompt))
        assertEquals(156, cardHeightDpFor(DownloadToastKind.ForbiddenPrompt))

        val workArea = WorkAreaBounds(x = 0, y = 0, width = 1920, height = 1040)
        val placements = calculateToastStackPlacements(
            workArea = workArea,
            cardHeightsDp = listOf(
                cardHeightDpFor(DownloadToastKind.Started),
                cardHeightDpFor(DownloadToastKind.DuplicatePrompt),
                cardHeightDpFor(DownloadToastKind.ForbiddenPrompt),
            ),
            uiScale = 1f,
        )
        assertEquals(3, placements.size)
        assertEquals(1040 - 14 - 106, placements[0].targetY)
        assertEquals(placements[0].targetY - 10 - 138, placements[1].targetY)
        assertEquals(placements[1].targetY - 10 - 156, placements[2].targetY)
    }

    @Test
    fun trilingualLocalePropertiesContainAlignedForbiddenKeys() {
        val localesDir = locateLocalesDirectory()
        fun parse(file: File): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            file.readLines(Charsets.UTF_8).forEach { raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) return@forEach
                val idx = line.indexOf('=')
                if (idx > 0) {
                    map[line.substring(0, idx).trim()] = line.substring(idx + 1)
                }
            }
            return map
        }

        val enUs = parse(File(localesDir, "en_US.properties"))
        val zhCn = parse(File(localesDir, "zh_CN.properties"))
        val zhTw = parse(File(localesDir, "zh_TW.properties"))

        assertEquals(enUs.keys, zhCn.keys, "zh_CN.properties 键集合应与 en_US.properties 100% 一致")
        assertEquals(enUs.keys, zhTw.keys, "zh_TW.properties 键集合应与 en_US.properties 100% 一致")

        val expectedNewKeys = listOf(
            "forbidden_download_toast_title",
            "forbidden_download_toast_site_label",
            "forbidden_download_toast_hint",
            "forbidden_download_action_handoff_and_disable",
            "forbidden_download_action_handoff_only",
            "forbidden_download_action_ignore",
            "forbidden_download_handoff_disabled_title",
            "forbidden_download_handoff_disabled_description",
            "forbidden_download_handoff_only_title",
            "forbidden_download_handoff_only_description",
        )
        expectedNewKeys.forEach { key ->
            assertTrue(!enUs[key].isNullOrBlank(), "en_US 缺少词条: $key")
            assertTrue(!zhCn[key].isNullOrBlank(), "zh_CN 缺少词条: $key")
            assertTrue(!zhTw[key].isNullOrBlank(), "zh_TW 缺少词条: $key")
        }

        // 核验核心中文文案与 {{host}} 占位符一致
        assertEquals("下载被站点拒绝 (403)", zhCn["forbidden_download_toast_title"])
        assertEquals("交回浏览器并免捕获", zhCn["forbidden_download_action_handoff_and_disable"])
        assertEquals("仅交回浏览器", zhCn["forbidden_download_action_handoff_only"])
        assertEquals("忽略", zhCn["forbidden_download_action_ignore"])
        assertTrue(enUs["forbidden_download_handoff_disabled_description"]!!.contains("{{host}}"))
        assertTrue(zhCn["forbidden_download_handoff_disabled_description"]!!.contains("{{host}}"))
        assertTrue(zhTw["forbidden_download_handoff_disabled_description"]!!.contains("{{host}}"))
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
