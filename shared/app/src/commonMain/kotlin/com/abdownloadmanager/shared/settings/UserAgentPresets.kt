package com.abdownloadmanager.shared.settings

import com.abdownloadmanager.resources.Res
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource

data class UserAgentPreset(
    val title: StringSource,
    val value: String,
)

/**
 * 常用浏览器与下载工具 User-Agent 预设集合
 */
object UserAgentPresets {
    val all: List<UserAgentPreset> = listOf(
        UserAgentPreset(
            title = Res.string.ua_preset_default.asStringSource(),
            value = "",
        ),
        UserAgentPreset(
            title = Res.string.ua_preset_chrome_win.asStringSource(),
            value = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36",
        ),
        UserAgentPreset(
            title = Res.string.ua_preset_edge_win.asStringSource(),
            value = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36 Edg/134.0.0.0",
        ),
        UserAgentPreset(
            title = Res.string.ua_preset_firefox_win.asStringSource(),
            value = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:136.0) Gecko/20100101 Firefox/136.0",
        ),
        UserAgentPreset(
            title = Res.string.ua_preset_safari_mac.asStringSource(),
            value = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.3 Safari/605.1.15",
        ),
        UserAgentPreset(
            title = Res.string.ua_preset_chrome_android.asStringSource(),
            value = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36",
        ),
        UserAgentPreset(
            title = Res.string.ua_preset_safari_ios.asStringSource(),
            value = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_3 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.3 Mobile/15E148 Safari/604.1",
        ),
        UserAgentPreset(
            title = Res.string.ua_preset_curl.asStringSource(),
            value = "curl/8.12.1",
        ),
        UserAgentPreset(
            title = Res.string.ua_preset_wget.asStringSource(),
            value = "Wget/1.25.0",
        ),
    )

    fun asPairs(): List<Pair<StringSource, String>> = all.map { it.title to it.value }
}
