package com.abdownloadmanager.desktop.storage

import com.abdownloadmanager.shared.ui.theme.CustomThemeEntry
import com.abdownloadmanager.shared.ui.theme.CustomThemePersistence
import com.abdownloadmanager.shared.ui.theme.CustomThemeStorePayload
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 基于桌面 JSON 文件的自定义与覆盖主题持久化实现。
 */
class JsonFileCustomThemePersistence(
    private val file: File,
    private val json: Json,
) : CustomThemePersistence {
    override fun load(): List<CustomThemeEntry> {
        if (!file.exists() || !file.isFile) return emptyList()
        val content = runCatching { file.readText() }.getOrNull().orEmpty()
        if (content.isBlank()) return emptyList()

        return runCatching {
            json.decodeFromString<CustomThemeStorePayload>(content).themes
        }.getOrElse {
            // 若部分自定义主题条目损坏，则逐条降级解析，保住其余有效主题
            runCatching {
                val root = json.parseToJsonElement(content).jsonObject
                root["themes"]?.jsonArray?.mapNotNull { elem ->
                    runCatching { json.decodeFromJsonElement<CustomThemeEntry>(elem) }.getOrNull()
                }.orEmpty()
            }.getOrDefault(emptyList())
        }
    }

    override fun save(entries: List<CustomThemeEntry>) {
        file.parentFile?.mkdirs()
        val encoded = json.encodeToString(CustomThemeStorePayload(themes = entries))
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
