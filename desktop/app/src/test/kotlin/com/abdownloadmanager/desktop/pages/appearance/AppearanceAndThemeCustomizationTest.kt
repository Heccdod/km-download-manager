package com.abdownloadmanager.desktop.pages.appearance

import androidx.compose.ui.graphics.Color
import com.abdownloadmanager.desktop.pages.home.ToolbarActionId
import com.abdownloadmanager.desktop.storage.JsonFileCustomThemePersistence
import com.abdownloadmanager.shared.ui.theme.DefaultThemes
import com.abdownloadmanager.shared.ui.theme.ThemeManager
import com.abdownloadmanager.shared.ui.theme.ThemeSettingsStorage
import com.abdownloadmanager.shared.util.ui.theme.ISystemThemeDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppearanceAndThemeCustomizationTest {

    private class FakeThemeStorage : ThemeSettingsStorage {
        override val theme = MutableStateFlow(ThemeManager.DEFAULT_THEME_ID)
        override val defaultDarkTheme = MutableStateFlow(DefaultThemes.getDefaultDark().id)
        override val defaultLightTheme = MutableStateFlow(DefaultThemes.getDefaultLight().id)
    }

    private class FakeSystemThemeDetector : ISystemThemeDetector {
        override val isSupported: Boolean = true
        override val systemThemeFlow = flowOf(false)
        override fun isDark(): Boolean = false
    }

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    @Test
    fun `theme manager persists custom themes and reacts to builtin overrides`() {
        val tempDir = Files.createTempDirectory("kmdm-theme-test").toFile()
        try {
            val storeFile = tempDir.resolve("customThemes.json")
            val persistence = JsonFileCustomThemePersistence(storeFile, json)
            val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val storage1 = FakeThemeStorage()
            val manager1 = ThemeManager(scope1, storage1, FakeSystemThemeDetector(), persistence)
            manager1.boot()

            // 1. 新增自定义主题并持久化（含关联背景预设与自定义背景参数）
            val customBase = DefaultThemes.dark.copy(
                id = "",
                name = "Emerald Neon",
                primary = Color(0xFF00E676),
                backgroundPresetId = null,
                customBackgroundPath = "/tmp/emerald_bg.jpg",
                backgroundOpacity = 0.62f,
                backgroundBlurRadiusDp = 8f,
                backgroundReadabilityOverlay = 0.25f,
            )
            val created = manager1.saveTheme(customBase, selectAfterSave = true)
            assertTrue(created.id.startsWith("custom_theme_"))
            assertEquals("Emerald Neon", created.name)
            assertEquals(Color(0xFF00E676), manager1.currentThemeColor.value.primary)
            assertNull(manager1.currentThemeColor.value.backgroundPresetId)
            assertEquals("/tmp/emerald_bg.jpg", manager1.currentThemeColor.value.customBackgroundPath)
            assertEquals(0.62f, manager1.currentThemeColor.value.backgroundOpacity)
            assertEquals(8f, manager1.currentThemeColor.value.backgroundBlurRadiusDp)
            assertEquals(0.25f, manager1.currentThemeColor.value.backgroundReadabilityOverlay)
            assertFalse(manager1.isBuiltInTheme(created.id))

            // 校验 5 套内置 LX Music 风格一体化艺术主题
            val builtInArtThemeIds = listOf(
                "china_ink",
                "moonlit_night",
                "mid_autumn_moon",
                "verdant_breeze",
                "crimson_lantern",
            )
            builtInArtThemeIds.forEach { artId ->
                val found = manager1.getThemeById(artId)
                assertNotNull(found, "Missing built-in art theme: $artId")
                assertEquals(artId, found.backgroundPresetId)
            }

            // 2. 编辑已有内置主题应即时刷新 currentThemeColor（id 不变）
            val editedBuiltIn = DefaultThemes.light.copy(primary = Color(0xFFFF5722))
            manager1.saveTheme(editedBuiltIn, selectAfterSave = true)
            assertTrue(manager1.hasBuiltInOverride(DefaultThemes.light.id))
            assertEquals(Color(0xFFFF5722), manager1.currentThemeColor.value.primary)

            // 3. 重新实例化的 ThemeManager 应能从磁盘恢复自定义与内置覆盖
            scope1.cancel()
            val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val storage2 = FakeThemeStorage().apply {
                theme.value = created.id
            }
            val manager2 = ThemeManager(scope2, storage2, FakeSystemThemeDetector(), persistence)
            manager2.boot()
            assertEquals("Emerald Neon", manager2.currentThemeColor.value.name)
            assertEquals(Color(0xFF00E676), manager2.currentThemeColor.value.primary)
            assertEquals("/tmp/emerald_bg.jpg", manager2.currentThemeColor.value.customBackgroundPath)
            assertEquals(0.62f, manager2.currentThemeColor.value.backgroundOpacity)
            assertEquals(8f, manager2.currentThemeColor.value.backgroundBlurRadiusDp)
            assertEquals(0.25f, manager2.currentThemeColor.value.backgroundReadabilityOverlay)
            assertEquals(Color(0xFFFF5722), manager2.getThemeById(DefaultThemes.light.id)?.primary)

            // 4. 还原内置主题应撤销覆盖；删除当前自定义主题应回退到默认主题
            assertTrue(manager2.resetBuiltInTheme(DefaultThemes.light.id))
            assertFalse(manager2.hasBuiltInOverride(DefaultThemes.light.id))
            assertEquals(DefaultThemes.light.primary, manager2.getThemeById(DefaultThemes.light.id)?.primary)

            assertTrue(manager2.deleteCustomTheme(created.id))
            assertNull(manager2.getThemeById(created.id))
            assertEquals(ThemeManager.DEFAULT_THEME_ID, storage2.theme.value)
            scope2.cancel()
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `appearance customization persistence roundtrip and builtin assets loading`() {
        val tempDir = Files.createTempDirectory("kmdm-appearance-test").toFile()
        try {
            val file = tempDir.resolve("appearanceCustomization.json")
            val persistence = JsonFileAppearanceCustomizationPersistence(file, json)
            val initial = AppearanceCustomizationConfig(
                backgroundMode = BackgroundMode.PRESET,
                selectedPresetId = BUILTIN_BACKGROUND_PRESETS.first().id,
                backgroundOpacity = 0.42f,
                backgroundBlurRadiusDp = 6f,
                backgroundReadabilityOverlay = 0.30f,
                toolbarColorOverrides = mapOf(ToolbarActionId.RESUME.name to "#00E676"),
                toolbarIconOverrides = mapOf(ToolbarActionId.SETTINGS.name to "/tmp/icon.svg"),
                toolbarIconTintedActions = setOf(ToolbarActionId.SETTINGS.name),
            )
            persistence.save(initial)
            val loaded = persistence.load()
            assertEquals(initial, loaded)

            // 校验 5 款内置背景图片资源均可正常加载为 ImageBitmap
            assertEquals(5, BUILTIN_BACKGROUND_PRESETS.size)
            BUILTIN_BACKGROUND_PRESETS.forEach { preset ->
                val bitmap = CustomIconLoader.loadResourceBitmap(preset.resourcePath)
                assertNotNull(bitmap, "Failed to load preset resource: ${preset.resourcePath}")
                assertTrue(bitmap.width > 0 && bitmap.height > 0)
            }

            // 校验本地 SVG 文件加载为 IconSource
            val svgFile = tempDir.resolve("sample.svg")
            svgFile.writeText(
                """<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24"><circle cx="12" cy="12" r="10" fill="#10B981"/></svg>"""
            )
            val svgIcon = CustomIconLoader.loadIconSource(svgFile, requiredTint = true)
            assertNotNull(svgIcon)
            assertTrue(svgIcon.requiredTint)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `corrupted theme entry does not discard valid themes and thumbnails respect maxDim`() {
        val tempDir = Files.createTempDirectory("kmdm-theme-resilient-").toFile()
        try {
            val file = tempDir.resolve("customThemes.json")
            val valid = com.abdownloadmanager.shared.ui.theme.CustomThemeEntry.fromMyColors(
                DefaultThemes.dark.copy(id = "custom_ok", name = "OK Theme")
            )
            val validJson = json.encodeToString(
                com.abdownloadmanager.shared.ui.theme.CustomThemeEntry.serializer(),
                valid,
            )
            // 构造一条包含缺失字段的损坏条目与一条完好条目混排
            file.writeText(
                """{"themes":[{"id":"broken_entry"},$validJson]}"""
            )
            val loaded = JsonFileCustomThemePersistence(file, json).load()
            assertEquals(1, loaded.size)
            assertEquals("custom_ok", loaded.single().id)

            // 校验缩略图解码限幅 <= 320px
            val thumb = CustomIconLoader.loadResourceThumbnailBitmap(
                BUILTIN_BACKGROUND_PRESETS.first().resourcePath,
                maxDimensionPx = 320,
            )
            assertNotNull(thumb)
            assertTrue(thumb.width <= 320 && thumb.height <= 320)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
