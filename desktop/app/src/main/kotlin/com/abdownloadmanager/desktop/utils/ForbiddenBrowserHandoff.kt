package com.abdownloadmanager.desktop.utils

import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import ir.amirab.downloader.exception.UnSuccessfulResponseException
import ir.amirab.downloader.utils.ExceptionUtils
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Collections
import java.util.IdentityHashMap

/**
 * 403 常驻提示卡片用户操作类型。
 */
enum class ForbiddenToastAction {
    /** 将目标站点设为免自动捕获，清理 0 字节空失败任务并交回默认浏览器下载 */
    HandoffAndDisableAutoCapture,

    /** 不修改站点规则，清理 0 字节空失败任务并交回默认浏览器下载 */
    HandoffOnly,

    /** 忽略本次提示，关闭卡片并保留下载任务 */
    Ignore,
}

/**
 * HTTP 403 被拒下载的精确识别、站点主机提取与浏览器交回链接决策工具。
 */
object ForbiddenBrowserHandoff {
    const val HTTP_FORBIDDEN_CODE = 403
    private const val MAX_CAUSE_CHAIN_DEPTH = 32
    private val UNSUCCESSFUL_RESPONSE_CLASS_NAME =
        UnSuccessfulResponseException::class.qualifiedName
            ?: "ir.amirab.downloader.exception.UnSuccessfulResponseException"

    /**
     * 从异常及其嵌套 `cause` 链中提取首个 `UnSuccessfulResponseException` 的 HTTP 状态码。
     * 正常取消（如用户手动暂停/取消）直接返回 null，不误判为服务端拒绝。
     */
    fun extractHttpStatusCode(throwable: Throwable?): Int? {
        if (throwable == null || ExceptionUtils.isNormalCancellation(throwable)) {
            return null
        }
        val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < MAX_CAUSE_CHAIN_DEPTH && visited.add(current)) {
            if (current is UnSuccessfulResponseException) {
                return current.code
            }
            current = current.cause
            depth++
        }
        return null
    }

    /**
     * 判断异常（直出或嵌套在 `TooManyErrorException` / `PartTooManyErrorException` 等包装异常内）
     * 是否对应 HTTP 403 Forbidden。
     */
    fun isHttp403Error(throwable: Throwable?): Boolean {
        return extractHttpStatusCode(throwable) == HTTP_FORBIDDEN_CODE
    }

    /**
     * 判断映射后的 `DownloadErrorReason` 是否对应 HTTP 403 Forbidden。
     * 优先检查显式 `httpStatusCode`，同时兼容历史/反序列化缺少该字段的错误对象。
     */
    fun isHttp403Reason(reason: DownloadErrorReason?): Boolean {
        if (reason == null) return false
        reason.httpStatusCode?.let { return it == HTTP_FORBIDDEN_CODE }
        val isHttpResponseException = reason.throwableName == UNSUCCESSFUL_RESPONSE_CLASS_NAME ||
            reason.throwableName.endsWith(".UnSuccessfulResponseException")
        if (!isHttpResponseException) return false
        val parsedCode = reason.throwableMessage
            ?.trimStart()
            ?.substringBefore('|')
            ?.trim()
            ?.toIntOrNull()
        return parsedCode == HTTP_FORBIDDEN_CODE
    }

    /**
     * 提取用于写入「免自动捕获」规则的目标站点主机名：
     * - 优先取来源页 `downloadPage` 的主机名，确保扩展侧
     *   `findSiteRuleForUrl(pageUrl, siteRules) ?? findSiteRuleForUrl(targetUrl, siteRules)` 命中来源站点并立即放行；
     * - 若 `downloadPage` 为空、非 HTTP(S)（如 `about:blank`/`blob:`）或无效，则回退取 `downloadUrl` 的主机名；
     * - 自动剥离端口号并规范化大小写，IPv6 字面量统一以 RFC 5952 带方括号格式（如 `[::1]`、`[2001:db8::1]`）返回。
     */
    fun extractTargetSiteHost(downloadPage: String?, downloadUrl: String?): String? {
        return extractHostFromUrl(downloadPage) ?: extractHostFromUrl(downloadUrl)
    }

    /**
     * 从单个 URL 或主机字符串中提取规范化主机名（不含端口，IPv6 带方括号）。
     */
    fun extractHostFromUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val httpUrl = if (trimmed.contains("://")) {
            trimmed.toHttpUrlOrNull()
        } else {
            parseSchemelessHttpUrl(trimmed)
        } ?: return null

        val host = httpUrl.host.trim().lowercase()
        if (host.isEmpty()) return null
        return if (host.contains(':')) "[$host]" else host
    }

    private fun parseSchemelessHttpUrl(trimmed: String): okhttp3.HttpUrl? {
        if (trimmed.startsWith("[")) {
            return "http://$trimmed".toHttpUrlOrNull()
        }
        val authority = trimmed.substringBefore('/').substringBefore('?').substringBefore('#')
        val colonCount = authority.count { it == ':' }
        if (colonCount >= 2) {
            // 裸 IPv6 地址（如 ::1 或 2001:db8::1）
            return "http://[$authority]".toHttpUrlOrNull()
        }
        if (colonCount == 1) {
            // 排除 about:blank / javascript:... / data:... 等非 HTTP 伪协议，仅放行 host:port
            val afterColon = authority.substringAfter(':')
            if (afterColon.isEmpty() || !afterColon.all { it.isDigit() }) {
                return null
            }
        }
        return "http://$trimmed".toHttpUrlOrNull()
    }

    /**
     * 决策交回默认浏览器时要打开的链接：
     * - 优先打开原下载链接 `downloadUrl`：对于 Cloudflare 等带浏览器验证态的站点，
     *   用户在已通过验证的默认浏览器中打开 `downloadUrl` 通常会直接触发下载；
     *   对于普通直链也能一步开始下载，避免停留在中间页再找按钮。
     * - 仅当 `downloadUrl` 为空或非有效 HTTP(S) 链接时，才回退打开来源页 `downloadPage`。
     */
    fun resolveBrowserHandoffUrl(downloadUrl: String?, downloadPage: String?): String? {
        val validDownloadUrl = downloadUrl?.trim()?.takeIf { it.toHttpUrlOrNull() != null }
        if (validDownloadUrl != null) return validDownloadUrl

        val validDownloadPage = downloadPage?.trim()?.takeIf { it.toHttpUrlOrNull() != null }
        if (validDownloadPage != null) return validDownloadPage

        return downloadUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: downloadPage?.trim()?.takeIf { it.isNotEmpty() }
    }
}
