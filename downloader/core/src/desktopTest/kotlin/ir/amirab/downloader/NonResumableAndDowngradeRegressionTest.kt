package ir.amirab.downloader

import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.db.IDownloadListDb
import ir.amirab.downloader.db.IDownloadPartListDb
import ir.amirab.downloader.destination.SimpleDownloadDestination
import ir.amirab.downloader.downloaditem.DownloadJobStatus
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadJob
import ir.amirab.downloader.downloaditem.http.HttpDownloader
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.downloader.exception.ServerResumeSupportChangeException
import ir.amirab.downloader.exception.TooManyErrorException
import ir.amirab.downloader.part.HttpPartDownloader
import ir.amirab.downloader.part.PartDownloadStatus
import ir.amirab.downloader.part.Parts
import ir.amirab.downloader.part.RangedPart
import ir.amirab.downloader.part.RangedParts
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.downloader.utils.IDiskStat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Buffer
import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NonResumableAndDowngradeRegressionTest {

    private class InMemoryDownloadListDb : IDownloadListDb {
        private val items = ConcurrentHashMap<Long, IDownloadItem>()
        private val lastId = AtomicLong(0L)

        override suspend fun getAll(): List<IDownloadItem> = items.values.toList()
        override suspend fun getById(id: Long): IDownloadItem? = items[id]
        override suspend fun add(item: IDownloadItem) {
            items[item.id] = item
            lastId.updateAndGet { maxOf(it, item.id) }
        }

        override suspend fun update(item: IDownloadItem) {
            items[item.id] = item
        }

        override suspend fun remove(item: IDownloadItem) {
            items.remove(item.id)
        }

        override suspend fun removeById(itemId: Long) {
            items.remove(itemId)
        }

        override suspend fun getLastId(): Long = lastId.get()
    }

    private class InMemoryPartListDb : IDownloadPartListDb {
        private val parts = ConcurrentHashMap<Long, Parts>()
        override suspend fun getParts(id: Long): Parts? = parts[id]
        override suspend fun setParts(id: Long, parts: Parts) {
            this.parts[id] = parts
        }

        override suspend fun clear() {
            parts.clear()
        }

        override suspend fun removeParts(id: Long) {
            parts.remove(id)
        }
    }

    private class ScriptedHttpClient(
        private val onHead: (start: Long?, end: Long?) -> HttpResponseInfo,
        private val onConnect: (start: Long?, end: Long?) -> Connection<HttpResponseInfo>,
    ) : HttpDownloaderClient() {
        val connectRanges: MutableList<Pair<Long?, Long?>> = Collections.synchronizedList(mutableListOf())

        override suspend fun actualHead(
            credentials: IHttpDownloadCredentials,
            start: Long?,
            end: Long?,
        ): HttpResponseInfo = onHead(start, end)

        override suspend fun actualConnect(
            credentials: IHttpBasedDownloadCredentials,
            start: Long?,
            end: Long?,
        ): Connection<HttpResponseInfo> {
            connectRanges += start to end
            return onConnect(start, end)
        }
    }

    private fun createManager(
        dataDir: File,
        client: HttpDownloaderClient,
        dlDb: InMemoryDownloadListDb = InMemoryDownloadListDb(),
        partDb: InMemoryPartListDb = InMemoryPartListDb(),
    ): Triple<DownloadManager, InMemoryDownloadListDb, InMemoryPartListDb> {
        val registry = DownloaderRegistry().apply {
            add(HttpDownloader(lazyOf(client)))
        }
        val manager = DownloadManager(
            dlListDb = dlDb,
            partListDb = partDb,
            settings = DownloadSettings(
                defaultThreadCount = 4,
                minPartSize = 1024L,
                appendExtensionToIncompleteDownloads = true,
            ),
            emptyFileCreator = EmptyFileCreator(
                diskStat = object : IDiskStat {
                    override fun getRemainingSpace(path: File): Long = Long.MAX_VALUE
                },
                useSparseFile = { false },
            ),
            downloaderRegistry = registry,
            downloadDataFolder = dataDir,
        )
        return Triple(manager, dlDb, partDb)
    }

    @Test
    fun zeroByteConcurrentTaskAutoDowngradesToSingleConnectionWhenServerReturns200(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_downgrade_0b_").toFile()
        try {
            val payload = ByteArray(16_384) { ((it * 31 + 7) and 0xFF).toByte() }
            val link = "https://cet.example.edu/DownTestTicket"
            val client = ScriptedHttpClient(
                onHead = { _, _ ->
                    // 实测源站忽略 Range，返回 200 OK（不支持断点续传）
                    HttpResponseInfo(
                        statusCode = 200,
                        message = "OK",
                        requestUrl = link,
                        responseHeaders = mapOf("content-length" to "${payload.size}"),
                    )
                },
                onConnect = { start, end ->
                    // 降级后不应再携带 Range 头
                    assertNull(start, "降级单连接后不应发送 Range start")
                    assertNull(end, "降级单连接后不应发送 Range end")
                    Connection(
                        source = Buffer().write(payload),
                        contentLength = payload.size.toLong(),
                        responseInfo = HttpResponseInfo(
                            statusCode = 200,
                            message = "OK",
                            requestUrl = link,
                            responseHeaders = mapOf("content-length" to "${payload.size}"),
                        ),
                    )
                },
            )
            val dlDb = InMemoryDownloadListDb()
            val partDb = InMemoryPartListDb()
            val item = HttpDownloadItem(
                link = link,
                id = 10L,
                folder = tempDir.absolutePath,
                name = "ticket.zip",
                contentLength = payload.size.toLong(),
            )
            dlDb.add(item)
            // 模拟先前预填 206 已拆分出 4 个 0 字节分片，actualBoot 会将 supportsConcurrent 设为 true
            partDb.setParts(
                item.id,
                RangedParts(
                    listOf(
                        RangedPart(0L, 4095L, 0L),
                        RangedPart(4096L, 8191L, 4096L),
                        RangedPart(8192L, 12287L, 8192L),
                        RangedPart(12288L, 16383L, 12288L),
                    )
                ),
            )

            val (manager, _, _) = createManager(tempDir, client, dlDb, partDb)
            val job = HttpDownloadJob(item, manager, client)
            try {
                job.resume()
                val finalStatus = withTimeout(10_000) {
                    job.status.first { it is DownloadJobStatus.Finished || it is DownloadJobStatus.Canceled }
                }
                assertEquals(DownloadJobStatus.Finished, finalStatus)
                assertEquals(false, job.supportsConcurrent)
                assertEquals(1, job.getParts().size)
                assertEquals(DownloadStatus.Completed, item.status)
                val outFile = File(tempDir, "ticket.zip")
                assertTrue(outFile.exists())
                assertContentEquals(payload, outFile.readBytes())
            } finally {
                job.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun partialProgressConcurrentTaskStillThrowsServerResumeSupportChangeException(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_downgrade_gt0_").toFile()
        try {
            val link = "https://cdn.example.com/archive.bin"
            val client = ScriptedHttpClient(
                onHead = { _, _ ->
                    HttpResponseInfo(
                        statusCode = 200,
                        message = "OK",
                        requestUrl = link,
                        responseHeaders = mapOf("content-length" to "16384"),
                    )
                },
                onConnect = { _, _ -> error("不应在抛 ServerResumeSupportChangeException 后继续建连") },
            )
            val dlDb = InMemoryDownloadListDb()
            val partDb = InMemoryPartListDb()
            val item = HttpDownloadItem(
                link = link,
                id = 11L,
                folder = tempDir.absolutePath,
                name = "archive.bin",
                contentLength = 16384L,
            )
            dlDb.add(item)
            // 已有 1024 字节进度，禁止静默清空进度
            partDb.setParts(
                item.id,
                RangedParts(
                    listOf(
                        RangedPart(0L, 8191L, 1024L),
                        RangedPart(8192L, 16383L, 8192L),
                    )
                ),
            )

            val (manager, _, _) = createManager(tempDir, client, dlDb, partDb)
            val job = HttpDownloadJob(item, manager, client)
            try {
                job.resume()
                val finalStatus = withTimeout(10_000) {
                    job.status.first { it is DownloadJobStatus.Canceled || it is DownloadJobStatus.Finished }
                }
                val canceled = assertIs<DownloadJobStatus.Canceled>(finalStatus)
                val rootCause = (canceled.e as? TooManyErrorException)?.cause ?: canceled.e
                assertIs<ServerResumeSupportChangeException>(rootCause)
                assertEquals(1024L, job.getDownloadedSize())
            } finally {
                job.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun nonResumableKnownLengthOmitsRangeHeader(): Unit = runBlocking {
        val link = "https://cet.example.edu/DownTestTicket"
        val totalSize = 114_790L
        val client = ScriptedHttpClient(
            onHead = { _, _ -> error("unused") },
            onConnect = { _, _ ->
                Connection(
                    source = Buffer(),
                    contentLength = totalSize,
                    responseInfo = HttpResponseInfo(
                        statusCode = 200,
                        message = "OK",
                        requestUrl = link,
                        responseHeaders = mapOf("content-length" to "$totalSize"),
                    ),
                )
            },
        )
        val downloader = HttpPartDownloader(
            credentials = HttpDownloadCredentials(link = link),
            getDestWriter = { error("unused") },
            part = RangedPart(from = 0L, to = totalSize - 1, current = 0L),
            client = client,
            speedLimiters = emptyList(),
            strictMode = true,
            partSplitLock = Any(),
            minPartProvider = { 512L },
            supportsRange = false,
        )
        downloader.connectAndVerify().close()
        assertEquals(1, client.connectRanges.size)
        assertNull(client.connectRanges[0].first)
        assertNull(client.connectRanges[0].second)
    }

    @Test
    fun nonResumablePrematureEofAt89PercentResetsToZeroRetriesAndTruncatesShorterDynamicResponse(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_nonresumable_89pct_").toFile()
        try {
            val link = "https://cet.example.edu/DownTestTicket"
            val initialTotal = 114_790 // 112.1 KiB
            val cutoffBytes = 103_116  // ~89.8% (100.7 KiB)
            val staleAttemptPayload = ByteArray(cutoffBytes) { 0xEE.toByte() }
            val shorterDynamicPayload = ByteArray(90_000) { ((it * 13 + 5) and 0xFF).toByte() }
            val attempt = AtomicInteger(0)

            val client = ScriptedHttpClient(
                onHead = { _, _ ->
                    HttpResponseInfo(
                        statusCode = 200,
                        message = "OK",
                        requestUrl = link,
                        responseHeaders = mapOf("content-length" to "$initialTotal"),
                    )
                },
                onConnect = { start, end ->
                    // 每一次请求都不得带 Range 头
                    assertNull(start, "不可续传重试也不得发送 Range start")
                    assertNull(end, "不可续传重试也不得发送 Range end")
                    if (attempt.incrementAndGet() == 1) {
                        // 第 1 次：宣称 114790 字节，但 89% (103116 字节) 处提前 EOF
                        Connection(
                            source = Buffer().write(staleAttemptPayload),
                            contentLength = initialTotal.toLong(),
                            responseInfo = HttpResponseInfo(
                                statusCode = 200,
                                message = "OK",
                                requestUrl = link,
                                responseHeaders = mapOf("content-length" to "$initialTotal"),
                            ),
                        )
                    } else {
                        // 第 2 次：动态重新生成 90000 字节（短于第 1 次残留的 103116 字节）并完整下完
                        Connection(
                            source = Buffer().write(shorterDynamicPayload),
                            contentLength = shorterDynamicPayload.size.toLong(),
                            responseInfo = HttpResponseInfo(
                                statusCode = 200,
                                message = "OK",
                                requestUrl = link,
                                responseHeaders = mapOf("content-length" to "${shorterDynamicPayload.size}"),
                            ),
                        )
                    }
                },
            )

            val dlDb = InMemoryDownloadListDb()
            val partDb = InMemoryPartListDb()
            val item = HttpDownloadItem(
                link = link,
                id = 20L,
                folder = tempDir.absolutePath,
                name = "DownTestTicket.zip",
            )
            dlDb.add(item)
            val (manager, _, _) = createManager(tempDir, client, dlDb, partDb)
            val job = HttpDownloadJob(item, manager, client)
            try {
                job.resume()
                val finalStatus = withTimeout(15_000) {
                    job.status.first { it is DownloadJobStatus.Finished || it is DownloadJobStatus.Canceled }
                }
                assertEquals(DownloadJobStatus.Finished, finalStatus)
                assertEquals(2, attempt.get())
                assertEquals(shorterDynamicPayload.size.toLong(), item.contentLength)
                assertEquals(shorterDynamicPayload.size.toLong(), job.getDownloadedSize())

                val outFile = File(tempDir, "DownTestTicket.zip")
                assertTrue(outFile.exists())
                assertEquals(
                    shorterDynamicPayload.size.toLong(),
                    outFile.length(),
                    "重写短于上次残留长度时必须截断文件，杜绝尾部残留旧字节损坏 PDF/ZIP",
                )
                assertContentEquals(shorterDynamicPayload, outFile.readBytes())
            } finally {
                job.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun nonResumableDynamicLargerAndChunked200ResponsesCompleteCleanly(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_nonresumable_dyn_").toFile()
        try {
            // 场景 A：动态响应长度变长（100_000 -> 120_000）且第 2 次仍会校验提前 EOF，第 3 次完整完成
            val linkLarger = "https://cet.example.edu/DownTestTicket?case=larger"
            val largerPayload = ByteArray(120_000) { ((it * 7 + 1) and 0xFF).toByte() }
            val largerAttempt = AtomicInteger(0)
            val largerClient = ScriptedHttpClient(
                onHead = { _, _ ->
                    HttpResponseInfo(
                        statusCode = 200,
                        message = "OK",
                        requestUrl = linkLarger,
                        responseHeaders = mapOf("content-length" to "100000"),
                    )
                },
                onConnect = { start, end ->
                    assertNull(start)
                    assertNull(end)
                    when (largerAttempt.incrementAndGet()) {
                        1 -> Connection(
                            source = Buffer().write(largerPayload.copyOfRange(0, 60_000)),
                            contentLength = 120_000L,
                            responseInfo = HttpResponseInfo(
                                statusCode = 200,
                                message = "OK",
                                requestUrl = linkLarger,
                                responseHeaders = mapOf("content-length" to "120000"),
                            ),
                        )

                        else -> Connection(
                            source = Buffer().write(largerPayload),
                            contentLength = 120_000L,
                            responseInfo = HttpResponseInfo(
                                statusCode = 200,
                                message = "OK",
                                requestUrl = linkLarger,
                                responseHeaders = mapOf("content-length" to "120000"),
                            ),
                        )
                    }
                },
            )

            val outLarger = File(tempDir, "larger.pdf")
            val destLarger = SimpleDownloadDestination(
                file = outLarger,
                appendExtensionToIncompleteDownloads = true,
                downloadId = 31L,
                emptyFileCreator = EmptyFileCreator(
                    diskStat = object : IDiskStat {
                        override fun getRemainingSpace(path: File): Long = Long.MAX_VALUE
                    },
                    useSparseFile = { false },
                ),
            )
            destLarger.outputSize = IDownloadItem.LENGTH_UNKNOWN
            destLarger.prepareFile {}

            val updatedLengths = Collections.synchronizedList(mutableListOf<Long>())
            val partLarger = RangedPart(from = 0L, to = 99_999L, current = 0L)
            val downloaderLarger = HttpPartDownloader(
                credentials = HttpDownloadCredentials(link = linkLarger),
                getDestWriter = { destLarger.getWriterFor(partLarger) },
                part = partLarger,
                client = largerClient,
                speedLimiters = emptyList(),
                strictMode = true,
                partSplitLock = Any(),
                minPartProvider = { 1024L },
                supportsRange = false,
                onNonResumableContentLengthChanged = { updatedLengths += it },
            )
            downloaderLarger.start()
            val statusLarger = withTimeout(10_000) {
                downloaderLarger.statusFlow.first { it is PartDownloadStatus.Completed }
            }
            assertEquals(PartDownloadStatus.Completed, statusLarger)
            assertEquals(2, largerAttempt.get(), "第 1 次 60000/120000 提前 EOF 必须被捕获并触发第 2 次重下")
            assertTrue(120_000L in updatedLengths)
            destLarger.onPartCancelled(partLarger)
            destLarger.onAllPartsCompleted()
            assertContentEquals(largerPayload, outLarger.readBytes())

            // 场景 B：第 1 次 89% EOF 写下 90_000 字节，第 2 次改为 Transfer-Encoding: chunked (contentLength=-1) 流式返回 70_000 字节
            val linkChunked = "https://cet.example.edu/DownTestTicket?case=chunked"
            val chunkedPayload = ByteArray(70_000) { ((it * 23 + 9) and 0xFF).toByte() }
            val chunkedAttempt = AtomicInteger(0)
            val chunkedClient = ScriptedHttpClient(
                onHead = { _, _ ->
                    HttpResponseInfo(
                        statusCode = 200,
                        message = "OK",
                        requestUrl = linkChunked,
                        responseHeaders = mapOf("content-length" to "100000"),
                    )
                },
                onConnect = { start, end ->
                    assertNull(start)
                    assertNull(end)
                    if (chunkedAttempt.incrementAndGet() == 1) {
                        Connection(
                            source = Buffer().write(ByteArray(90_000) { 0xAA.toByte() }),
                            contentLength = 100_000L,
                            responseInfo = HttpResponseInfo(
                                statusCode = 200,
                                message = "OK",
                                requestUrl = linkChunked,
                                responseHeaders = mapOf("content-length" to "100000"),
                            ),
                        )
                    } else {
                        Connection(
                            source = Buffer().write(chunkedPayload),
                            contentLength = -1L,
                            responseInfo = HttpResponseInfo(
                                statusCode = 200,
                                message = "OK",
                                requestUrl = linkChunked,
                                responseHeaders = mapOf("transfer-encoding" to "chunked"),
                            ),
                        )
                    }
                },
            )

            val dlDb = InMemoryDownloadListDb()
            val partDb = InMemoryPartListDb()
            val chunkedItem = HttpDownloadItem(
                link = linkChunked,
                id = 32L,
                folder = tempDir.absolutePath,
                name = "chunked_ticket.pdf",
            )
            dlDb.add(chunkedItem)
            val (manager, _, _) = createManager(tempDir, chunkedClient, dlDb, partDb)
            val chunkedJob = HttpDownloadJob(chunkedItem, manager, chunkedClient)
            try {
                chunkedJob.resume()
                val chunkedStatus = withTimeout(15_000) {
                    chunkedJob.status.first { it is DownloadJobStatus.Finished || it is DownloadJobStatus.Canceled }
                }
                assertEquals(DownloadJobStatus.Finished, chunkedStatus)
                assertEquals(2, chunkedAttempt.get())
                assertEquals(chunkedPayload.size.toLong(), chunkedItem.contentLength)
                val outChunked = File(tempDir, "chunked_ticket.pdf")
                assertEquals(chunkedPayload.size.toLong(), outChunked.length())
                assertContentEquals(chunkedPayload, outChunked.readBytes())
            } finally {
                chunkedJob.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    /**
     * 模拟将 Range end 误按左闭右开 [start, end) 处理的服务端（如 cet-bm.neea.edu.cn）：
     * - 显式 end 且 start == end：返回 206、Content-Length: 0、无 Content-Range、空响应体
     * - 显式 end 且 start < end：返回 206、Content-Range: bytes start-(end-1)/total，少发 1 字节
     * - 开放区间 end == null：返回 206、Content-Range: bytes start-(total-1)/total，完整返回至文件末尾
     */
    private fun createExclusiveEndServerClient(
        link: String,
        payload: ByteArray,
    ): ScriptedHttpClient {
        val total = payload.size
        fun buildRangeResponse(start: Long?, end: Long?): Pair<HttpResponseInfo, ByteArray> {
            val s = (start ?: 0L).toInt()
            if (end == null) {
                val slice = payload.copyOfRange(s, total)
                val info = HttpResponseInfo(
                    statusCode = 206,
                    message = "Partial Content",
                    requestUrl = link,
                    responseHeaders = mapOf(
                        "accept-ranges" to "bytes",
                        "content-range" to "bytes $s-${total - 1}/$total",
                        "content-length" to "${slice.size}",
                    ),
                )
                return info to slice
            }
            if (s.toLong() == end) {
                val info = HttpResponseInfo(
                    statusCode = 206,
                    message = "Partial Content",
                    requestUrl = link,
                    responseHeaders = mapOf(
                        "accept-ranges" to "bytes",
                        "content-length" to "0",
                    ),
                )
                return info to ByteArray(0)
            }
            val lastInclusive = minOf(end.toInt() - 1, total - 1)
            val slice = payload.copyOfRange(s, lastInclusive + 1)
            val info = HttpResponseInfo(
                statusCode = 206,
                message = "Partial Content",
                requestUrl = link,
                responseHeaders = mapOf(
                    "accept-ranges" to "bytes",
                    "content-range" to "bytes $s-$lastInclusive/$total",
                    "content-length" to "${slice.size}",
                ),
            )
            return info to slice
        }

        return ScriptedHttpClient(
            onHead = { start, end -> buildRangeResponse(start, end).first },
            onConnect = { start, end ->
                val (info, slice) = buildRangeResponse(start, end)
                Connection(
                    source = Buffer().write(slice),
                    contentLength = slice.size.toLong(),
                    responseInfo = info,
                )
            },
        )
    }

    @Test
    fun exclusiveEndServerFullSinglePartUsesOpenEndedRange(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_exclusive_end_full_").toFile()
        try {
            val totalSize = 114_793
            val payload = ByteArray(totalSize) { ((it * 37 + 11) and 0xFF).toByte() }
            val link = "https://cet-bm.example.edu/DownTestTicket"
            val client = createExclusiveEndServerClient(link, payload)

            val outFile = File(tempDir, "DownTestTicket.zip")
            val dest = SimpleDownloadDestination(
                file = outFile,
                appendExtensionToIncompleteDownloads = true,
                downloadId = 41L,
                emptyFileCreator = EmptyFileCreator(
                    diskStat = object : IDiskStat {
                        override fun getRemainingSpace(path: File): Long = Long.MAX_VALUE
                    },
                    useSparseFile = { false },
                ),
            )
            dest.outputSize = totalSize.toLong()
            dest.prepareFile {}

            // 单分片覆盖整文件（0..114792），因属于文件尾分片，首次即应发 start=0, end=null
            val part = RangedPart(from = 0L, to = totalSize - 1L, current = 0L)
            val downloader = HttpPartDownloader(
                credentials = HttpDownloadCredentials(link = link),
                getDestWriter = { dest.getWriterFor(part) },
                part = part,
                client = client,
                speedLimiters = emptyList(),
                strictMode = true,
                partSplitLock = Any(),
                minPartProvider = { 1024L },
                supportsRange = true,
                totalFileLength = { totalSize.toLong() },
            )
            downloader.start()
            val status = withTimeout(10_000) {
                downloader.statusFlow.first { it is PartDownloadStatus.Completed }
            }
            assertEquals(PartDownloadStatus.Completed, status)
            assertEquals(listOf<Pair<Long?, Long?>>(0L to null), client.connectRanges, "尾分片首次应直接发送开放区间 Range: bytes=0- 且 1 次完成")
            assertTrue(part.isCompleted)
            assertEquals(totalSize.toLong(), part.current)

            dest.onPartCancelled(part)
            dest.onAllPartsCompleted()
            assertTrue(outFile.exists())
            assertEquals(totalSize.toLong(), outFile.length())
            assertContentEquals(payload, outFile.readBytes())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun exclusiveEndServerResumeLastSingleByteUsesOpenEndedRange(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_exclusive_end_resume_1b_").toFile()
        try {
            val totalSize = 114_793
            val payload = ByteArray(totalSize) { ((it * 41 + 3) and 0xFF).toByte() }
            val link = "https://cet-bm.example.edu/DownTestTicket?resume=1b"
            val client = createExclusiveEndServerClient(link, payload)

            val dlDb = InMemoryDownloadListDb()
            val partDb = InMemoryPartListDb()
            val item = HttpDownloadItem(
                link = link,
                id = 42L,
                folder = tempDir.absolutePath,
                name = "DownTestTicket_99pct.zip",
                contentLength = totalSize.toLong(),
            )
            dlDb.add(item)
            // 模拟历史已卡在 99%（仅剩最后 1 字节：from=0, to=114792, current=114792）的续传任务
            partDb.setParts(
                item.id,
                RangedParts(listOf(RangedPart(from = 0L, to = totalSize - 1L, current = totalSize - 1L))),
            )

            // 预写入前 114792 字节，最后 1 字节故意置为反码，确保真正经续传补齐
            val preDest = SimpleDownloadDestination(
                file = File(tempDir, item.name),
                appendExtensionToIncompleteDownloads = true,
                downloadId = item.id,
                emptyFileCreator = EmptyFileCreator(
                    diskStat = object : IDiskStat {
                        override fun getRemainingSpace(path: File): Long = Long.MAX_VALUE
                    },
                    useSparseFile = { false },
                ),
            )
            val preBytes = payload.copyOf()
            preBytes[totalSize - 1] = (payload[totalSize - 1].toInt() xor 0xFF).toByte()
            preDest.incompleteFile.writeBytes(preBytes)

            val (manager, _, _) = createManager(tempDir, client, dlDb, partDb)
            val job = HttpDownloadJob(item, manager, client)
            try {
                job.resume()
                val finalStatus = withTimeout(10_000) {
                    job.status.first { it is DownloadJobStatus.Finished || it is DownloadJobStatus.Canceled }
                }
                assertEquals(DownloadJobStatus.Finished, finalStatus)
                assertEquals(
                    listOf<Pair<Long?, Long?>>((totalSize - 1L) to null),
                    client.connectRanges,
                    "仅剩最后 1 字节续传时必须发开放区间 Range: bytes=114792- 并 1 次完成",
                )
                val outFile = File(tempDir, item.name)
                assertTrue(outFile.exists())
                assertEquals(totalSize.toLong(), outFile.length())
                assertContentEquals(payload, outFile.readBytes())
            } finally {
                job.close()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun exclusiveEndServerMiddlePartAutoSwitchesToOpenEndedRange(): Unit = runBlocking {
        val tempDir = Files.createTempDirectory("kmdm_exclusive_end_middle_").toFile()
        try {
            val totalSize = 8_192
            val payload = ByteArray(totalSize) { ((it * 29 + 17) and 0xFF).toByte() }
            // 在目标文件后半段 [4096..8191] 预置与服务端不同的哨兵数据，验证补读绝不越界覆盖后续分片
            val existingSecondHalf = ByteArray(4_096) { ((it * 19 + 0xA5) and 0xFF).toByte() }
            val link = "https://cet-bm.example.edu/DownTestTicket?middle=1"
            val client = createExclusiveEndServerClient(link, payload)

            val outFile = File(tempDir, "middle_part.bin")
            val dest = SimpleDownloadDestination(
                file = outFile,
                appendExtensionToIncompleteDownloads = true,
                downloadId = 43L,
                emptyFileCreator = EmptyFileCreator(
                    diskStat = object : IDiskStat {
                        override fun getRemainingSpace(path: File): Long = Long.MAX_VALUE
                    },
                    useSparseFile = { false },
                ),
            )
            dest.outputSize = totalSize.toLong()
            dest.prepareFile {}
            val initialDiskBytes = ByteArray(totalSize)
            System.arraycopy(existingSecondHalf, 0, initialDiskBytes, 4_096, 4_096)
            dest.incompleteFile.writeBytes(initialDiskBytes)

            val middlePart = RangedPart(from = 0L, to = 4_095L, current = 0L)
            val downloader = HttpPartDownloader(
                credentials = HttpDownloadCredentials(link = link),
                getDestWriter = { dest.getWriterFor(middlePart) },
                part = middlePart,
                client = client,
                speedLimiters = emptyList(),
                strictMode = true,
                partSplitLock = Any(),
                minPartProvider = { 1024L },
                supportsRange = true,
                totalFileLength = { totalSize.toLong() },
            )
            downloader.start()
            val status = withTimeout(10_000) {
                downloader.statusFlow.first { it is PartDownloadStatus.Completed }
            }
            assertEquals(PartDownloadStatus.Completed, status)
            assertEquals(
                listOf<Pair<Long?, Long?>>(0L to 4_095L, 4_095L to null),
                client.connectRanges,
                "中间分片首请求收到 0-4094/8192 后应自动切换开放区间 start=4095, end=null 补齐最后 1 字节",
            )
            assertTrue(middlePart.isCompleted)
            assertEquals(4_096L, middlePart.current)

            dest.onPartCancelled(middlePart)
            dest.onAllPartsCompleted()
            val finalBytes = outFile.readBytes()
            assertEquals(totalSize, finalBytes.size)
            assertContentEquals(payload.copyOfRange(0, 4_096), finalBytes.copyOfRange(0, 4_096))
            assertContentEquals(
                existingSecondHalf,
                finalBytes.copyOfRange(4_096, 8_192),
                "开放区间补读最后 1 字节时不得越界覆盖后续分片 [4096..8191] 已有数据",
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
