package com.abdownloadmanager.shared.util.perhostsettings

import ir.amirab.util.wildcardMatch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class PerHostSettingsManager(
    private val storage: IPerHostSettingsStorage
) {
    val settingsFlow: StateFlow<List<PerHostSettingsItem>> = storage.perHostSettingsFlow

    fun getStorageData(): List<PerHostSettingsItem> {
        return storage.perHostSettingsFlow.value
    }

    fun getSettingsForHost(host: String): PerHostSettingsItem? {
        return getSettingsForHostAndPath(host = host, encodedPath = "/")
    }

    /**
     * 按域名与可选路径前缀通配符匹配最精准的一条站点规则：
     * 1. 带路径匹配（如 `example.com/files/sub` 或路径前缀通配符）优先于纯域名匹配；
     * 2. 同优先级下通配符 `*` 越少、规则字符串越长者优先。
     */
    fun getSettingsForHostAndPath(host: String, encodedPath: String): PerHostSettingsItem? {
        val normalizedHost = host.trim().lowercase()
        val normalizedPath = if (encodedPath.startsWith("/")) encodedPath else "/$encodedPath"
        val hostAndPath = "$normalizedHost$normalizedPath"

        return getStorageData()
            .mapNotNull { item ->
                val pattern = normalizePattern(item.host)
                if (pattern.isEmpty()) return@mapNotNull null
                val hasPathPattern = pattern.contains("/")
                val matched = if (hasPathPattern) {
                    wildcardMatch(pattern, hostAndPath)
                } else {
                    wildcardMatch(pattern, normalizedHost)
                }
                if (!matched) return@mapNotNull null
                Triple(item, hasPathPattern, pattern)
            }
            .sortedWith(
                compareByDescending<Triple<PerHostSettingsItem, Boolean, String>> { it.second }
                    .thenBy { it.third.count { ch -> ch == '*' } }
                    .thenByDescending { it.third.length }
            )
            .firstOrNull()
            ?.first
    }

    fun setSettingsData(hostSettingsList: List<PerHostSettingsItem>) {
        storage.perHostSettingsFlow.update {
            hostSettingsList
                .map { it.copy(host = it.host.trim()) }
                .filter { it.host.isNotBlank() }
                .distinctBy { normalizePattern(it.host) }
        }
    }

    fun upsertForHost(item: PerHostSettingsItem) {
        val key = normalizePattern(item.host)
        if (key.isEmpty()) return
        storage.perHostSettingsFlow.update { current ->
            val filtered = current.filterNot { normalizePattern(it.host) == key }
            filtered + item.copy(host = item.host.trim())
        }
    }

    fun removeForHost(host: String) {
        val key = normalizePattern(host)
        if (key.isEmpty()) return
        storage.perHostSettingsFlow.update { current ->
            current.filterNot { normalizePattern(it.host) == key }
        }
    }

    companion object {
        fun normalizePattern(raw: String): String {
            return raw.trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .lowercase()
        }
    }
}

fun PerHostSettingsManager.getSettingsForURL(url: String): PerHostSettingsItem? {
    val httpUrl = url.toHttpUrlOrNull() ?: return null
    return getSettingsForHostAndPath(
        host = httpUrl.host,
        encodedPath = httpUrl.encodedPath,
    )
}
