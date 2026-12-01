package com.abdownloadmanager.desktop.storage

import com.abdownloadmanager.integration.model.StoredExtensionSyncPayload
import com.abdownloadmanager.integration.model.UpdateExtensionSyncRequest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 浏览器扩展同步配置的桌面持久化存储（支持乐观并发 revision 校验与原子写入）
 */
class ExtensionSyncStorage(
    private val file: File,
    private val json: Json,
) {
    private val lock = Any()
    private var cachedPayload: StoredExtensionSyncPayload? = null

    fun getState(): StoredExtensionSyncPayload {
        synchronized(lock) {
            return getOrLoadLocked()
        }
    }

    fun updateProfile(request: UpdateExtensionSyncRequest): Pair<Boolean, StoredExtensionSyncPayload> {
        synchronized(lock) {
            val current = getOrLoadLocked()
            val noConflict = current.revision == 0L || request.force || request.baseRevision >= current.revision
            if (!noConflict) {
                return true to current
            }
            val next = StoredExtensionSyncPayload(
                revision = current.revision + 1L,
                updatedAtEpochMs = System.currentTimeMillis(),
                profile = request.profile,
            )
            saveLocked(next)
            cachedPayload = next
            return false to next
        }
    }

    fun clear() {
        synchronized(lock) {
            cachedPayload = StoredExtensionSyncPayload()
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun getOrLoadLocked(): StoredExtensionSyncPayload {
        cachedPayload?.let { return it }
        val loaded = if (file.exists() && file.isFile) {
            runCatching {
                val content = file.readText()
                if (content.isBlank()) StoredExtensionSyncPayload()
                else json.decodeFromString<StoredExtensionSyncPayload>(content)
            }.getOrDefault(StoredExtensionSyncPayload())
        } else {
            StoredExtensionSyncPayload()
        }
        cachedPayload = loaded
        return loaded
    }

    private fun saveLocked(payload: StoredExtensionSyncPayload) {
        file.parentFile?.mkdirs()
        val encoded = json.encodeToString(payload)
        val tempFile = File(file.parentFile, "${file.name}.tmp")
        tempFile.writeText(encoded)
        if (!tempFile.renameTo(file)) {
            file.writeText(encoded)
            tempFile.delete()
        }
    }
}
