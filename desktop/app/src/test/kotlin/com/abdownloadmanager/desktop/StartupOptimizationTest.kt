package com.abdownloadmanager.desktop

import com.abdownloadmanager.desktop.cli.gui.run.shouldAwaitFirstFrameForAot
import com.abdownloadmanager.desktop.pages.appearance.BUILTIN_BACKGROUND_PRESETS
import com.abdownloadmanager.desktop.pages.appearance.CustomIconLoader
import com.abdownloadmanager.desktop.pages.appearance.ProcessedWallpaperCache
import com.abdownloadmanager.desktop.ui.shouldDeferSystemTray
import com.abdownloadmanager.desktop.utils.FirstFrameSignal
import com.abdownloadmanager.github.GithubApi
import com.abdownloadmanager.shared.util.dns.AppDns
import com.abdownloadmanager.shared.util.dns.DNSOption
import com.abdownloadmanager.shared.util.dns.DnsOptionProvider
import ir.amirab.downloader.connection.OkHttpHttpDownloaderClient
import ir.amirab.downloader.connection.UserAgentProvider
import ir.amirab.downloader.connection.proxy.AutoConfigurableProxyProvider
import ir.amirab.downloader.connection.proxy.ProxyStrategy
import ir.amirab.downloader.connection.proxy.ProxyStrategyProvider
import ir.amirab.downloader.connection.proxy.SystemProxySelectorProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import java.net.ProxySelector
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StartupOptimizationTest {

    @Test
    fun `first frame signal completes awaiters idempotently`() = runBlocking {
        FirstFrameSignal.resetForTest()
        assertFalse(FirstFrameSignal.isDone())

        val waiter = async {
            withTimeout(2_000L) {
                FirstFrameSignal.awaitDone()
            }
            true
        }

        FirstFrameSignal.markRendered()
        // 重复调用应保持幂等无异常
        FirstFrameSignal.markRendered()

        assertTrue(FirstFrameSignal.isDone())
        assertTrue(waiter.await())
    }

    @Test
    fun `aot training awaits first frame only in headed non-silent mode`() {
        assertTrue(shouldAwaitFirstFrameForAot(isHeadless = false, startSilent = false))
        assertFalse(shouldAwaitFirstFrameForAot(isHeadless = true, startSilent = false))
        assertFalse(shouldAwaitFirstFrameForAot(isHeadless = false, startSilent = true))
        assertFalse(shouldAwaitFirstFrameForAot(isHeadless = true, startSilent = true))
    }

    @Test
    fun `system tray defers on normal startup and mounts immediately on silent startup`() {
        assertTrue(shouldDeferSystemTray(startSilent = false))
        assertFalse(shouldDeferSystemTray(startSilent = true))
    }

    @Test
    fun `offscreen wallpaper pre-blur downsamples safely and caches across slider ticks`() {
        val presetPath = BUILTIN_BACKGROUND_PRESETS.first().resourcePath
        val rawBytes = CustomIconLoader.readResourceBytes(presetPath)
        assertNotNull(rawBytes, "Built-in wallpaper resource should be readable")

        // 1. blurRadiusDp <= 0 保持原图清晰分辨率
        val crisp = CustomIconLoader.loadProcessedWallpaperBitmap(
            bytes = rawBytes,
            blurRadiusDp = 0f,
            maxDimensionPx = 1280,
        )
        assertNotNull(crisp)
        assertTrue(crisp.width > 0 && crisp.height > 0)

        // 2. blurRadiusDp > 0 降采样至长边 <= 1280px 并保持宽高比
        val blurred = CustomIconLoader.loadProcessedWallpaperBitmap(
            bytes = rawBytes,
            blurRadiusDp = 2.27f,
            maxDimensionPx = 1280,
        )
        assertNotNull(blurred)
        assertTrue(blurred.width <= 1280 && blurred.height <= 1280)
        val originalRatio = crisp.width.toDouble() / crisp.height.toDouble()
        val blurredRatio = blurred.width.toDouble() / blurred.height.toDouble()
        assertTrue(kotlin.math.abs(originalRatio - blurredRatio) < 0.02)

        // 3. 缓存命中、原始字节复用与 LRU 上限淘汰 + 连续滑块拖拽无原生资源异常
        val cache = ProcessedWallpaperCache(maxEntries = 3)
        val diskReadCount = AtomicInteger(0)
        val provider = {
            diskReadCount.incrementAndGet()
            rawBytes
        }

        val firstBlur = cache.getOrProcess("res:$presetPath", 2.27f, 1280, provider)
        val cachedBlur = cache.getOrProcess("res:$presetPath", 2.29f, 1280, provider)
        assertNotNull(firstBlur)
        assertSame(firstBlur, cachedBlur, "Same 0.1dp blur bucket should hit LRU cache")
        assertEquals(1, cache.hitCount())
        assertEquals(1, cache.missCount())
        assertEquals(1, diskReadCount.get())

        // 模拟滑块连续调整 12 个不同模糊半径：只应读取一次原始字节且缓存严格控制在 maxEntries=3 以内
        for (step in 1..12) {
            val bmp = cache.getOrProcess("res:$presetPath", step * 1.5f, 1280, provider)
            assertNotNull(bmp)
            assertTrue(bmp.width <= 1280 && bmp.height <= 1280)
        }
        assertEquals(1, diskReadCount.get(), "Raw bytes for same wallpaper should be reused across blur adjustments")
        assertEquals(3, cache.cacheSize(), "LRU cache size must not exceed maxEntries")
    }

    @Test
    fun `lazy okhttp wrappers do not eagerly instantiate OkHttpClient during construction`() {
        val buildCount = AtomicInteger(0)
        val clientProvider: () -> OkHttpClient = {
            buildCount.incrementAndGet()
            OkHttpClient()
        }

        val downloaderClient = OkHttpHttpDownloaderClient.createLazy(
            okHttpClientProvider = clientProvider,
            customUserAgentProvider = object : UserAgentProvider {
                override fun getUserAgent(): String? = null
            },
            proxyStrategyProvider = object : ProxyStrategyProvider {
                override fun getProxyStrategyFor(url: String): ProxyStrategy = ProxyStrategy.Direct
            },
            systemProxySelectorProvider = object : SystemProxySelectorProvider {
                override fun getSystemProxySelector(): ProxySelector? = null
            },
            autoConfigurableProxyProvider = object : AutoConfigurableProxyProvider {
                override fun getAutoConfigurableProxy(uri: String): ProxySelector? = null
            },
        )
        val appDns = AppDns(
            parentClientProvider = clientProvider,
            dnsOptionProvider = object : DnsOptionProvider {
                override fun getDNSOption(): DNSOption = DNSOption.System
            },
        )
        val githubApi = GithubApi(
            owner = "Heccdod",
            repo = "km-download-manager",
            clientProvider = clientProvider,
        )

        assertNotNull(downloaderClient)
        assertNotNull(appDns)
        assertNotNull(githubApi)
        assertEquals(0, buildCount.get(), "OkHttpClient provider must remain lazy until first network call")
    }

    private inline fun <reified T> Map<Class<*>, Any>.fakeGet(): T = getValue(T::class.java) as T

    @Test
    fun `OkHttpHttpDownloaderClient single public constructor remains unambiguous for generic DI get()`() {
        val deps = mapOf<Class<*>, Any>(
            OkHttpClient::class.java to OkHttpClient(),
            UserAgentProvider::class.java to object : UserAgentProvider {
                override fun getUserAgent(): String? = null
            },
            ProxyStrategyProvider::class.java to object : ProxyStrategyProvider {
                override fun getProxyStrategyFor(url: String): ProxyStrategy = ProxyStrategy.Direct
            },
            SystemProxySelectorProvider::class.java to object : SystemProxySelectorProvider {
                override fun getSystemProxySelector(): ProxySelector? = null
            },
            AutoConfigurableProxyProvider::class.java to object : AutoConfigurableProxyProvider {
                override fun getAutoConfigurableProxy(uri: String): ProxySelector? = null
            },
        )

        // 复现 Android 端 Di.kt 的泛型 get() 调用方式，确保单公开构造无重载推断歧义
        val directClient = OkHttpHttpDownloaderClient(
            deps.fakeGet(),
            deps.fakeGet(),
            deps.fakeGet(),
            deps.fakeGet(),
            deps.fakeGet(),
        )
        assertNotNull(directClient)
    }
}
