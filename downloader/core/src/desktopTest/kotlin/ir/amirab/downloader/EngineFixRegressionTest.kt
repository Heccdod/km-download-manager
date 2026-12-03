package ir.amirab.downloader

import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.db.DownloadQueuePersistedDataAccess
import ir.amirab.downloader.db.QueueModel
import ir.amirab.downloader.destination.DestWriter
import ir.amirab.downloader.destination.SimpleDownloadDestination
import ir.amirab.downloader.downloaditem.DownloadItemContext
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.downloaditem.hls.HLSPartDownloader
import ir.amirab.downloader.downloaditem.hls.HLSResponseInfo
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.downloader.exception.FileChangedException
import ir.amirab.downloader.exception.ServerPartIsNotTheSameAsWeExpectException
import ir.amirab.downloader.exception.UnSuccessfulResponseException
import ir.amirab.downloader.part.HttpPartDownloader
import ir.amirab.downloader.part.MediaSegment
import ir.amirab.downloader.part.PartDownloadStatus
import ir.amirab.downloader.part.RangedPart
import ir.amirab.downloader.queue.DownloadQueue
import ir.amirab.downloader.queue.QueueEvent
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.downloader.utils.IDiskStat
import ir.amirab.downloader.utils.speedlimiter.OkioCustomizedThrottler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Buffer
import okio.buffer
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineFixRegressionTest {

    private class ScriptedHttpClient(
        private val onConnect: (credentials: IHttpBasedDownloadCredentials, start: Long?, end: Long?) -> Connection<HttpResponseInfo>,
    ) : HttpDownloaderClient() {
        val capturedCredentials = mutableListOf<IHttpBasedDownloadCredentials>()
        override suspend fun actualHead(
            credentials: IHttpDownloadCredentials,
            start: Long?,
            end: Long?,
        ): HttpResponseInfo = error("unused")

        override suspend fun actualConnect(
            credentials: IHttpBasedDownloadCredentials,
            start: Long?,
            end: Long?,
        ): Connection<HttpResponseInfo> {
            capturedCredentials += credentials
            return onConnect(credentials, start, end)
        }
    }

    @Test
    fun httpPartDownloaderFlushesTailUnder512KiBAndRetriesPrematureEof(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_part_tail_").toFile()
        try {
            val outFile = File(tempDir, "tail_ok.bin")
            val totalSize = 128 * 1024L
            val payload = ByteArray(totalSize.toInt()) { ((it * 17 + 3) and 0xFF).toByte() }
            val destination = SimpleDownloadDestination(
                file = outFile,
                appendExtensionToIncompleteDownloads = true,
                downloadId = 1L,
                emptyFileCreator = EmptyFileCreator(
                    diskStat = object : IDiskStat {
                        override fun getRemainingSpace(path: File) = 100_000_000L
                    },
                    useSparseFile = { true }
                ),
            )
            destination.outputSize = totalSize
            destination.prepareFile {}

            val attempt = AtomicInteger(0)
            val client = ScriptedHttpClient { creds, start, end ->
                val curAttempt = attempt.incrementAndGet()
                val reqStart = (start ?: 0L).toInt()
                if (curAttempt == 1) {
                    // 第 1 次仅返回前 40KB 即断开（提前 EOF）
                    val partial = payload.copyOfRange(reqStart, reqStart + 40_960)
                    Connection(
                        source = Buffer().write(partial),
                        contentLength = totalSize - reqStart,
                        responseInfo = HttpResponseInfo(
                            statusCode = 206,
                            message = "Partial Content",
                            requestUrl = creds.link,
                            responseHeaders = mapOf(
                                "content-length" to "${totalSize - reqStart}",
                                "content-range" to "bytes $reqStart-${totalSize - 1}/$totalSize",
                            ),
                        ),
                    )
                } else {
                    // 第 2 次补全剩余部分
                    val rest = payload.copyOfRange(reqStart, totalSize.toInt())
                    Connection(
                        source = Buffer().write(rest),
                        contentLength = rest.size.toLong(),
                        responseInfo = HttpResponseInfo(
                            statusCode = 206,
                            message = "Partial Content",
                            requestUrl = creds.link,
                            responseHeaders = mapOf(
                                "content-length" to "${rest.size}",
                                "content-range" to "bytes $reqStart-${totalSize - 1}/$totalSize",
                            ),
                        ),
                    )
                }
            }

            val part = RangedPart(from = 0L, to = totalSize - 1, current = 0L)
            val downloader = HttpPartDownloader(
                credentials = HttpDownloadCredentials(link = "https://example.com/tail.bin"),
                getDestWriter = { destination.getWriterFor(part) },
                part = part,
                client = client,
                speedLimiters = emptyList(),
                strictMode = true,
                partSplitLock = Any(),
                minPartProvider = { 1024 * 1024L },
                supportsRange = true,
            )

            downloader.start()
            val finalStatus = withTimeout(10_000) {
                downloader.statusFlow.first { it is PartDownloadStatus.Completed }
            }
            assertEquals(PartDownloadStatus.Completed, finalStatus)
            assertEquals(2, attempt.get())

            // 触发 SimpleDownloadDestination 关闭主 Channel，验证 <=512KiB 尾包已在之前完整刷盘
            destination.onPartCancelled(part)
            destination.onAllPartsCompleted()

            assertTrue(outFile.exists())
            assertEquals(totalSize, outFile.length())
            assertContentEquals(payload, outFile.readBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun destWriterUsePropagatesReleaseErrorWithoutSwallowing() {
        val tempDir = Files.createTempDirectory("kmdm_writer_err_").toFile()
        try {
            val file = File(tempDir, "closed_channel.bin").apply { writeBytes(ByteArray(0)) }
            val channel = java.io.RandomAccessFile(file, "rw").channel
            val writer = DestWriter(id = 1L, file = file, seekPos = 0L, fileChannel = channel)
            val data = ByteArray(1024) { 0x5A }
            val thrown = assertFailsWith<IOException> {
                writer.use { w ->
                    w.write(Buffer().write(data), data.size.toLong())
                    // 在 release 刷盘前提前关闭底层 FileChannel 模拟 IO 失败
                    channel.close()
                }
            }
            assertNotNull(thrown)
            assertEquals(0L, writer.lastFlushedOffset)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun httpPartDownloaderRejectsHtmlPageAnd200ResponseOnResume(): Unit = runBlocking {
        val htmlClient = ScriptedHttpClient { creds, _, _ ->
            Connection(
                source = Buffer().writeUtf8("<html>expired</html>"),
                contentLength = 20L,
                responseInfo = HttpResponseInfo(
                    statusCode = 200,
                    message = "OK",
                    requestUrl = creds.link,
                    responseHeaders = mapOf(
                        "content-type" to "text/html; charset=utf-8",
                        "content-length" to "20",
                    ),
                ),
            )
        }
        val htmlDownloader = HttpPartDownloader(
            credentials = HttpDownloadCredentials(link = "https://example.com/archive.zip"),
            getDestWriter = { error("unused") },
            part = RangedPart(from = 0L, to = 19L, current = 0L),
            client = htmlClient,
            speedLimiters = emptyList(),
            strictMode = true,
            partSplitLock = Any(),
            minPartProvider = { 512L },
        )
        assertFailsWith<FileChangedException.GotAWebPage> {
            htmlDownloader.connectAndVerify()
        }

        // 即使 200 OK 返回体长度恰巧与 remainingLength 相同，断点续传 (current > 0) 也必须拒绝非 206
        val spoof200Client = ScriptedHttpClient { creds, _, _ ->
            Connection(
                source = Buffer().writeUtf8("abcdef"),
                contentLength = 512L,
                responseInfo = HttpResponseInfo(
                    statusCode = 200,
                    message = "OK",
                    requestUrl = creds.link,
                    responseHeaders = mapOf("content-length" to "512"),
                ),
            )
        }
        val resumeDownloader = HttpPartDownloader(
            credentials = HttpDownloadCredentials(link = "https://example.com/archive.zip"),
            getDestWriter = { error("unused") },
            part = RangedPart(from = 0L, to = 1023L, current = 512L),
            client = spoof200Client,
            speedLimiters = emptyList(),
            strictMode = true,
            partSplitLock = Any(),
            minPartProvider = { 512L },
        )
        assertFailsWith<ServerPartIsNotTheSameAsWeExpectException> {
            resumeDownloader.connectAndVerify()
        }
    }

    @Test
    fun hlsStripsCrossOriginAuthAndRejectsNon2xxOrTruncatedSegment(): Unit = runBlocking {
        val crossOriginClient = ScriptedHttpClient { creds, _, _ ->
            Connection(
                source = Buffer().write(ByteArray(100)),
                contentLength = 100L,
                responseInfo = HttpResponseInfo(
                    statusCode = 200,
                    message = "OK",
                    requestUrl = creds.link,
                    responseHeaders = mapOf("content-length" to "100"),
                ),
            )
        }
        val seg = MediaSegment(
            segmentIndex = 1L,
            link = "https://cdn-other.thirdparty.test/seg1.ts",
            duration = 5.0,
        )
        val parent = HttpDownloadCredentials(
            link = "https://auth.origin.test/master.m3u8",
            headers = mapOf("Cookie" to "secret=1", "Authorization" to "Bearer tok"),
            username = "user",
            password = "pwd",
            userAgent = "UA/1",
        )
        val hlsCross = HLSPartDownloader(
            part = seg,
            getDestWriter = { error("unused") },
            baseURL = "https://auth.origin.test/master.m3u8",
            client = crossOriginClient,
            speedLimiters = emptyList(),
            parentCredentials = parent,
        )
        hlsCross.connectAndVerify().close()
        val captured = crossOriginClient.capturedCredentials.single()
        assertNull(captured.headers)
        assertNull(captured.username)
        assertNull(captured.password)
        assertEquals("UA/1", captured.userAgent)

        // 未加密分片第 1 次被服务端截断时应重试而不标为 Completed，第 2 次满长度才完成
        val hlsTmpDir = Files.createTempDirectory("kmdm_hls_trunc_").toFile()
        try {
            val hlsAttempt = AtomicInteger(0)
            val truncPayload = ByteArray(100) { 0x33 }
            val truncClient = ScriptedHttpClient { creds, _, _ ->
                val body = if (hlsAttempt.incrementAndGet() == 1) truncPayload.copyOfRange(0, 40) else truncPayload
                Connection(
                    source = Buffer().write(body),
                    contentLength = 100L,
                    responseInfo = HttpResponseInfo(
                        statusCode = 200,
                        message = "OK",
                        requestUrl = creds.link,
                        responseHeaders = mapOf("content-length" to "100"),
                    ),
                )
            }
            val truncSeg = MediaSegment(segmentIndex = 9L, link = "https://auth.origin.test/seg9.ts", duration = 2.0)
            val outSegFile = File(hlsTmpDir, "seg9.ts")
            val truncDownloader = HLSPartDownloader(
                part = truncSeg,
                getDestWriter = {
                    outSegFile.parentFile?.mkdirs()
                    if (!outSegFile.exists()) outSegFile.createNewFile()
                    val ch = java.io.RandomAccessFile(outSegFile, "rw").channel
                    DestWriter(id = truncSeg.getID(), file = outSegFile, seekPos = 0L, fileChannel = ch)
                },
                baseURL = "https://auth.origin.test/master.m3u8",
                client = truncClient,
                speedLimiters = emptyList(),
            )
            truncDownloader.start()
            withTimeout(10_000) {
                truncDownloader.statusFlow.first { it is PartDownloadStatus.Completed }
            }
            assertTrue(truncSeg.isCompleted)
            assertEquals(2, hlsAttempt.get())
        } finally {
            hlsTmpDir.deleteRecursively()
        }

        // 非 2xx 应抛出 UnSuccessfulResponseException，而非 CancellationException
        val errClient = ScriptedHttpClient { creds, _, _ ->
            Connection(
                source = Buffer(),
                contentLength = 0L,
                responseInfo = HttpResponseInfo(
                    statusCode = 403,
                    message = "Forbidden",
                    requestUrl = creds.link,
                ),
            )
        }
        val hls403 = HLSPartDownloader(
            part = MediaSegment(segmentIndex = 2L, link = "https://auth.origin.test/seg2.ts", duration = 5.0),
            getDestWriter = { error("unused") },
            baseURL = "https://auth.origin.test/master.m3u8",
            client = errClient,
            speedLimiters = emptyList(),
        )
        assertFailsWith<UnSuccessfulResponseException> {
            hls403.connectAndVerify()
        }

        // Master -> 跨域 Variant 也应剥离 headers/auth
        val masterM3u8 = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=2000000
            https://cdn.elsewhere.test/media.m3u8
        """.trimIndent().encodeToByteArray()
        val mediaM3u8 = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.0,
            s1.ts
        """.trimIndent().encodeToByteArray()
        val variantClient = ScriptedHttpClient { creds, _, _ ->
            val body = if (creds.link.contains("origin")) masterM3u8 else mediaM3u8
            Connection(
                source = Buffer().write(body),
                contentLength = body.size.toLong(),
                responseInfo = HttpResponseInfo(
                    statusCode = 200,
                    message = "OK",
                    requestUrl = creds.link,
                    responseHeaders = mapOf("content-type" to "application/vnd.apple.mpegurl"),
                ),
            )
        }
        HLSResponseInfo.fetchResolvedPlaylist(variantClient, parent)
        assertEquals(2, variantClient.capturedCredentials.size)
        assertNull(variantClient.capturedCredentials[1].headers)
        assertNull(variantClient.capturedCredentials[1].username)
        assertNull(variantClient.capturedCredentials[1].password)
    }

    @Test
    fun throttlerRefundRestoresBandwidthAndQueueStaysActiveWhenHostConcurrencyBlocked(): Unit = runBlocking {
        val throttler = OkioCustomizedThrottler()
        throttler.bytesPerSecond(16_384L)
        val granted = throttler.take(8_192L)
        throttler.refund(granted)
        val second = throttler.take(8_192L)
        assertEquals(8_192L, second)

        val testScope = CoroutineScope(SupervisorJob())
        try {
            val activeIds = ConcurrentHashMap.newKeySet<Long>().apply { add(99L) }
            val startedOrder = Collections.synchronizedList(mutableListOf<Long>())
            val events = MutableSharedFlow<DownloadManagerEvents>(extraBufferCapacity = 32)
            val queueEvents = Collections.synchronizedList(mutableListOf<QueueEvent>())
            val siteById = mapOf(99L to "siteA.test", 100L to "siteA.test")

            val control = object : DownloadManagerMinimalControl {
                override val listOfJobsEvents = events
                override suspend fun startJob(id: Long, context: DownloadItemContext) {
                    activeIds.add(id)
                    startedOrder.add(id)
                }

                override suspend fun stopJob(id: Long, context: DownloadItemContext) {
                    activeIds.remove(id)
                }

                override fun canActivateJob(id: Long): Boolean = id == 100L
                override fun canStartJobByHostConcurrency(id: Long, pendingActiveIds: Set<Long>): Boolean {
                    val host = siteById[id] ?: return true
                    val count = (activeIds + pendingActiveIds).count { it != id && siteById[it] == host }
                    return count < 1
                }
            }
            val db = object : DownloadQueuePersistedDataAccess {
                var model = QueueModel(
                    id = 1L,
                    name = "q",
                    maxConcurrent = 2,
                    queueItems = listOf(100L),
                    stopQueueOnEmpty = true,
                )
                override suspend fun setModel(queue: QueueModel) { model = queue }
                override suspend fun getModel(): QueueModel = model
            }

            val queue = DownloadQueue(db.model, db, control) { queueEvents += it }
            queue.boot()
            queue.start()
            delay(700)

            // 即使 stopQueueOnEmpty=true，因外部任务 99L 占用 siteA 并发，队列不应关闭，也不能发送空事件
            assertTrue(queue.isQueueActive, "Queue should stay active while waiting on host concurrency")
            assertTrue(startedOrder.isEmpty())
            assertTrue(queueEvents.none { it is QueueEvent.OnQueueBecomesEmpty })

            // 外部任务 99L 完成释放站点并发后，队列应被唤醒并拉起 100L
            activeIds.remove(99L)
            events.tryEmit(
                DownloadManagerEvents.OnJobCompleted(
                    HttpDownloadItem(id = 99L, folder = ".", name = "99.bin", link = "https://siteA.test/99.bin"),
                    EmptyContext,
                )
            )
            delay(700)
            assertEquals(listOf(100L), startedOrder)
            queue.dispose()
        } finally {
            testScope.cancel()
        }
    }
}
