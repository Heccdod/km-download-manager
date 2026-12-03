package ir.amirab.downloader.downloaditem.hls

import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.connection.response.expectSuccess
import ir.amirab.downloader.destination.DestWriter
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.exception.FileChangedException
import ir.amirab.downloader.part.MediaSegment
import ir.amirab.downloader.part.PartDownloader
import ir.amirab.util.HttpUrlUtils
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import ir.amirab.downloader.utils.speedlimiter.SpeedLimiter
import okio.buffer
import java.io.EOFException
import java.net.URI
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
        val inheritAuth = isSameOrigin(parentCredentials?.link, fullLink.toString())
        val segmentCreds = HttpDownloadCredentials(
            link = fullLink.toString(),
            headers = if (inheritAuth) parentCredentials?.headers else null,
            username = if (inheritAuth) parentCredentials?.username else null,
            password = if (inheritAuth) parentCredentials?.password else null,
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
        kotlin.runCatching {
            connect.responseInfo.expectSuccess()
        }.onFailure {
            kotlin.runCatching { connect.close() }
        }.getOrThrow()
        if (connect.responseInfo.isWebPage) {
            connect.close()
            throw FileChangedException.GotAWebPage()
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
        val expectedLength = part.length
        val received = part.current
        if (part.keyUri == null && expectedLength != null && expectedLength > 0L && received != expectedLength) {
            part.resetCurrent()
            onCanceled(EOFException("Incomplete HLS segment ${part.segmentIndex}: received $received, expected $expectedLength"))
            return
        }
        part.isCompleted = true
        super.onFinish()
    }

    private fun isSameOrigin(originUrl: String?, targetUrl: String): Boolean {
        if (originUrl.isNullOrBlank()) return false
        return runCatching {
            val a = URI(originUrl)
            val b = URI(targetUrl)
            val portA = if (a.port != -1) a.port else defaultPortForScheme(a.scheme)
            val portB = if (b.port != -1) b.port else defaultPortForScheme(b.scheme)
            a.scheme.equals(b.scheme, ignoreCase = true) &&
                a.host.equals(b.host, ignoreCase = true) &&
                portA == portB
        }.getOrDefault(false)
    }

    private fun defaultPortForScheme(scheme: String?): Int = when (scheme?.lowercase()) {
        "http" -> 80
        "https" -> 443
        else -> -1
    }
}
