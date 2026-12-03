package ir.amirab.downloader.connection

import ir.amirab.downloader.connection.proxy.*
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.downloader.utils.await
import okhttp3.*
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.util.concurrent.TimeUnit

class OkHttpHttpDownloaderClient private constructor(
    okHttpClientProvider: () -> OkHttpClient,
    private val customUserAgentProvider: UserAgentProvider,
    private val proxyStrategyProvider: ProxyStrategyProvider,
    private val systemProxySelectorProvider: SystemProxySelectorProvider,
    private val autoConfigurableProxyProvider: AutoConfigurableProxyProvider,
) : HttpDownloaderClient() {
    /**
     * 保留原单一公开 5 参构造函数，避免调用方使用泛型 DI `get()` 时发生重载推断歧义（如 Android 端）。
     */
    constructor(
        okHttpClient: OkHttpClient,
        customUserAgentProvider: UserAgentProvider,
        proxyStrategyProvider: ProxyStrategyProvider,
        systemProxySelectorProvider: SystemProxySelectorProvider,
        autoConfigurableProxyProvider: AutoConfigurableProxyProvider,
    ) : this(
        okHttpClientProvider = { okHttpClient },
        customUserAgentProvider = customUserAgentProvider,
        proxyStrategyProvider = proxyStrategyProvider,
        systemProxySelectorProvider = systemProxySelectorProvider,
        autoConfigurableProxyProvider = autoConfigurableProxyProvider,
    )

    // 按需初始化底层 OkHttpClient，避免恢复历史任务列表时在启动关键路径上同步触发 SSL/cacerts 校验
    private val okHttpClient: OkHttpClient by lazy(okHttpClientProvider)

    companion object {
        fun createLazy(
            okHttpClientProvider: () -> OkHttpClient,
            customUserAgentProvider: UserAgentProvider,
            proxyStrategyProvider: ProxyStrategyProvider,
            systemProxySelectorProvider: SystemProxySelectorProvider,
            autoConfigurableProxyProvider: AutoConfigurableProxyProvider,
        ): OkHttpHttpDownloaderClient = OkHttpHttpDownloaderClient(
            okHttpClientProvider = okHttpClientProvider,
            customUserAgentProvider = customUserAgentProvider,
            proxyStrategyProvider = proxyStrategyProvider,
            systemProxySelectorProvider = systemProxySelectorProvider,
            autoConfigurableProxyProvider = autoConfigurableProxyProvider,
        )
    }
    private fun newCall(
        downloadCredentials: IHttpBasedDownloadCredentials,
        start: Long?,
        end: Long?,
        clientCustomizer: (OkHttpClient.Builder.() -> Unit)? = null,
        extraBuilder: Request.Builder.() -> Unit,
    ): Call {
        val rangeHeader = start?.let {
            createRangeHeader(start, end)
        }
        val baseClient = okHttpClient.applyProxy(downloadCredentials)
        val effectiveClient = if (clientCustomizer != null) {
            baseClient.newBuilder().apply(clientCustomizer).build()
        } else {
            baseClient
        }
        return effectiveClient
            .newCall(
                Request.Builder()
                    .url(downloadCredentials.link)
                    .apply {
                        defaultHeadersInFirst().forEach { (k, v) ->
                            header(k, v)
                        }
                        // we don't to add something that we sure that it will be overridden later
                        if (downloadCredentials.userAgent == null) {
                            // only add default user agent if we don't specify it
                            val customUserAgent = customUserAgentProvider.getUserAgent()
                                ?: getDefaultUserAgent()
                            header("User-Agent", customUserAgent)
                        }
                        downloadCredentials.headers
                            ?.filter {
                                //OkHttp handles this header and if we override it,
                                //makes redirected links to have this "Host" instead of their own!, and cause error
                                !it.key.equals("Host", true)
                            }
                            ?.forEach { (k, v) ->
                                header(k, v)
                            }
                        defaultHeadersInLast().forEach { (k, v) ->
                            header(k, v)
                        }
                        val username = downloadCredentials.username
                        val password = downloadCredentials.password
                        if (!username.isNullOrBlank()) {
                            header("Authorization", Credentials.basic(username, password.orEmpty()))
                        }
                        downloadCredentials.userAgent?.let { userAgent ->
                            header("User-Agent", userAgent)
                        }
                    }
                    .apply(extraBuilder)
                    .apply {
                        if (rangeHeader != null) {
                            header(rangeHeader.first, rangeHeader.second)
                        }
                    }
                    .build()
            )
    }

    private fun OkHttpClient.applyProxy(
        downloadCredentials: IHttpBasedDownloadCredentials,
    ): OkHttpClient {
        return when (
            val strategy = proxyStrategyProvider.getProxyStrategyFor(downloadCredentials.link)
        ) {
            ProxyStrategy.Direct -> return this
            ProxyStrategy.UseSystem -> {
                newBuilder()
                    .proxySelector(
                        systemProxySelectorProvider.getSystemProxySelector()
                            ?: ProxySelector.getDefault()
                    )
                    .build()
            }

            is ProxyStrategy.ByScript -> {
                val proxySelector = autoConfigurableProxyProvider.getAutoConfigurableProxy(strategy.scriptPath)
                if (proxySelector != null) {
                    newBuilder()
                        .proxySelector(proxySelector)
                        .build()
                } else {
                    this
                }
            }

            is ProxyStrategy.ManualProxy -> {
                val proxy = strategy.proxy
                return newBuilder()
                    .proxy(
                        Proxy(
                            when (proxy.type) {
                                ProxyType.HTTP -> Proxy.Type.HTTP
                                ProxyType.SOCKS -> Proxy.Type.SOCKS
                            },
                            InetSocketAddress(proxy.host, proxy.port)
                        )
                    ).let {
                        if (proxy.username != null && proxy.type == ProxyType.HTTP) {
                            it.proxyAuthenticator { _, r ->
                                val credentials = Credentials.basic(
                                    proxy.username,
                                    proxy.password.orEmpty()
                                )
                                r.request
                                    .newBuilder()
                                    .header("Proxy-Authorization", credentials)
                                    .build()
                            }
                        } else {
                            it
                        }
                    }.build()
            }
        }
    }


    override suspend fun actualHead(
        credentials: IHttpDownloadCredentials,
        start: Long?,
        end: Long?,
    ): HttpResponseInfo {
        newCall(
            downloadCredentials = credentials,
            start = start,
            end = end,
            clientCustomizer = {
                connectTimeout(5, TimeUnit.SECONDS)
                readTimeout(8, TimeUnit.SECONDS)
                callTimeout(12, TimeUnit.SECONDS)
            },
            extraBuilder = {
//                head()
            }
        ).await().use { response ->
//            println(response.headers)
            return createFileInfo(response)
        }
    }

    private fun createFileInfo(response: Response): HttpResponseInfo {
        return HttpResponseInfo(
            statusCode = response.code,
            message = response.message,
            requestUrl = response.request.url.toString(),
            requestHeaders = response.request.headers.associate { (key, value) ->
                key.lowercase() to value
            },
            responseHeaders = response.headers.associate { (key, value) ->
                key.lowercase() to value
            },
        )
    }

    override suspend fun actualConnect(
        credentials: IHttpBasedDownloadCredentials,
        start: Long?,
        end: Long?,
    ): Connection<HttpResponseInfo> {
        val response = newCall(
            downloadCredentials = credentials,
            start = start,
            end = end,
            extraBuilder = {
                get()
            }
        ).await()
        val body = runCatching {
            requireNotNull(response.body) {
                "body is null"
            }
        }.onFailure {
            response.close()
        }.getOrThrow()
        return Connection(
            source = body.source(),
            contentLength = body.contentLength(),
            responseInfo = createFileInfo(response)
        )
    }
}
