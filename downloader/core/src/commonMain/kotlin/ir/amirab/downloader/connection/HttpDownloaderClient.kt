package ir.amirab.downloader.connection

import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.downloader.utils.ExceptionUtils
import ir.amirab.downloader.utils.throwIf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLHandshakeException

abstract class HttpDownloaderClient {
    private data class ProbeCacheKey(
        val link: String,
        val headers: Map<String, String>?,
        val userAgent: String?,
        val username: String?,
        val password: String?,
    )

    private data class CachedProbeResult(
        val response: HttpResponseInfo,
        val timestampMs: Long,
    )

    private val probeCache = ConcurrentHashMap<ProbeCacheKey, CachedProbeResult>()

    private fun IHttpDownloadCredentials.toProbeCacheKey(): ProbeCacheKey {
        return ProbeCacheKey(
            link = link,
            headers = headers,
            userAgent = userAgent,
            username = username,
            password = password,
        )
    }

    private fun putProbeCache(
        credentials: IHttpDownloadCredentials,
        response: HttpResponseInfo,
    ) {
        val now = System.currentTimeMillis()
        if (probeCache.size >= PROBE_CACHE_MAX_SIZE) {
            probeCache.entries.removeIf { now - it.value.timestampMs > PROBE_CACHE_TTL_MS }
            if (probeCache.size >= PROBE_CACHE_MAX_SIZE) {
                probeCache.clear()
            }
        }
        probeCache[credentials.toProbeCacheKey()] = CachedProbeResult(
            response = response,
            timestampMs = now,
        )
    }

    private fun consumeProbeCache(credentials: IHttpDownloadCredentials): HttpResponseInfo? {
        val cached = probeCache.remove(credentials.toProbeCacheKey()) ?: return null
        val isFresh = System.currentTimeMillis() - cached.timestampMs <= PROBE_CACHE_TTL_MS
        return cached.response.takeIf { isFresh && it.isSuccessFul }
    }

    private fun isFatalNetworkError(e: Throwable): Boolean {
        return e is SocketTimeoutException ||
            e is UnknownHostException ||
            e is ConnectException ||
            e is SSLHandshakeException ||
            e is NoRouteToHostException ||
            e is SocketException ||
            e is EOFException
    }
    /**
     * these headers will be placed at first and maybe overridden by another header
     */
    fun defaultHeadersInFirst() = linkedMapOf<String, String>(
        //empty for now!
    )

    /**
     * these headers will be added after others so they override existing headers
     */
    fun defaultHeadersInLast() = linkedMapOf(
        "accept-encoding" to "identity",
    )


    protected abstract suspend fun actualHead(
        credentials: IHttpDownloadCredentials,
        start: Long?,
        end: Long?,
    ): HttpResponseInfo

    protected abstract suspend fun actualConnect(
        credentials: IHttpBasedDownloadCredentials,
        start: Long?,
        end: Long?,
    ): Connection<HttpResponseInfo>

    suspend fun head(
        credentials: IHttpDownloadCredentials,
        start: Long?,
        end: Long?,
    ): HttpResponseInfo {
        return usingNetwork {
            actualHead(credentials, start, end)
        }
    }

    suspend fun connect(
        credentials: IHttpBasedDownloadCredentials,
        start: Long?,
        end: Long?,
    ): Connection<HttpResponseInfo> {
        return usingNetwork {
            actualConnect(credentials, start, end)
        }
    }

    suspend fun test(
        credentials: IHttpDownloadCredentials,
        useCache: Boolean = false,
        populateCache: Boolean = true,
    ): HttpResponseInfo {
        if (useCache) {
            consumeProbeCache(credentials)?.let { return it }
        }
        try {
            val rangeStart = 0L
            val rangeEnd = 255L
            val rangeLength = rangeEnd - rangeStart + 1 // 256
            val response = head(credentials, rangeStart, rangeEnd)

            if (response.isSuccessFul && response.totalLength != rangeLength) {
                if (populateCache) {
                    putProbeCache(credentials, response)
                }
                return response
            }
            // 对明确的业务拒绝状态码（如 401/403/404/410/429）直接返回，避免二次 GET 消耗一次性链接
            if (!response.isSuccessFul && response.statusCode !in FALLBACK_STATUS_CODES) {
                return response
            }
        } catch (e: Exception) {
            e.throwIf { ExceptionUtils.isNormalCancellation(e) || isFatalNetworkError(e) }
            // some servers may reset the connection (ECONNRESET) if we ask for bytes=0-255
            // so we don't provide resume support for them
        }
        // server may return un-standard response we use headless (without resuming support)
        val fallback = head(credentials, null, null)
        if (populateCache && fallback.isSuccessFul) {
            putProbeCache(credentials, fallback)
        }
        return fallback
    }

    private suspend fun <T> usingNetwork(block: suspend () -> T): T {
        return withContext(Dispatchers.IO) {
            block()
        }
    }

    companion object {
        private const val PROBE_CACHE_TTL_MS = 30_000L
        private const val PROBE_CACHE_MAX_SIZE = 32
        private val FALLBACK_STATUS_CODES = setOf(405, 416, 500, 501)

        fun createRangeHeader(start: Long, end: Long?) = "Range" to "bytes=$start-${end ?: ""}"
        fun getDefaultUserAgent(): String = UserAgent.getDefault()
    }
}

