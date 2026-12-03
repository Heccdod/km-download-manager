package com.abdownloadmanager.desktop.storage

import com.abdownloadmanager.integration.model.ExtensionSyncProfile
import com.abdownloadmanager.integration.model.StoredExtensionSyncPayload
import com.abdownloadmanager.integration.model.UpdateExtensionSyncRequest
import com.abdownloadmanager.integration.model.defaultRegisteredFileTypes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 浏览器扩展同步配置的桌面持久化存储（支持乐观并发 revision 校验、桌面主动修改与响应式 Flow）
 */
class ExtensionSyncStorage(
    private val file: File,
    private val json: Json,
) {
    private val lock = Any()
    private var cachedPayload: StoredExtensionSyncPayload? = null

    private val _stateFlow: MutableStateFlow<StoredExtensionSyncPayload>
    val stateFlow: StateFlow<StoredExtensionSyncPayload>

    private val _profileFlow: MutableStateFlow<ExtensionSyncProfile>
    val profileFlow: StateFlow<ExtensionSyncProfile>

    init {
        val initial = synchronized(lock) { getOrLoadLocked() }
        _stateFlow = MutableStateFlow(initial)
        stateFlow = _stateFlow.asStateFlow()
        _profileFlow = MutableStateFlow(initial.profile ?: defaultDesktopBaselineProfile())
        profileFlow = _profileFlow.asStateFlow()
    }

    fun getState(): StoredExtensionSyncPayload {
        synchronized(lock) {
            return getOrLoadLocked()
        }
    }

    fun updateProfile(request: UpdateExtensionSyncRequest): Pair<Boolean, StoredExtensionSyncPayload> {
        synchronized(lock) {
            val current = getOrLoadLocked()
            val noConflict = current.revision == 0L || request.force || request.baseRevision == current.revision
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
            _stateFlow.value = next
            _profileFlow.value = next.profile ?: defaultDesktopBaselineProfile()
            return false to next
        }
    }

    /**
     * 由桌面端「配置」页面或「站点管理」主动修改同步规则，原子递增 revision 供扩展自动拉取
     */
    fun updateFromDesktop(transform: (ExtensionSyncProfile) -> ExtensionSyncProfile): StoredExtensionSyncPayload {
        synchronized(lock) {
            val current = getOrLoadLocked()
            val baseProfile = current.profile ?: defaultDesktopBaselineProfile()
            val newProfile = transform(baseProfile)
            if (current.profile != null && newProfile == baseProfile) {
                return current
            }
            val next = StoredExtensionSyncPayload(
                revision = current.revision + 1L,
                updatedAtEpochMs = System.currentTimeMillis(),
                profile = newProfile,
            )
            saveLocked(next)
            cachedPayload = next
            _stateFlow.value = next
            _profileFlow.value = newProfile
            return next
        }
    }

    fun clear() {
        synchronized(lock) {
            val empty = StoredExtensionSyncPayload()
            cachedPayload = empty
            if (file.exists()) {
                file.delete()
            }
            _stateFlow.value = empty
            _profileFlow.value = defaultDesktopBaselineProfile()
        }
    }

    private fun defaultDesktopBaselineProfile(): ExtensionSyncProfile {
        return ExtensionSyncProfile(
            registeredFileTypes = defaultRegisteredFileTypes(),
        )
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
