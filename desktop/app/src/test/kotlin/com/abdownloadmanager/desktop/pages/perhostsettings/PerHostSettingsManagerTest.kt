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
}
