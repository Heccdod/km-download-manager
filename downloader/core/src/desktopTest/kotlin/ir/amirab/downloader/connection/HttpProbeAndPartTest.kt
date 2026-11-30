package ir.amirab.downloader.connection

import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.downloader.part.HttpPartDownloader
import ir.amirab.downloader.part.RangedPart
import kotlinx.coroutines.runBlocking
import okio.Buffer
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class HttpProbeAndPartTest {

    private class FakeHttpDownloaderClient(
        private val onHead: (start: Long?, end: Long?) -> HttpResponseInfo,
        private val onConnect: (start: Long?, end: Long?) -> Connection<HttpResponseInfo> = { _, _ ->
            error("not used")
        },
    ) : HttpDownloaderClient() {
        val headCalls = mutableListOf<Pair<Long?, Long?>>()
        val connectCalls = mutableListOf<Pair<Long?, Long?>>()

        override suspend fun actualHead(
            credentials: IHttpDownloadCredentials,
            start: Long?,
            end: Long?,
        ): HttpResponseInfo {
            headCalls += start to end
            return onHead(start, end)
        }

        override suspend fun actualConnect(
            credentials: IHttpBasedDownloadCredentials,
            start: Long?,
            end: Long?,
        ): Connection<HttpResponseInfo> {
            connectCalls += start to end
            return onConnect(start, end)
        }
    }

    @Test
    fun oneShotProbeCacheAndSmartFallback() = runBlocking {
        val cred = HttpDownloadCredentials(link = "https://example.com/file.bin")
        val ok206 = HttpResponseInfo(
            statusCode = 206,
            message = "Partial Content",
            requestUrl = cred.link,
            responseHeaders = mapOf(
                "content-length" to "256",
                "content-range" to "bytes 0-255/1024",
            ),
        )
        val cachedClient = FakeHttpDownloaderClient(
            onHead = { _, _ -> ok206 }
        )

        val first = cachedClient.test(cred)
        assertEquals(1, cachedClient.headCalls.size)
        assertEquals(1024L, first.totalLength)

        val second = cachedClient.test(cred, useCache = true, populateCache = false)
        assertEquals(1, cachedClient.headCalls.size)
        assertEquals(first, second)

        val third = cachedClient.test(cred, useCache = true, populateCache = false)
        assertEquals(2, cachedClient.headCalls.size)
        assertEquals(ok206, third)

        val timeoutClient = FakeHttpDownloaderClient(
            onHead = { _, _ -> throw SocketTimeoutException("read timed out") }
        )
        assertFailsWith<SocketTimeoutException> {
            timeoutClient.test(cred)
        }
        assertEquals(1, timeoutClient.headCalls.size)

        val fallbackClient = FakeHttpDownloaderClient(
            onHead = { start, _ ->
                if (start != null) {
                    HttpResponseInfo(
                        statusCode = 416,
                        message = "Range Not Satisfiable",
                        requestUrl = cred.link,
                    )
                } else {
                    HttpResponseInfo(
                        statusCode = 200,
                        message = "OK",
                        requestUrl = cred.link,
                        responseHeaders = mapOf("content-length" to "512"),
                    )
                }
            }
        )
        val fallbackResp = fallbackClient.test(cred)
        assertEquals(2, fallbackClient.headCalls.size)
        assertEquals(200, fallbackResp.statusCode)
        assertEquals(512L, fallbackResp.totalLength)
    }

    @Test
    fun blindPartWithoutRangeAndStrictModeFalseWork() = runBlocking {
        val cred = HttpDownloadCredentials(link = "https://example.com/stream.bin")
        val client = FakeHttpDownloaderClient(
            onHead = { _, _ -> error("not used") },
            onConnect = { _, _ ->
                Connection(
                    source = Buffer(),
                    contentLength = 1024L,
                    responseInfo = HttpResponseInfo(
                        statusCode = 200,
                        message = "OK",
                        requestUrl = cred.link,
                        responseHeaders = mapOf("content-length" to "1024"),
                    ),
                )
            }
        )

        val blindDownloader = HttpPartDownloader(
            credentials = cred,
            getDestWriter = { error("not used") },
            part = RangedPart(from = 0L, to = null, current = 0L),
            client = client,
            speedLimiters = emptyList(),
            strictMode = true,
            partSplitLock = Any(),
            minPartProvider = { 512L },
            supportsRange = false,
        )
        blindDownloader.connectAndVerify().close()
        assertEquals(1, client.connectCalls.size)
        assertNull(client.connectCalls[0].first)
        assertNull(client.connectCalls[0].second)

        val nonStrictDownloader = HttpPartDownloader(
            credentials = cred,
            getDestWriter = { error("not used") },
            part = RangedPart(from = 0L, to = 4095L, current = 0L),
            client = client,
            speedLimiters = emptyList(),
            strictMode = false,
            partSplitLock = Any(),
            minPartProvider = { 512L },
            supportsRange = true,
        )
        nonStrictDownloader.connectAndVerify().close()
        assertEquals(2, client.connectCalls.size)
    }
}
