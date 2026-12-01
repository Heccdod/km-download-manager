package com.abdownloadmanager.desktop.pages.appearance

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
enum class BackgroundMode {
    NONE,
    PRESET,
    CUSTOM_FILE,
}

@Serializable
data class AppearanceCustomizationConfig(
    val backgroundMode: BackgroundMode = BackgroundMode.NONE,
    val selectedPresetId: String = BUILTIN_BACKGROUND_PRESETS.first().id,
    val customBackgroundPath: String? = null,
    val backgroundOpacity: Float = 0.28f,
    val backgroundBlurRadiusDp: Float = 0f,
    val backgroundReadabilityOverlay: Float = 0.25f,
    val toolbarColorOverrides: Map<String, String> = emptyMap(),
    val toolbarIconOverrides: Map<String, String> = emptyMap(),
    val toolbarIconTintedActions: Set<String> = emptySet(),
)

data class BuiltinBackgroundPreset(
    val id: String,
    val resourcePath: String,
    val isDarkFriendly: Boolean,
)

val BUILTIN_BACKGROUND_PRESETS = listOf(
    BuiltinBackgroundPreset(
        id = "aurora_mist",
        resourcePath = "backgrounds/preset_aurora_mist.jpg",
        isDarkFriendly = true,
    ),
    BuiltinBackgroundPreset(
        id = "mint_silk",
        resourcePath = "backgrounds/preset_mint_silk.jpg",
        isDarkFriendly = false,
    ),
    BuiltinBackgroundPreset(
        id = "twilight_wave",
        resourcePath = "backgrounds/preset_twilight_wave.jpg",
        isDarkFriendly = true,
    ),
    BuiltinBackgroundPreset(
        id = "paper_pastel",
        resourcePath = "backgrounds/preset_paper_pastel.jpg",
        isDarkFriendly = false,
    ),
    BuiltinBackgroundPreset(
        id = "starlight_grid",
        resourcePath = "backgrounds/preset_starlight_grid.jpg",
        isDarkFriendly = true,
    ),
)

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
        if (!tempFile.renameTo(file)) {
            file.writeText(encoded)
            tempFile.delete()
        }
    }
}
