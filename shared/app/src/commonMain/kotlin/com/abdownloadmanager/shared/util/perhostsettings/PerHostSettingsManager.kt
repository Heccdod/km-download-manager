package com.abdownloadmanager.shared.util.perhostsettings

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
     * 按域名与可选路径前缀通配符精准匹配最优先的一条站点规则：
     * 1. 带路径规则优先于纯域名规则；
     * 2. 主机精确匹配优先于主机通配符；
     * 3. 禁止无边界子串命中，防止恶意域名利用 substring/suffix 越权继承凭据；
     * 4. 同优先级下通配符 `*` 越少、规则越长越具体者优先。
     */
    fun getSettingsForHostAndPath(host: String, encodedPath: String): PerHostSettingsItem? {
        val normalizedHost = normalizeHost(host)
        val normalizedPath = if (encodedPath.startsWith("/")) encodedPath else "/$encodedPath"

        return getStorageData()
            .mapNotNull { item ->
                val pattern = normalizePattern(item.host)
                if (pattern.isEmpty()) return@mapNotNull null
                val slashIdx = pattern.indexOf('/')
                val rawHostPattern = if (slashIdx >= 0) pattern.substring(0, slashIdx) else pattern
                val hostPattern = normalizeHost(rawHostPattern)
                val pathPattern = if (slashIdx >= 0) pattern.substring(slashIdx) else null
                if (!matchesHostPattern(hostPattern, normalizedHost)) return@mapNotNull null
                if (pathPattern != null && !matchesPathPattern(pathPattern, normalizedPath)) {
                    return@mapNotNull null
                }
                MatchCandidate(
                    item = item,
                    hasPathPattern = pathPattern != null,
                    exactHost = !hostPattern.contains('*'),
                    wildcardCount = pattern.count { it == '*' },
                    hostLength = hostPattern.length,
                    totalLength = pattern.length,
                )
            }
            .sortedWith(
                compareByDescending<MatchCandidate> { it.hasPathPattern }
                    .thenByDescending { it.exactHost }
                    .thenBy { it.wildcardCount }
                    .thenByDescending { it.hostLength }
                    .thenByDescending { it.totalLength }
            )
            .firstOrNull()
            ?.item
    }

    private data class MatchCandidate(
        val item: PerHostSettingsItem,
        val hasPathPattern: Boolean,
        val exactHost: Boolean,
        val wildcardCount: Int,
        val hostLength: Int,
        val totalLength: Int,
    )

    private fun matchesHostPattern(hostPattern: String, host: String): Boolean {
        if (hostPattern.isEmpty() || host.isEmpty()) return false
        if (!hostPattern.contains('*')) {
            return host == hostPattern
        }
        if (hostPattern.startsWith("*.")) {
            val base = hostPattern.removePrefix("*.")
            if (base.isEmpty()) return false
            if (!base.contains('*')) {
                return host.endsWith(".$base") && host.length > base.length + 1
            }
            val regex = Regex("^([^.]+\\.)+" + escapeWildcardSegment(base, starRegex = "[^.]*") + "$")
            return regex.matches(host)
        }
        val regex = Regex("^" + escapeWildcardSegment(hostPattern, starRegex = "[^.]*") + "$")
        return regex.matches(host)
    }

    private fun matchesPathPattern(pathPattern: String, encodedPath: String): Boolean {
        if (pathPattern == "/" || pathPattern == "/*") return true
        if (!pathPattern.contains('*')) {
            val trimmedRule = pathPattern.trimEnd('/')
            return encodedPath == pathPattern ||
                encodedPath == trimmedRule ||
                encodedPath.startsWith("$trimmedRule/")
        }
        val regex = Regex("^" + escapeWildcardSegment(pathPattern, starRegex = ".*") + "$")
        return regex.matches(encodedPath)
    }

    private fun escapeWildcardSegment(pattern: String, starRegex: String): String {
        val sb = StringBuilder(pattern.length * 2)
        for (ch in pattern) {
            if (ch == '*') {
                sb.append(starRegex)
            } else {
                sb.append(Regex.escape(ch.toString()))
            }
        }
        return sb.toString()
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

    /**
     * 将指定站点主机的自动捕获设为关闭（`autoCapture = false`）：
     * - 若已存在同主机精确规则（忽略大小写、协议前缀与端口，兼容 IPv6 规范化），仅局部更新 `autoCapture = false`，
     *   完整保留既有规则中的凭据、并发数、线程数、限速、User-Agent、自定义 Header 与悬浮栏开关；
     * - 若不存在精确主机规则，则新建一条仅含 `host` 与 `autoCapture = false` 的规则，不篡改通配符或路径规则。
     * 该更新通过 `perHostSettingsFlow` 自动触发桌面端 `SiteSyncBridge` 同步至 `ExtensionSyncStorage`。
     */
    fun disableAutoCaptureForHost(host: String): PerHostSettingsItem? {
        val rawHostPart = normalizePattern(host).trimEnd('/').substringBefore('/')
        val normalizedHost = normalizeHost(rawHostPart)
        if (normalizedHost.isEmpty()) return null

        var updatedItem: PerHostSettingsItem? = null
        storage.perHostSettingsFlow.update { current ->
            val matchIndex = current.indexOfFirst { existing ->
                val existingPattern = normalizePattern(existing.host).trimEnd('/')
                if (existingPattern.contains('/') || existingPattern.contains('*')) {
                    false
                } else {
                    normalizeHost(existingPattern) == normalizedHost
                }
            }
            if (matchIndex >= 0) {
                val existing = current[matchIndex]
                val next = existing.copy(autoCapture = false)
                updatedItem = next
                current.toMutableList().apply { set(matchIndex, next) }
            } else {
                val created = PerHostSettingsItem(
                    host = normalizedHost,
                    autoCapture = false,
                )
                updatedItem = created
                current + created
            }
        }
        return updatedItem
    }

    companion object {
        fun normalizePattern(raw: String): String {
            return raw.trim()
                .lowercase()
                .removePrefix("https://")
                .removePrefix("http://")
        }

        /**
         * 规范化主机名并剥离可选端口：
         * - 兼容 `[::1]:8080` / `[2001:0db8::0001]:443` 等 IPv6 字面量，保留完整 `[...]` 区间并仅剥离 `]` 之后的 `:port`；
         * - 兼容 OkHttp `HttpUrl.host` 返回的不带方括号的裸 IPv6（如 `::1`），统一规范为 `[...]` 并按 RFC 5952 压缩规范化；
         * - 常规域名 / IPv4 仍按首个 `:` 剥离端口。
         */
        private fun normalizeHost(rawHost: String): String {
            val trimmed = rawHost.trim().lowercase()
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("[")) {
                val closingBracketIdx = trimmed.indexOf(']')
                return if (closingBracketIdx > 0) {
                    canonicalizeIpv6Literal(trimmed.substring(0, closingBracketIdx + 1))
                } else {
                    trimmed
                }
            }
            if (trimmed.count { it == ':' } >= 2) {
                return canonicalizeIpv6Literal("[$trimmed]")
            }
            return trimmed.substringBefore(':')
        }

        private fun canonicalizeIpv6Literal(bracketed: String): String {
            if (bracketed.contains('*')) return bracketed
            val canonical = "http://$bracketed".toHttpUrlOrNull()?.host
            if (canonical.isNullOrEmpty()) return bracketed
            return if (canonical.contains(':')) "[$canonical]" else canonical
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
