package ir.amirab.downloader

import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HttpDownloaderClientSingleflightAndPreseedTest {

    private class FakeHttpDownloaderClient(
        private val headHandler: suspend (IHttpDownloadCredentials, Long?, Long?) -> HttpResponseInfo,
    ) : HttpDownloaderClient() {
        val headCallCount = AtomicInteger(0)

        override suspend fun actualHead(
            credentials: IHttpDownloadCredentials,
            start: Long?,
            end: Long?,
        ): HttpResponseInfo {
            headCallCount.incrementAndGet()
            return headHandler(credentials, start, end)
        }

        override suspend fun actualConnect(
            credentials: IHttpBasedDownloadCredentials,
            start: Long?,
            end: Long?,
        ): Connection<HttpResponseInfo> {
            error("not used in probe test")
        }
    }

    private fun sample206(link: String, length: Long = 10_485_760L): HttpResponseInfo {
        return HttpResponseInfo(
            statusCode = 206,
            message = "Partial Content",
            requestUrl = link,
            responseHeaders = linkedMapOf(
                "content-length" to "256",
                "content-range" to "bytes 0-255/$length",
                "accept-ranges" to "bytes",
                "etag" to "\"abc-123\"",
            ),
        )
    }

    @Test
    fun concurrentTestCallsWithSameKeyCoalesceViaSingleflightAndSurviveCallerCancellation() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val client = FakeHttpDownloaderClient { creds, _, _ ->
            started.complete(Unit)
            gate.await()
            sample206(creds.link)
        }
        val creds = HttpDownloadCredentials(
            link = "https://cdn.example.com/pkg.zip",
            headers = mapOf("Cookie" to "sid=1"),
        )

        // 模拟 HttpLinkChecker（callerA）先发起探针，随后 HttpDownloadJob（callerB）并发到来
        val callerA = async { client.test(creds, useCache = false, populateCache = true) }
        started.await()
        val callerB = async { client.test(creds, useCache = true, populateCache = false) }
        delay(30)

        // 即使静默导入关闭对话框取消了 callerA，也不得打断共享 singleflight 探针，callerB 仍应正常拿到唯一结果
        callerA.cancelAndJoin()
        gate.complete(Unit)
        val resultB = callerB.await()

        assertEquals(1, client.headCallCount.get(), "同 ProbeCacheKey 并发 test() 应合并为单次网络请求")
        assertEquals(10_485_760L, resultB.totalLength)
        assertTrue(resultB.resumeSupport)
    }

    @Test
    fun preseedProbeCacheAllowsZeroRttHitRespectsTtlAndRejectsInvalidEntries() = runBlocking {
        val client = FakeHttpDownloaderClient { creds, _, _ ->
            sample206(creds.link, length = 999_999L)
        }
        val creds = HttpDownloadCredentials(link = "https://cdn.example.com/archive.tar.gz")
        val preseeded = HttpResponseInfo(
            statusCode = 206,
            message = "Partial Content",
            requestUrl = creds.link,
            responseHeaders = linkedMapOf(
                "content-length" to "2048000",
                "content-range" to "bytes 0-2047999/2048000",
                "accept-ranges" to "bytes",
            ),
        )

        // 非法或网页响应不得写入预热缓存
        val htmlResponse = HttpResponseInfo(
            statusCode = 200,
            message = "OK",
            requestUrl = creds.link,
            responseHeaders = linkedMapOf(
                "content-length" to "1024",
                "content-type" to "text/html; charset=utf-8",
            ),
        )
        assertFalse(client.preseedProbeCache(creds, htmlResponse))
        assertFalse(
            client.preseedProbeCache(
                creds,
                HttpResponseInfo(200, "OK", creds.link, responseHeaders = linkedMapOf("content-length" to "0")),
            )
        )

        // 合法预热后首次 useCache=true 应 0ms 命中且 0 次网络请求
        assertTrue(client.preseedProbeCache(creds, preseeded, ttlMs = 15_000L))
        val hit = client.test(creds, useCache = true, populateCache = false)
        assertEquals(0, client.headCallCount.get())
        assertEquals(2_048_000L, hit.totalLength)
        assertTrue(hit.resumeSupport)

        // 消费后再次调用将正常发起真实网络探针
        val live = client.test(creds, useCache = true, populateCache = false)
        assertEquals(1, client.headCallCount.get())
        assertEquals(999_999L, live.totalLength)

        // TTL 过期后不得再命中过期预热缓存
        assertTrue(client.preseedProbeCache(creds, preseeded, ttlMs = 1_000L))
        delay(1_080L)
        val afterExpiry = client.test(creds, useCache = true, populateCache = false)
        assertEquals(2, client.headCallCount.get())
        assertEquals(999_999L, afterExpiry.totalLength)
    }
}
