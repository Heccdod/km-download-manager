package com.abdownloadmanager.desktop.pages.appearance

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
enum class BackgroundMode {
    FOLLOW_THEME,
    NONE,
    PRESET,
    CUSTOM_FILE,
}

@Serializable
data class AppearanceCustomizationConfig(
    val backgroundMode: BackgroundMode = BackgroundMode.FOLLOW_THEME,
    val selectedPresetId: String = BUILTIN_BACKGROUND_PRESETS.first().id,
    val customBackgroundPath: String? = null,
    val useThemeDefaultBackdropTuning: Boolean = true,
    val backgroundOpacity: Float = 0.45f,
    val backgroundBlurRadiusDp: Float = 0f,
    val backgroundReadabilityOverlay: Float = 0.18f,
    val toolbarColorOverrides: Map<String, String> = emptyMap(),
    val toolbarIconOverrides: Map<String, String> = emptyMap(),
    val toolbarIconTintedActions: Set<String> = emptySet(),
)

data class BuiltinBackgroundPreset(
    val id: String,
    val resourcePath: String,
    val isDarkFriendly: Boolean,
    val defaultOpacity: Float,
    val defaultReadabilityOverlay: Float,
)

val BUILTIN_BACKGROUND_PRESETS = listOf(
    BuiltinBackgroundPreset(
        id = "china_ink",
        resourcePath = "backgrounds/preset_china_ink.jpg",
        isDarkFriendly = false,
        defaultOpacity = 0.88f,
        defaultReadabilityOverlay = 0.10f,
    ),
    BuiltinBackgroundPreset(
        id = "moonlit_night",
        resourcePath = "backgrounds/preset_moonlit_night.jpg",
        isDarkFriendly = true,
        defaultOpacity = 0.86f,
        defaultReadabilityOverlay = 0.16f,
    ),
    BuiltinBackgroundPreset(
        id = "mid_autumn_moon",
        resourcePath = "backgrounds/preset_mid_autumn_moon.jpg",
        isDarkFriendly = false,
        defaultOpacity = 0.86f,
        defaultReadabilityOverlay = 0.12f,
    ),
    BuiltinBackgroundPreset(
        id = "verdant_breeze",
        resourcePath = "backgrounds/preset_verdant_breeze.jpg",
        isDarkFriendly = false,
        defaultOpacity = 0.86f,
        defaultReadabilityOverlay = 0.14f,
    ),
    BuiltinBackgroundPreset(
        id = "crimson_lantern",
        resourcePath = "backgrounds/preset_crimson_lantern.jpg",
        isDarkFriendly = false,
        defaultOpacity = 0.88f,
        defaultReadabilityOverlay = 0.10f,
    ),
)

fun findBuiltinBackgroundPreset(id: String?): BuiltinBackgroundPreset? {
    if (id.isNullOrBlank()) return null
    return BUILTIN_BACKGROUND_PRESETS.find { it.id == id }
}

interface AppearanceCustomizationPersistence {
    fun load(): AppearanceCustomizationConfig
    fun save(config: AppearanceCustomizationConfig)
}

object NoOpAppearanceCustomizationPersistence : AppearanceCustomizationPersistence {
    override fun load(): AppearanceCustomizationConfig = AppearanceCustomizationConfig()
    override fun save(config: AppearanceCustomizationConfig) {}
}

class JsonFileAppearanceCustomizationPersistence(
    private val file: File,
    private val json: Json,
) : AppearanceCustomizationPersistence {
    override fun load(): AppearanceCustomizationConfig {
        if (!file.exists() || !file.isFile) return AppearanceCustomizationConfig()
        return runCatching {
            val content = file.readText()
            if (content.isBlank()) return AppearanceCustomizationConfig()
            json.decodeFromString<AppearanceCustomizationConfig>(content)
        }.getOrDefault(AppearanceCustomizationConfig())
    }

    override fun save(config: AppearanceCustomizationConfig) {
        file.parentFile?.mkdirs()
        val encoded = json.encodeToString(config)
        val tempFile = File(file.parentFile, "${file.name}.tmp")
        tempFile.writeText(encoded)
        try {
            Files.move(
                tempFile.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(
                tempFile.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }
}
