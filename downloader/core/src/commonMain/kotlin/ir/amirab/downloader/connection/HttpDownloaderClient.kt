package ir.amirab.downloader.connection

import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.downloader.utils.ExceptionUtils
import ir.amirab.downloader.utils.throwIf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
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
        val expiresAtMs: Long,
    )

    private class InFlightProbe(
        val deferred: CompletableDeferred<HttpResponseInfo> = CompletableDeferred(),
        val consumedByCacheReader: AtomicBoolean = AtomicBoolean(false),
    )

    private val probeCache = ConcurrentHashMap<ProbeCacheKey, CachedProbeResult>()
    private val inFlightProbes = ConcurrentHashMap<ProbeCacheKey, InFlightProbe>()
    private val singleflightScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun IHttpDownloadCredentials.toProbeCacheKey(): ProbeCacheKey {
        return ProbeCacheKey(
            link = link,
            headers = headers?.takeIf { it.isNotEmpty() },
            userAgent = userAgent,
            username = username,
            password = password,
        )
    }

    private fun putProbeCache(
        credentials: IHttpDownloadCredentials,
        response: HttpResponseInfo,
        ttlMs: Long = PROBE_CACHE_TTL_MS,
    ) {
        val now = System.currentTimeMillis()
        if (probeCache.size >= PROBE_CACHE_MAX_SIZE) {
            probeCache.entries.removeIf { now > it.value.expiresAtMs }
            if (probeCache.size >= PROBE_CACHE_MAX_SIZE) {
                probeCache.clear()
            }
        }
        probeCache[credentials.toProbeCacheKey()] = CachedProbeResult(
            response = response,
            expiresAtMs = now + ttlMs.coerceAtLeast(1L),
        )
    }

    /**
     * 使用浏览器扩展已透传的响应元信息预热短 TTL 探针缓存（默认 15s），
     * 让随后的 `HttpDownloadJob.fetchDownloadInfoAndValidate()` 0ms 命中并直接开始拉流，消除二次外网 RTT。
     * 仅接受非网页、成功响应且 `totalLength > 0` 的元信息；实际拉流仍由 `HttpPartDownloader` 校验真实响应。
     */
    fun preseedProbeCache(
        credentials: IHttpDownloadCredentials,
        response: HttpResponseInfo,
        ttlMs: Long = PRESEED_PROBE_CACHE_TTL_MS,
    ): Boolean {
        if (!response.isSuccessFul) return false
        val totalLen = response.totalLength ?: return false
        if (totalLen <= 0L) return false
        if (response.isWebPage) return false
        putProbeCache(
            credentials = credentials,
            response = response,
            ttlMs = ttlMs.coerceIn(1_000L, PROBE_CACHE_TTL_MS),
        )
        return true
    }

    private fun consumeProbeCache(credentials: IHttpDownloadCredentials): HttpResponseInfo? {
        val cached = probeCache.remove(credentials.toProbeCacheKey()) ?: return null
        val isFresh = System.currentTimeMillis() <= cached.expiresAtMs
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
        val key = credentials.toProbeCacheKey()
        var ownedProbe: InFlightProbe? = null
        val inFlight = inFlightProbes.computeIfAbsent(key) {
            InFlightProbe().also { ownedProbe = it }
        }
        if (ownedProbe == null) {
            // 同 ProbeCacheKey 已有并发探针在途，直接 singleflight 复用结果，避免重复外网请求
            if (useCache) {
                inFlight.consumedByCacheReader.set(true)
            }
            return inFlight.deferred.await()
        }
        val probe = ownedProbe!!
        singleflightScope.launch {
            try {
                val result = executeProbe(credentials)
                if (populateCache && result.isSuccessFul && !probe.consumedByCacheReader.get()) {
                    putProbeCache(credentials, result, PROBE_CACHE_TTL_MS)
                }
                probe.deferred.complete(result)
            } catch (t: Throwable) {
                probe.deferred.completeExceptionally(t)
            } finally {
                inFlightProbes.remove(key, probe)
            }
        }
        return probe.deferred.await()
    }

    private suspend fun executeProbe(
        credentials: IHttpDownloadCredentials,
    ): HttpResponseInfo {
        try {
            val rangeStart = 0L
            val rangeEnd = 255L
            val rangeLength = rangeEnd - rangeStart + 1 // 256
            val response = head(credentials, rangeStart, rangeEnd)

            if (response.isSuccessFul && response.totalLength != rangeLength) {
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
        return head(credentials, null, null)
    }

    private suspend fun <T> usingNetwork(block: suspend () -> T): T {
        return withContext(Dispatchers.IO) {
            block()
        }
    }

    companion object {
        private const val PROBE_CACHE_TTL_MS = 30_000L
        private const val PRESEED_PROBE_CACHE_TTL_MS = 15_000L
        private const val PROBE_CACHE_MAX_SIZE = 32
        private val FALLBACK_STATUS_CODES = setOf(405, 416, 500, 501)

        fun createRangeHeader(start: Long, end: Long?) = "Range" to "bytes=$start-${end ?: ""}"
        fun getDefaultUserAgent(): String = UserAgent.getDefault()
    }
}

