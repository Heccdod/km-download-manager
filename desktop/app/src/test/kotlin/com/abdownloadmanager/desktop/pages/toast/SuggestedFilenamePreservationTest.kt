package com.abdownloadmanager.desktop.pages.toast

import com.abdownloadmanager.shared.downloaderinui.DownloadSize
import com.abdownloadmanager.shared.downloaderinui.LinkCheckerFactory
import com.abdownloadmanager.shared.downloaderinui.add.shouldApplySuggestedName
import com.abdownloadmanager.shared.downloaderinui.http.add.HttpLinkChecker
import com.abdownloadmanager.shared.downloaderinui.http.add.HttpNewDownloadUiChecker
import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.IResponseInfo
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SuggestedFilenamePreservationTest {

    private companion object {
        const val CET_TICKET_URL = "https://cet-bm.neea.edu.cn/Home/DownTestTicket?x=1"
        const val CET_TICKET_NAME = "2026年下半年英语四级笔试准考证(123456).zip"
        const val CET_CONTENT_DISPOSITION =
            "attachment;filename=2026%e5%b9%b4%e4%b8%8b%e5%8d%8a%e5%b9%b4%e8%8b%b1%e8%af%ad%e5%9b%9b%e7%ba%a7%e7%ac%94%e8%af%95%e5%87%86%e8%80%83%e8%af%81(123456).zip"
    }

    private class FakeNonHttpResponseInfo : IResponseInfo {
        override val isSuccessFul: Boolean = true
        override val requiresAuth: Boolean = false
        override val requireBasicAuth: Boolean = false
        override val resumeSupport: Boolean = true
        override val isWebPage: Boolean = false
        override val unsuccessFullException: Throwable? = null
    }

    /**
     * 离线可控的假 HTTP 客户端：不访问任何外网，通过外部回调精确控制探针何时挂起与返回。
     */
    private class ScriptedHttpDownloaderClient(
        private val onHead: suspend (credentials: IHttpDownloadCredentials, start: Long?, end: Long?) -> HttpResponseInfo,
    ) : HttpDownloaderClient() {
        override suspend fun actualHead(
            credentials: IHttpDownloadCredentials,
            start: Long?,
            end: Long?,
        ): HttpResponseInfo = onHead(credentials, start, end)

        override suspend fun actualConnect(
            credentials: IHttpBasedDownloadCredentials,
            start: Long?,
            end: Long?,
        ): Connection<HttpResponseInfo> {
            error("本单测仅验证探针与文件名逻辑，不应触发实际下载连接")
        }
    }

    private fun createLinkCheckerFactory(
        client: HttpDownloaderClient,
    ): LinkCheckerFactory<HttpDownloadCredentials, HttpResponseInfo, DownloadSize.Bytes, HttpLinkChecker> {
        return object : LinkCheckerFactory<HttpDownloadCredentials, HttpResponseInfo, DownloadSize.Bytes, HttpLinkChecker> {
            override fun createLinkChecker(credentials: HttpDownloadCredentials): HttpLinkChecker {
                return HttpLinkChecker(
                    initialCredentials = credentials,
                    client = client,
                )
            }
        }
    }

    private fun createResponse206(
        url: String,
        contentDisposition: String? = null,
        totalLength: Long = 114_793L,
    ): HttpResponseInfo {
        val headers = linkedMapOf(
            "content-length" to "256",
            "content-range" to "bytes 0-255/$totalLength",
            "content-type" to "application/zip",
        )
        if (contentDisposition != null) {
            headers["content-disposition"] = contentDisposition
        }
        return HttpResponseInfo(
            statusCode = 206,
            message = "Partial Content",
            requestUrl = url,
            responseHeaders = headers,
        )
    }

    @Test
    fun shouldApplySuggestedNameCoversAllDecisionBranches() {
        val responseWithoutHeader = createResponse206(url = CET_TICKET_URL, contentDisposition = null)
        val responseWithBlankHeader = createResponse206(url = CET_TICKET_URL, contentDisposition = "attachment;filename=\"   \"")
        val responseWithHeader = createResponse206(url = CET_TICKET_URL, contentDisposition = CET_CONTENT_DISPOSITION)

        // 1. initialName 非空且探针尚未返回（responseInfo == null）：必须拒绝覆盖
        assertFalse(
            shouldApplySuggestedName(
                currentName = CET_TICKET_NAME,
                preserveInitialSuggestedName = true,
                responseInfo = null,
            )
        )

        // 2. HttpResponseInfo 无 Content-Disposition 或仅有空白文件名：拒绝用 URL 尾段兜底名覆盖
        assertFalse(
            shouldApplySuggestedName(
                currentName = CET_TICKET_NAME,
                preserveInitialSuggestedName = true,
                responseInfo = responseWithoutHeader,
            )
        )
        assertFalse(
            shouldApplySuggestedName(
                currentName = CET_TICKET_NAME,
                preserveInitialSuggestedName = true,
                responseInfo = responseWithBlankHeader,
            )
        )

        // 3. HttpResponseInfo 携带真实 Content-Disposition 文件名：允许覆盖
        assertTrue(
            shouldApplySuggestedName(
                currentName = CET_TICKET_NAME,
                preserveInitialSuggestedName = true,
                responseInfo = responseWithHeader,
            )
        )

        // 4. 非 HTTP 协议响应（例如 HLS）：响应到达后允许采用
        assertTrue(
            shouldApplySuggestedName(
                currentName = "initial.m3u8",
                preserveInitialSuggestedName = true,
                responseInfo = FakeNonHttpResponseInfo(),
            )
        )

        // 5. 当前文件名为空或全空白：始终允许填充
        assertTrue(
            shouldApplySuggestedName(
                currentName = "",
                preserveInitialSuggestedName = true,
                responseInfo = null,
            )
        )
        assertTrue(
            shouldApplySuggestedName(
                currentName = "   ",
                preserveInitialSuggestedName = true,
                responseInfo = responseWithoutHeader,
            )
        )

        // 6. preserveInitialSuggestedName == false（初始名为空或用户更换链接）：始终允许更新
        assertTrue(
            shouldApplySuggestedName(
                currentName = CET_TICKET_NAME,
                preserveInitialSuggestedName = false,
                responseInfo = null,
            )
        )
        assertTrue(
            shouldApplySuggestedName(
                currentName = CET_TICKET_NAME,
                preserveInitialSuggestedName = false,
                responseInfo = responseWithoutHeader,
            )
        )
    }

    @Test
    fun httpResponseInfoExtractsPercentEncodedChineseContentDispositionFileName() {
        val withHeader = createResponse206(
            url = CET_TICKET_URL,
            contentDisposition = CET_CONTENT_DISPOSITION,
        )
        assertEquals(CET_TICKET_NAME, withHeader.fileNameFromHeader)
        assertEquals(CET_TICKET_NAME, withHeader.fileName)

        // 无 Content-Disposition 时 fileNameFromHeader 必须为 null，而 fileName 保留 URL 尾段兜底语义
        val withoutHeader = createResponse206(
            url = CET_TICKET_URL,
            contentDisposition = null,
        )
        assertNull(withoutHeader.fileNameFromHeader)
        assertEquals("DownTestTicket", withoutHeader.fileName)

        // 网页响应保留原有 .html 扩展名替换语义
        val htmlResponse = HttpResponseInfo(
            statusCode = 200,
            message = "OK",
            requestUrl = CET_TICKET_URL,
            responseHeaders = mapOf("content-type" to "text/html; charset=utf-8"),
        )
        assertNull(htmlResponse.fileNameFromHeader)
        assertEquals("DownTestTicket.html", htmlResponse.fileName)
    }

    @Test
    fun httpNewDownloadUiCheckerPreservesInitialNameDuringProbeAndFallbackResponse(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm-filename-preserve-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val probeStarted = CompletableDeferred<Unit>()
            val probeGate = CompletableDeferred<HttpResponseInfo>()
            val nextResponse = AtomicReference<HttpResponseInfo?>(null)

            val fakeClient = ScriptedHttpDownloaderClient { credentials, _, _ ->
                if (!probeStarted.isCompleted) {
                    probeStarted.complete(Unit)
                    probeGate.await()
                } else {
                    nextResponse.get() ?: createResponse206(url = credentials.link, contentDisposition = null)
                }
            }

            val checker = HttpNewDownloadUiChecker(
                initialCredentials = HttpDownloadCredentials(link = CET_TICKET_URL),
                linkCheckerFactory = createLinkCheckerFactory(fakeClient),
                initialFolder = tempDir.absolutePath,
                initialName = CET_TICKET_NAME,
                findDownloadItemsBy = { emptyList() },
                scope = scope,
            )

            // 1. 探针已开始（LinkChecker.check() 已执行 setResult(null)），初始文件名绝不能被 DownTestTicket 冲掉
            withTimeout(5_000) {
                probeStarted.await()
            }
            // 给 suggestedName 收集协程一个调度窗口，确保即使已收到 DownTestTicket 也不会覆盖
            delay(100)
            assertEquals(CET_TICKET_NAME, checker.name.value)

            // 2. 探针返回无 Content-Disposition 的 206 响应，仍必须完整保留扩展透传文件名
            val fallback206 = createResponse206(url = CET_TICKET_URL, contentDisposition = null)
            probeGate.complete(fallback206)
            withTimeout(5_000) {
                checker.responseInfo.first { it == fallback206 }
                checker.gettingResponseInfo.first { !it }
            }
            delay(100)
            assertEquals(CET_TICKET_NAME, checker.name.value)

            // 3. 同一链接仅调整附加属性（如 PerHostSettings 补写 User-Agent）时，也不应破坏初始文件名保护
            val uaFallback206 = createResponse206(url = CET_TICKET_URL, contentDisposition = null, totalLength = 114_794L)
            nextResponse.set(uaFallback206)
            checker.credentials.value = HttpDownloadCredentials(
                link = CET_TICKET_URL,
                userAgent = "CustomAgent/1.0",
            )
            withTimeout(5_000) {
                checker.responseInfo.first { it == uaFallback206 }
                checker.gettingResponseInfo.first { !it }
            }
            delay(100)
            assertEquals(CET_TICKET_NAME, checker.name.value)
        } finally {
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun httpNewDownloadUiCheckerUpdatesNameWhenInitialNameIsEmptyOrUserChangesLink(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm-filename-update-test").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // 场景 A：initialName 为空时，探针未返回先用 URL 兜底名，返回 Content-Disposition 后更新为服务端文件名
            val emptyInitProbeStarted = CompletableDeferred<Unit>()
            val emptyInitGate = CompletableDeferred<HttpResponseInfo>()
            val emptyInitClient = ScriptedHttpDownloaderClient { _, _, _ ->
                if (!emptyInitProbeStarted.isCompleted) {
                    emptyInitProbeStarted.complete(Unit)
                }
                emptyInitGate.await()
            }
            val emptyInitChecker = HttpNewDownloadUiChecker(
                initialCredentials = HttpDownloadCredentials(link = CET_TICKET_URL),
                linkCheckerFactory = createLinkCheckerFactory(emptyInitClient),
                initialFolder = tempDir.absolutePath,
                initialName = "",
                findDownloadItemsBy = { emptyList() },
                scope = scope,
            )
            withTimeout(5_000) {
                emptyInitProbeStarted.await()
                emptyInitChecker.name.first { it == "DownTestTicket" }
            }
            assertEquals("DownTestTicket", emptyInitChecker.name.value)

            val responseWithCd = createResponse206(
                url = CET_TICKET_URL,
                contentDisposition = CET_CONTENT_DISPOSITION,
            )
            emptyInitGate.complete(responseWithCd)
            withTimeout(5_000) {
                emptyInitChecker.name.first { it == CET_TICKET_NAME }
            }
            assertEquals(CET_TICKET_NAME, emptyInitChecker.name.value)

            // 场景 B：初始带建议文件名，随后用户在弹窗中手动更换 URL，应正常更新为新链接的兜底名或服务端名
            val newLinkFallbackUrl = "https://cdn.example.com/archive/new-package.tar.gz"
            val newLinkCdUrl = "https://cdn.example.com/download?id=42"
            val switchClient = ScriptedHttpDownloaderClient { credentials, _, _ ->
                when (credentials.link) {
                    CET_TICKET_URL -> createResponse206(url = CET_TICKET_URL, contentDisposition = null)
                    newLinkFallbackUrl -> createResponse206(url = newLinkFallbackUrl, contentDisposition = null)
                    newLinkCdUrl -> createResponse206(
                        url = newLinkCdUrl,
                        contentDisposition = "attachment;filename=release-v2.zip",
                    )
                    else -> createResponse206(url = credentials.link, contentDisposition = null)
                }
            }
            val switchChecker = HttpNewDownloadUiChecker(
                initialCredentials = HttpDownloadCredentials(link = CET_TICKET_URL),
                linkCheckerFactory = createLinkCheckerFactory(switchClient),
                initialFolder = tempDir.absolutePath,
                initialName = CET_TICKET_NAME,
                findDownloadItemsBy = { emptyList() },
                scope = scope,
            )
            withTimeout(5_000) {
                switchChecker.responseInfo.first { it?.requestUrl == CET_TICKET_URL }
                switchChecker.gettingResponseInfo.first { !it }
            }
            assertEquals(CET_TICKET_NAME, switchChecker.name.value)

            // 更换为无 Content-Disposition 的新 URL -> 正常更新为新 URL 的兜底名
            switchChecker.credentials.value = HttpDownloadCredentials(link = newLinkFallbackUrl)
            withTimeout(5_000) {
                switchChecker.name.first { it == "new-package.tar.gz" }
            }
            assertEquals("new-package.tar.gz", switchChecker.name.value)

            // 再更换为带 Content-Disposition 的新 URL -> 正常更新为服务端文件名
            switchChecker.credentials.value = HttpDownloadCredentials(link = newLinkCdUrl)
            withTimeout(5_000) {
                switchChecker.name.first { it == "release-v2.zip" }
            }
            assertEquals("release-v2.zip", switchChecker.name.value)
        } finally {
            scope.cancel()
            tempDir.deleteRecursively()
        }
    }
}
