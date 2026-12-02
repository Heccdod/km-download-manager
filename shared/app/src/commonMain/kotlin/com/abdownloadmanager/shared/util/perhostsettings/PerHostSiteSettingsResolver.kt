package com.abdownloadmanager.shared.util.perhostsettings

import ir.amirab.downloader.ResolvedSiteRule
import ir.amirab.downloader.SiteSettingsResolver
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 将应用的站点规则管理服务适配为下载引擎可用的 SiteSettingsResolver
 */
class PerHostSiteSettingsResolver(
    private val perHostSettingsManager: PerHostSettingsManager,
) : SiteSettingsResolver {
    override fun resolveForUrl(url: String): ResolvedSiteRule? {
        val item = perHostSettingsManager.getSettingsForURL(url) ?: run {
            val host = url.toHttpUrlOrNull()?.host ?: return null
            perHostSettingsManager.getSettingsForHost(host) ?: return null
        }
        return ResolvedSiteRule(
            ruleKey = PerHostSettingsManager.normalizePattern(item.host),
            username = item.username,
            password = item.password,
            userAgent = item.userAgent,
            threadCount = item.threadCount,
            speedLimit = item.speedLimit,
            maxConcurrentDownloads = item.maxConcurrentDownloads,
            customHeaders = item.customHeaders,
        )
    }
}
