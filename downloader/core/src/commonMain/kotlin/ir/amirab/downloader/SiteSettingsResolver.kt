package ir.amirab.downloader

/**
 * 已解析匹配到的站点级覆盖规则（与具体 UI 存储解耦）
 */
data class ResolvedSiteRule(
    val ruleKey: String,
    val username: String? = null,
    val password: String? = null,
    val userAgent: String? = null,
    val threadCount: Int? = null,
    val speedLimit: Long? = null,
    val maxConcurrentDownloads: Int? = null,
    val customHeaders: Map<String, String>? = null,
)

interface SiteSettingsResolver {
    fun resolveForUrl(url: String): ResolvedSiteRule?
}
