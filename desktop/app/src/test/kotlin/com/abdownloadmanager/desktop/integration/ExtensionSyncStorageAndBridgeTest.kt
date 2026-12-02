package com.abdownloadmanager.desktop.integration

import com.abdownloadmanager.desktop.storage.ExtensionSyncStorage
import com.abdownloadmanager.integration.model.ExtensionSyncProfile
import com.abdownloadmanager.integration.model.SyncedSiteRule
import com.abdownloadmanager.integration.model.UpdateExtensionSyncRequest
import com.abdownloadmanager.shared.util.perhostsettings.IPerHostSettingsStorage
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsItem
import com.abdownloadmanager.shared.util.perhostsettings.PerHostSettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExtensionSyncStorageAndBridgeTest {

    private class FakeHostStorage(initial: List<PerHostSettingsItem> = emptyList()) : IPerHostSettingsStorage {
        override val perHostSettingsFlow = MutableStateFlow(initial)
    }

    @Test
    fun legacyProfileJsonDecodesWithSensibleDefaults() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val legacy = """
            {
              "revision": 3,
              "updatedAtEpochMs": 123456,
              "profile": {
                "autoCaptureLinks": false,
                "bypassShortcut": "Alt+Delete",
                "registeredFileTypes": ["zip", "mp4"]
              }
            }
        """.trimIndent()
        val tempFile = Files.createTempFile("kmdm-sync-legacy", ".json").toFile().apply {
            writeText(legacy)
            deleteOnExit()
        }
        val storage = ExtensionSyncStorage(tempFile, json)
        val state = storage.getState()
        assertEquals(3L, state.revision)
        val profile = state.profile!!
        assertFalse(profile.autoCaptureLinks)
        assertEquals("Alt+Delete", profile.bypassShortcut)
        assertEquals(listOf("zip", "mp4"), profile.registeredFileTypes)
        assertTrue(profile.extensionEnabled)
        assertTrue(profile.floatingBarEnabled)
        assertEquals("full", profile.floatingBarStyle)
        assertTrue(profile.floatingBarMediaTypes.isNotEmpty())
    }

    @Test
    fun bidirectionalSiteSyncPreservesDesktopCustomHeadersAndAvoidsLoops() = runBlocking {
        val tempFile = Files.createTempFile("kmdm-sync-bridge", ".json").toFile().apply {
            delete()
            deleteOnExit()
        }
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val syncStorage = ExtensionSyncStorage(tempFile, json)
        val hostStorage = FakeHostStorage(
            listOf(
                PerHostSettingsItem(
                    host = "cdn.example.com",
                    username = "u1",
                    maxConcurrentDownloads = 2,
                    customHeaders = mapOf("X-Secret" to "keep-me"),
                )
            )
        )
        val manager = PerHostSettingsManager(hostStorage)
        val bridgeScope = CoroutineScope(SupervisorJob())
        try {
            val bridge = SiteSyncBridge(bridgeScope, manager, syncStorage)
            bridge.boot()
            delay(50)

            val revAfterBoot = syncStorage.getState().revision
            assertTrue(revAfterBoot >= 1L)
            assertEquals(1, syncStorage.profileFlow.value.siteRules.size)
            assertEquals(2, syncStorage.profileFlow.value.siteRules.first().maxConcurrentDownloads)

            // 扩展侧修改 cdn.example.com 并新增 docs.org，不应覆盖掉桌面端 customHeaders
            val pushed = ExtensionSyncProfile(
                siteRules = listOf(
                    SyncedSiteRule(
                        host = "cdn.example.com",
                        username = "u1",
                        maxConcurrentDownloads = 4,
                        autoCapture = false,
                        showFloatingBar = true,
                    ),
                    SyncedSiteRule(
                        host = "docs.org",
                        threadCount = 8,
                    ),
                )
            )
            val (conflict, stored) = syncStorage.updateProfile(
                UpdateExtensionSyncRequest(baseRevision = revAfterBoot, profile = pushed)
            )
            assertFalse(conflict)
            bridge.onExtensionProfilePushed(pushed.siteRules, baseRevision = revAfterBoot, force = false)

            val desktopCdn = manager.getSettingsForHost("cdn.example.com")!!
            assertEquals(4, desktopCdn.maxConcurrentDownloads)
            assertEquals(false, desktopCdn.autoCapture)
            assertEquals(mapOf("X-Secret" to "keep-me"), desktopCdn.customHeaders)
            assertEquals(8, manager.getSettingsForHost("docs.org")?.threadCount)
            assertEquals(stored.revision, syncStorage.getState().revision)
        } finally {
            bridgeScope.cancel()
        }
    }
}
