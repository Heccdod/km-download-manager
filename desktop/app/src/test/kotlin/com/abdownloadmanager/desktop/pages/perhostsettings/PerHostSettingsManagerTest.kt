package com.abdownloadmanager.desktop.pages.perhostsettings

import com.abdownloadmanager.shared.util.perhostsettings.IPerHostSettingsStorage
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsItem
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsManager
import com.abdownloadmanager.shared.util.perhostsettings.getSettingsForURL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PerHostSettingsManagerTest {

    private class FakeStorage(initial: List<PerHostSettingsItem> = emptyList()) : IPerHostSettingsStorage {
        override val perHostSettingsFlow = MutableStateFlow(initial)
    }

    @Test
    fun pathRuleTakesPrecedenceOverDomainAndWildcard() {
        val domainWildcard = PerHostSettingsItem(host = "*.example.com", threadCount = 2)
        val exactDomain = PerHostSettingsItem(host = "cdn.example.com", threadCount = 4)
        val pathRule = PerHostSettingsItem(host = "cdn.example.com/vip/*", threadCount = 16, maxConcurrentDownloads = 2)

        val manager = PerHostSettingsManager(FakeStorage(listOf(domainWildcard, exactDomain, pathRule)))

        assertEquals(pathRule, manager.getSettingsForURL("https://cdn.example.com/vip/movie.mp4"))
        assertEquals(exactDomain, manager.getSettingsForURL("https://cdn.example.com/public/file.zip"))
        assertEquals(domainWildcard, manager.getSettingsForURL("https://img.example.com/pic.png"))
        assertNull(manager.getSettingsForURL("https://other.org/a.zip"))
    }

    @Test
    fun upsertAndRemoveNormalizePatterns() {
        val manager = PerHostSettingsManager(FakeStorage())
        manager.upsertForHost(PerHostSettingsItem(host = "https://files.test.com", maxConcurrentDownloads = 3))
        assertEquals(3, manager.getSettingsForURL("https://files.test.com/a.bin")?.maxConcurrentDownloads)

        manager.upsertForHost(PerHostSettingsItem(host = "FILES.TEST.COM", maxConcurrentDownloads = 5))
        assertEquals(1, manager.getStorageData().size)
        assertEquals(5, manager.getSettingsForURL("https://files.test.com/a.bin")?.maxConcurrentDownloads)

        manager.removeForHost("files.test.com")
        assertEquals(0, manager.getStorageData().size)
    }

    @Test
    fun rejectsSubstringAndCrossBoundaryDomainSpoofing() {
        val exact = PerHostSettingsItem(host = "google.com", password = "p1")
        val wildcard = PerHostSettingsItem(host = "*.example.com", password = "p2")
        val pathExact = PerHostSettingsItem(host = "example.com/vip", password = "p3")
        val manager = PerHostSettingsManager(FakeStorage(listOf(exact, wildcard, pathExact)))

        // 严格禁止无边界子串与前后缀钓鱼域名继承凭据
        assertNull(manager.getSettingsForURL("https://evil-google.com/a.zip"))
        assertNull(manager.getSettingsForURL("https://google.com.attacker.test/a.zip"))
        assertNull(manager.getSettingsForURL("https://evil-example.com/a.zip"))
        assertNull(manager.getSettingsForURL("https://example.com/vip-evil/a.zip"))

        assertEquals(exact, manager.getSettingsForURL("https://google.com/a.zip"))
        assertEquals(wildcard, manager.getSettingsForURL("https://sub.example.com/a.zip"))
        assertEquals(pathExact, manager.getSettingsForURL("https://example.com/vip/file.zip"))
        assertNull(manager.getSettingsForURL("https://example.com/public/file.zip"))
    }

    @Test
    fun matchesIpv6LiteralHostsWithPortWithoutPortAndWithPathPrefix() {
        val ipv6WithPort = PerHostSettingsItem(host = "[::1]:8080", threadCount = 4)
        val ipv6PathRule = PerHostSettingsItem(host = "[::1]/dl", threadCount = 12)
        val ipv6NoPort = PerHostSettingsItem(host = "[2001:db8::1]", threadCount = 6)
        val ipv6FullWithPortAndPath = PerHostSettingsItem(host = "[2001:db8::1]:8443/files/*", threadCount = 16)
        val regularWithPort = PerHostSettingsItem(host = "cdn.local:9000", threadCount = 8)

        val manager = PerHostSettingsManager(
            FakeStorage(
                listOf(
                    ipv6WithPort,
                    ipv6PathRule,
                    ipv6NoPort,
                    ipv6FullWithPortAndPath,
                    regularWithPort,
                )
            )
        )

        // IPv6 字面量 + 路径前缀规则应优先于同主机纯域名/端口规则，且不被 ':' 截断
        assertEquals(ipv6PathRule, manager.getSettingsForURL("http://[::1]:8080/dl/file.zip"))
        assertEquals(ipv6PathRule, manager.getSettingsForURL("http://[::1]/dl/file.zip"))
        assertEquals(ipv6WithPort, manager.getSettingsForURL("http://[::1]:8080/other/file.zip"))
        assertEquals(ipv6WithPort, manager.getSettingsForHost("[::1]:8080"))
        assertEquals(ipv6WithPort, manager.getSettingsForHost("[::1]"))
        assertEquals(ipv6WithPort, manager.getSettingsForHost("::1"))

        // 不带端口与带端口路径通配符的完整 IPv6 地址
        assertEquals(ipv6FullWithPortAndPath, manager.getSettingsForURL("https://[2001:db8::1]:8443/files/pkg.tar.gz"))
        assertEquals(ipv6NoPort, manager.getSettingsForURL("https://[2001:db8::1]/public/readme.txt"))
        assertEquals(ipv6NoPort, manager.getSettingsForHost("[2001:db8::1]:9999"))

        // 不同 IPv6 主机不应误命中
        assertNull(manager.getSettingsForURL("http://[::2]:8080/dl/file.zip"))

        // 常规 host:port 行为保持不变
        assertEquals(regularWithPort, manager.getSettingsForURL("http://cdn.local:9000/a.bin"))
        assertEquals(regularWithPort, manager.getSettingsForHost("cdn.local:9000"))
    }

    @Test
    fun matchesUncompressedIpv6LiteralRulesViaRfc5952Canonicalization() {
        val expandedLoopbackPort = PerHostSettingsItem(host = "[0:0:0:0:0:0:0:1]:8080", threadCount = 4)
        val expandedLoopbackPath = PerHostSettingsItem(host = "[0:0:0:0:0:0:0:1]/dl", threadCount = 12)
        val expandedDocIpv6 = PerHostSettingsItem(host = "[2001:0db8::0001]:443", threadCount = 8)
        val bareExpandedIpv6 = PerHostSettingsItem(host = "2001:0db8:0000:0000::0002", threadCount = 6)

        val manager = PerHostSettingsManager(
            FakeStorage(
                listOf(
                    expandedLoopbackPort,
                    expandedLoopbackPath,
                    expandedDocIpv6,
                    bareExpandedIpv6,
                )
            )
        )

        // 非压缩 IPv6 规则应与压缩/非压缩 URL 及主机查询双向一致命中
        assertEquals(expandedDocIpv6, manager.getSettingsForURL("https://[2001:0db8::0001]:443/a.zip"))
        assertEquals(expandedDocIpv6, manager.getSettingsForURL("https://[2001:db8::1]:443/a.zip"))
        assertEquals(expandedDocIpv6, manager.getSettingsForHost("2001:0db8::0001"))
        assertEquals(expandedDocIpv6, manager.getSettingsForHost("[2001:db8::1]:8443"))

        assertEquals(expandedLoopbackPath, manager.getSettingsForURL("http://[::1]:8080/dl/file.zip"))
        assertEquals(expandedLoopbackPath, manager.getSettingsForURL("http://[0:0:0:0:0:0:0:1]:8080/dl/file.zip"))
        assertEquals(expandedLoopbackPort, manager.getSettingsForURL("http://[::1]:8080/other/file.zip"))
        assertEquals(expandedLoopbackPort, manager.getSettingsForHost("[::1]"))

        assertEquals(bareExpandedIpv6, manager.getSettingsForURL("https://[2001:db8::2]/pkg.bin"))
        assertNull(manager.getSettingsForURL("https://[2001:db8::3]/pkg.bin"))
    }
}
