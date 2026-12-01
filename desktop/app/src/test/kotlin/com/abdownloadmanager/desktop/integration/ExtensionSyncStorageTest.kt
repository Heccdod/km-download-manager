package com.abdownloadmanager.desktop.integration

import com.abdownloadmanager.desktop.storage.ExtensionSyncStorage
import com.abdownloadmanager.integration.model.ExtensionSyncProfile
import com.abdownloadmanager.integration.model.UpdateExtensionSyncRequest
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExtensionSyncStorageTest {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    @Test
    fun `extension sync storage handles optimistic revisions conflicts force and clear`() {
        val tempDir = Files.createTempDirectory("kmdm-ext-sync-test").toFile()
        try {
            val file = tempDir.resolve("extensionSyncConfig.json")
            val storage = ExtensionSyncStorage(file, json)

            // 初始为空
            val initial = storage.getState()
            assertEquals(0L, initial.revision)
            assertNull(initial.profile)

            // 1. 首次写入 baseRevision = 0 -> revision = 1 并落盘
            val profile1 = ExtensionSyncProfile(
                autoCaptureLinks = true,
                registeredFileTypes = listOf("zip", "mp4"),
                captureFileSizeMinimumKb = 512,
                bypassShortcut = "Alt",
            )
            val (conflict1, state1) = storage.updateProfile(
                UpdateExtensionSyncRequest(baseRevision = 0L, profile = profile1)
            )
            assertFalse(conflict1)
            assertEquals(1L, state1.revision)
            assertEquals(profile1, state1.profile)

            // 重新构造实例后仍可完整恢复
            val reloaded = ExtensionSyncStorage(file, json).getState()
            assertEquals(1L, reloaded.revision)
            assertEquals(profile1, reloaded.profile)

            // 2. 正常基于 revision=1 更新 -> revision = 2
            val profile2 = profile1.copy(silentAddDownload = true, captureFileSizeMinimumKb = 1024)
            val (conflict2, state2) = storage.updateProfile(
                UpdateExtensionSyncRequest(baseRevision = 1L, profile = profile2)
            )
            assertFalse(conflict2)
            assertEquals(2L, state2.revision)
            assertEquals(profile2, state2.profile)

            // 3. 过期 baseRevision=1 提交 -> 触发冲突且不覆盖 revision=2 数据
            val staleProfile = profile1.copy(autoCaptureLinks = false)
            val (conflict3, state3) = storage.updateProfile(
                UpdateExtensionSyncRequest(baseRevision = 1L, force = false, profile = staleProfile)
            )
            assertTrue(conflict3)
            assertEquals(2L, state3.revision)
            assertEquals(profile2, state3.profile)

            // 4. force = true 强制覆盖 -> revision = 3
            val (conflict4, state4) = storage.updateProfile(
                UpdateExtensionSyncRequest(baseRevision = 1L, force = true, profile = staleProfile)
            )
            assertFalse(conflict4)
            assertEquals(3L, state4.revision)
            assertEquals(staleProfile, state4.profile)
            assertNotNull(file.takeIf { it.exists() })

            // 5. clear() 清理
            storage.clear()
            val afterClear = storage.getState()
            assertEquals(0L, afterClear.revision)
            assertNull(afterClear.profile)
            assertFalse(file.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
