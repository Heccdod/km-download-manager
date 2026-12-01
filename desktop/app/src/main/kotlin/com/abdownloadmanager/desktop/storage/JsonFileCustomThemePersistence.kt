package com.abdownloadmanager.desktop.storage

import com.abdownloadmanager.shared.ui.theme.CustomThemeEntry
import com.abdownloadmanager.shared.ui.theme.CustomThemePersistence
import com.abdownloadmanager.shared.ui.theme.CustomThemeStorePayload
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 基于桌面 JSON 文件的自定义与覆盖主题持久化实现。
 */
class JsonFileCustomThemePersistence(
    private val file: File,
    private val json: Json,
) : CustomThemePersistence {
    override fun load(): List<CustomThemeEntry> {
        if (!file.exists() || !file.isFile) return emptyList()
        return runCatching {
            val content = file.readText()
            if (content.isBlank()) return emptyList()
            json.decodeFromString<CustomThemeStorePayload>(content).themes
        }.getOrDefault(emptyList())
    }

    override fun save(entries: List<CustomThemeEntry>) {
        file.parentFile?.mkdirs()
        val encoded = json.encodeToString(CustomThemeStorePayload(themes = entries))
        val tempFile = File(file.parentFile, "${file.name}.tmp")
        tempFile.writeText(encoded)
        if (!tempFile.renameTo(file)) {
            file.writeText(encoded)
            tempFile.delete()
        }
    }
}
