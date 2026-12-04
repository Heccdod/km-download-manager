package ir.amirab.downloader.part

import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.connection.response.expectSuccess
import ir.amirab.downloader.destination.DestWriter
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.downloader.exception.FileChangedException
import ir.amirab.downloader.exception.ServerPartIsNotTheSameAsWeExpectException
import ir.amirab.downloader.utils.speedlimiter.SpeedLimiter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import okio.*


/**
 * @param strictMode
 *  `false` - this is not the purpose of its app, so we don't strict here
 *
 *  download part without checking for length validation
 *  this is where we want to only copy data arrived from server
 *  for example, a web page link that maybe get us different response length
 *  we only need to download it no matter what is inside
 *
 *  `true` - main purpose of this class
 *
 *  validate download size before trying to write to the filesystem
 */
class HttpPartDownloader(
    val credentials: IHttpDownloadCredentials,
    getDestWriter: () -> DestWriter,
    part: RangedPart,
    val client: HttpDownloaderClient,
    val speedLimiters: List<SpeedLimiter>,
    val strictMode: Boolean,
    private val partSplitLock: Any,
    minPartProvider: MinPartSizeProvider,
    val supportsRange: Boolean = true,
    val onNonResumableContentLengthChanged: ((Long) -> Unit)? = null,
    val totalFileLength: () -> Long? = { null },
) : PartDownloader<RangedPart>(
    part = part,
    getDestWriter = getDestWriter
) {

    @Volatile
    private var preferOpenEndedRange: Boolean = false


    private suspend fun establishConnection(
        from: Long?,
        to: Long?,
    ): Connection<HttpResponseInfo> {
        val connect = client.connect(credentials, from, to)
        // make sure this is a 2xx response
        kotlin.runCatching {
            connect.responseInfo.expectSuccess()
        }
            .onFailure {
                // close connection before throwing exception
                kotlin.runCatching {
                    connect.close()
                }
            }
            .getOrThrow()
        val source = speedLimiters.fold<SpeedLimiter, Source>(connect.source) { acc, speedLimiter ->
            speedLimiter.source(acc)
        }
        return connect.copy(
            source = source
        )
    }

    override fun onCopyFinishedCleanly(writer: DestWriter) {
        if (!supportsRange && part.from == 0L) {
            writer.flushBuffer()
            writer.truncateTo(part.current)
        }
    }

    override fun onFinish() {
        synchronized(partSplitSupport) {
            if (part.isBlind) {
                part.setBlindAsCompleted()
            }
        }
        super.onFinish()
    }

    private val partSplitSupport = PartSplitSupport(
        part = part,
        partEndLock = partSplitLock,
        minPartSizeProvider = minPartProvider,
    )

    //this method is invoked only in one thread for every instance
    override fun howMuchCanRead(maxAllowed: Long): Long {
        return partSplitSupport.howMuchCanRead(
            expandToBufferSize = maxAllowed,
            tryToExtendSafeZone = true
        )
    }

    fun canBeSplit(): Boolean {
        return partSplitSupport.canSplit()
    }

    override suspend fun connectAndVerify(): Connection<HttpResponseInfo> {
        // 不可断点续传的单分片若在中途断连/EOF 后重试，无法发 Range 续传，必须归零从头重下
        if (!supportsRange && part.from == 0L && part.current > 0L) {
            synchronized(partSplitLock) {
                part.current = part.from
                partSplitSupport.resetSafeZone()
            }
        }
        //        thisLogger().info("going to copy data to destination")
        //we copy part because maybe part::to property will change during part split,
        //so we make backup of current part to validate http response
        val partCopy = part.copy()
        val effectiveTotalLength = totalFileLength()?.takeIf { it > 0L }
        val isTailOfFile = partCopy.to != null && effectiveTotalLength != null && partCopy.to == effectiveTotalLength - 1
        val isSingleRemainingByte = partCopy.to != null && partCopy.current == partCopy.to
        val shouldOmitRange = !supportsRange && partCopy.current == 0L
        val shouldOmitRangeEnd = !shouldOmitRange && (isTailOfFile || preferOpenEndedRange || isSingleRemainingByte)
        val requestedTo = if (shouldOmitRange || shouldOmitRangeEnd) null else partCopy.to
        val conn = establishConnection(
            from = if (shouldOmitRange) null else partCopy.current,
            to = requestedTo,
        )
//        thisLogger().info("connection established")
        if (stop || !currentCoroutineContext().isActive) {
            conn.close()
            throw CancellationException()
        }
        if (strictMode && conn.responseInfo.isWebPage) {
            conn.close()
            throw FileChangedException.GotAWebPage()
        }
        if (strictMode && partCopy.current > 0L) {
            val rangeStart = conn.responseInfo.contentRange?.range?.first
            if (!conn.responseInfo.isPartial || rangeStart != partCopy.current) {
                val actualLen = conn.contentLength.takeIf { it != -1L }
                conn.close()
                throw ServerPartIsNotTheSameAsWeExpectException(
                    start = partCopy.current,
                    end = partCopy.to,
                    expectedLength = partCopy.remainingLength,
                    actualLength = actualLen,
                )
            }
        }
        // 识别把 Range end 误当左闭右开 [start, end) 的服务端，后续改发开放区间 bytes=start- 避免卡最后 1 字节
        val responseRange = conn.responseInfo.contentRange?.range
        if (requestedTo != null &&
            responseRange != null &&
            responseRange.first == partCopy.current &&
            responseRange.last == requestedTo - 1
        ) {
            preferOpenEndedRange = true
        }
        val contentLength = conn.contentLength.let {
            if (it == -1L) {
                //in case of no end is come from headers
                null
            } else {
                it
            }
        }
        if (contentLength != partCopy.remainingLength) {
            val isNonResumableFresh200 = !supportsRange &&
                partCopy.from == 0L &&
                partCopy.current == 0L &&
                !conn.responseInfo.isWebPage &&
                conn.responseInfo.statusCode == 200
            if (isNonResumableFresh200 && contentLength != null && contentLength > 0L) {
                // 动态生成文件（如准考证 PDF/ZIP）多次 200 响应字节数可能微差，对齐本次真实长度并仍严格校验提前 EOF
                synchronized(partSplitLock) {
                    part.to = contentLength - 1
                    partSplitSupport.resetSafeZone()
                }
                onNonResumableContentLengthChanged?.invoke(contentLength)
                return conn
            }
            if (isNonResumableFresh200 && contentLength == null) {
                // 服务端本次改为 Transfer-Encoding: chunked，转为盲分片流式下完
                synchronized(partSplitLock) {
                    part.to = null
                    partSplitSupport.resetSafeZone()
                }
                onNonResumableContentLengthChanged?.invoke(IDownloadItem.LENGTH_UNKNOWN)
                return conn
            }

            var throwServerPartIsNotTheSameAsWeExpectException: Boolean
            if (strictMode) {
                throwServerPartIsNotTheSameAsWeExpectException = true
                // 盲分片从头下载（未知总大小）时，实际 200 响应带具体 Content-Length 属于正常情况，放行流式下载
                if (partCopy.isBlind && partCopy.current == 0L) {
                    throwServerPartIsNotTheSameAsWeExpectException = false
                }
                // allow pass through if the request range start and response range start are the same
                conn.responseInfo.contentRange?.range?.let { range ->
                    if (range.first == partCopy.current) {
                        // if I request from 1..10 then I expect that server give me 1-X the X is not important
                        // but the start should be the same as requested otherwise we can't trust the server response
                        // X may be smaller/bigger than our requested range however we download it as much as we want if it wasn't enough we re request again later
                        throwServerPartIsNotTheSameAsWeExpectException = false
                    }
                }
            } else {
                // just download it we don't want to validate anything here
                throwServerPartIsNotTheSameAsWeExpectException = false
            }
            val serverPartIsNotTheSameAsWeExpectException = ServerPartIsNotTheSameAsWeExpectException(
                start = partCopy.current,
                end = partCopy.to,
                expectedLength = partCopy.remainingLength,
                actualLength = contentLength
            )
            if (throwServerPartIsNotTheSameAsWeExpectException) {
                conn.close()
                throw serverPartIsNotTheSameAsWeExpectException
            } else {
                println("WARNING: ${serverPartIsNotTheSameAsWeExpectException.message}")
            }
        }
        return conn
    }


    //should be sync with part split lock
    fun splitPart(): RangedPart? {
        return partSplitSupport.splitPart()
    }

}
