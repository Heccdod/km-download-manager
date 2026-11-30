package com.abdownloadmanager.desktop.utils.proxy

import com.github.markusbernhardt.proxy.ProxySearch
import ir.amirab.downloader.connection.proxy.SystemProxySelectorProvider
import java.net.ProxySelector

class DesktopSystemProxySelectorProvider(
    private val proxyCachingConfig: ProxyCachingConfig
) : SystemProxySelectorProvider {
    private val proxySearch by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        createProxySearch()
    }

    private fun createProxySearch(): ProxySearch {
        return ProxySearch.getDefaultProxySearch().apply {
            setPacCacheSettings(
                proxyCachingConfig.pacCacheSize,
                proxyCachingConfig.pacCacheTTL,
                proxyCachingConfig.pacCacheScope
            )
        }
    }

    @Volatile
    private var cachedSelector: ProxySelector? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    override fun getSystemProxySelector(): ProxySelector? {
        val now = System.currentTimeMillis()
        val current = cachedSelector
        if (current != null && now - cachedAtMs < CACHE_TTL_MS) {
            return current
        }
        return synchronized(this) {
            val nowLocked = System.currentTimeMillis()
            val refreshed = cachedSelector
            if (refreshed != null && nowLocked - cachedAtMs < CACHE_TTL_MS) {
                refreshed
            } else {
                proxySearch.proxySelector.also {
                    cachedSelector = it
                    cachedAtMs = nowLocked
                }
            }
        }
    }

    companion object {
        private const val CACHE_TTL_MS = 30_000L
    }
}
