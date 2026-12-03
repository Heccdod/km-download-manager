package com.abdownloadmanager.desktop.pages.settings

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.FileFont
import androidx.compose.ui.text.platform.ResourceFont
import com.abdownloadmanager.desktop.storage.AppSettingsStorage
import com.abdownloadmanager.resources.Res
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.contants.FILE_PROTOCOL
import ir.amirab.util.compose.contants.RESOURCE_PROTOCOL
import ir.amirab.util.compose.contants.SYSTEM_PROTOCOL
import ir.amirab.util.flow.combineStateFlows
import ir.amirab.util.flow.mapStateFlow
import ir.amirab.util.guardedEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.awt.GraphicsEnvironment
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.toPath


class FontManager(
    private val appSettings: AppSettingsStorage,
) {
    companion object {
        private const val DEFAULT_FONT_ID = "default"
        val defaultFontInfo = FontInfo(
            id = DEFAULT_FONT_ID,
            uri = "",
            name = Res.string.default.asStringSource(),
            fontFamily = FontFamily.Default,
        )

        fun getUsableFontFamilyNamesOfSystem(): List<String> {
            return GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames
                .toList()
        }
    }

    private val _availableFonts = MutableStateFlow(emptyList<FontInfo>())
    val availableFonts = _availableFonts.asStateFlow()

    private fun getFontByUri(uri: String): FontFamily? {
        return runCatching {
            FontFamilyUtil.fromUri(URI.create(uri))
        }
            .onFailure {
                it.printStackTrace()
            }
            .getOrNull()
    }

    val selectableFonts = availableFonts.mapStateFlow {
        buildList {
            add(defaultFontInfo)
            addAll(it)
        }
    }

    val currentFontInfo = combineStateFlows(
        appSettings.font,
        selectableFonts,
    ) { fontId, possibleFonts ->
        val fontId = fontId ?: DEFAULT_FONT_ID
        possibleFonts.find {
            it.id == fontId
        } ?: possibleFonts.find {
            it.id == DEFAULT_FONT_ID
        }!!
    }

    val currentFontFamily = currentFontInfo.mapStateFlow {
        it.fontFamily
    }

    fun setFont(fontId: String?) {
        synchronized(this) {
            val fontId = fontId ?: DEFAULT_FONT_ID
            val font = availableFonts.value.find { it.id == fontId }
                ?: defaultFontInfo

            appSettings.font.value = font.takeIf {
                it != defaultFontInfo
            }?.uri
        }
    }

    private val booted = guardedEntry()
    private val systemFontsRequested = AtomicBoolean(false)
    private val fontLoaderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun boot() {
        booted.action {
            // 冷启动仅按需加载当前配置的那 1 个字体，跳过全量系统字体枚举以缩短首帧耗时
            val savedFontUri = appSettings.font.value?.takeIf { it.isNotBlank() && it != DEFAULT_FONT_ID }
            if (savedFontUri != null) {
                val fontFamily = getFontByUri(savedFontUri)
                if (fontFamily != null) {
                    val fontName = runCatching { URI.create(savedFontUri).schemeSpecificPart }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: savedFontUri
                    val info = FontInfo(
                        id = savedFontUri,
                        uri = savedFontUri,
                        name = fontName.asStringSource(),
                        fontFamily = fontFamily,
                    )
                    _availableFonts.value = listOf(info)
                }
            }
            setFont(appSettings.font.value)
        }
    }

    /**
     * 打开字体设置时在后台 IO 线程懒加载系统全部可用字体。
     */
    fun ensureSystemFontsLoaded() {
        if (!systemFontsRequested.compareAndSet(false, true)) return
        fontLoaderScope.launch {
            val systemFontFamilies = getUsableFontFamilyNamesOfSystem()
                .mapNotNull { fontFamilyName ->
                    val uri = runCatching {
                        URI(SYSTEM_PROTOCOL, fontFamilyName, null).toString()
                    }.onFailure { throwable ->
                        println("system font family with name:\"$fontFamilyName\" can't be used: $throwable")
                    }.getOrNull() ?: return@mapNotNull null
                    val fontFamily = getFontByUri(uri) ?: return@mapNotNull null
                    FontInfo(
                        id = uri,
                        uri = uri,
                        name = fontFamilyName.asStringSource(),
                        fontFamily = fontFamily,
                    )
                }

            _availableFonts.update { existing ->
                (existing + systemFontFamilies).distinctBy { it.id }
            }
            setFont(appSettings.font.value)
        }
    }

}

/**
 * This is for demonstration purposes of a font
 */
@Immutable
data class FontInfo(
    val id: String,
    val uri: String,
    val name: StringSource,
    val fontFamily: FontFamily,
)

private object FontFamilyUtil {
    @OptIn(ExperimentalTextApi::class)
    fun fromUri(uri: URI): FontFamily {
        return when (uri.scheme) {
            FILE_PROTOCOL -> {
                return FontFamily(
                    FileFont(uri.toPath().toFile())
                )
            }

            RESOURCE_PROTOCOL -> {
                val path = uri.schemeSpecificPart
                require(path.isNotEmpty())
                FontFamily(
                    ResourceFont(uri.schemeSpecificPart)
                )
            }

            SYSTEM_PROTOCOL -> {
                // This is a system font, we can use it directly
                val name = uri.schemeSpecificPart
                require(name.isNotEmpty())
                FontFamily(name)
            }

            else -> throw IllegalArgumentException("Unsupported font URI scheme: ${uri.scheme}")
        }
    }
}
