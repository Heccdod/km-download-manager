package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.destination.DestWriter
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.part.MediaSegment
import ir.amirab.downloader.part.PartDownloader
import ir.amirab.util.HttpUrlUtils
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import ir.amirab.downloader.utils.speedlimiter.SpeedLimiter
import okio.buffer
import kotlin.coroutines.cancellation.CancellationException

class HLSPartDownloader(
    part: MediaSegment,
    getDestWriter: () -> DestWriter,
    private val baseURL: String,
    private val client: HttpDownloaderClient,
    private val speedLimiters: List<SpeedLimiter>,
    private val parentCredentials: IHttpBasedDownloadCredentials? = null,
    private val fetchAes128Key: (suspend (String) -> ByteArray)? = null,
) : PartDownloader<
        MediaSegment
        >(
    part = part,
    getDestWriter = getDestWriter,
) {
    override fun howMuchCanRead(maxAllowed: Long): Long {
        return maxAllowed
    }

    override suspend fun connectAndVerify(): Connection<HttpResponseInfo> {
        val fullLink = part.link
            .takeIf { HttpUrlUtils.isValidUrl(it) }
            ?.let(HttpUrlUtils::createURL)
            ?: HttpUrlUtils.createURL(baseURL).resolve(part.link)
        requireNotNull(fullLink) {
            "link is incorrect! ${part.link}"
        }
        val segmentCreds = HttpDownloadCredentials(
            link = fullLink.toString(),
            headers = parentCredentials?.headers,
            username = parentCredentials?.username,
            password = parentCredentials?.password,
            downloadPage = parentCredentials?.downloadPage,
            userAgent = parentCredentials?.userAgent,
        )
        val keyBytes = part.keyUri?.let { keyUri ->
            val fetcher = fetchAes128Key
                ?: error("AES-128 key fetcher is missing for encrypted segment")
            fetcher(keyUri)
        }
        val connect = client.connect(
            segmentCreds,
            null, null,
        )
        if (stop || !currentCoroutineContext().isActive) {
            connect.close()
            throw CancellationException()
        }
        if (!connect.responseInfo.isSuccessFul) {
            connect.close()
            throw CancellationException()
        }
        part.length = connect.responseInfo.contentLength
        val decryptedSource = if (keyBytes != null) {
            val ivBytes = computeHlsIv(part.keyIvHex, part.segmentIndex)
            wrapAes128CbcSource(connect.source.buffer(), keyBytes, ivBytes)
        } else {
            connect.source
        }
        val throttledSource = speedLimiters.fold(decryptedSource) { acc, thr ->
            thr.source(acc)
        }
        return connect.copy(
            source = throttledSource,
        )
    }

    override fun onCanceled(e: Throwable) {
        if (!part.isCompleted) {
            // we should restart failed parts
            part.resetCurrent()
        }
        super.onCanceled(e)
    }

    override fun onFinish() {
        part.isCompleted = true
        super.onFinish()
    }
}
