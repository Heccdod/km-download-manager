package com.abdownloadmanager.shared.ui.theme

import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.util.ui.MyColors
import com.abdownloadmanager.shared.util.ui.theme.ISystemThemeDetector
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.flow.combineStateFlows
import ir.amirab.util.flow.mapStateFlow
import ir.amirab.util.guardedEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.Serializable

/**
 * 自定义主题调色板持久化契约（由平台层实现文件读写）。
 */
interface CustomThemePersistence {
    fun load(): List<CustomThemeEntry>
    fun save(entries: List<CustomThemeEntry>)
}

object NoOpCustomThemePersistence : CustomThemePersistence {
    override fun load(): List<CustomThemeEntry> = emptyList()
    override fun save(entries: List<CustomThemeEntry>) {}
}

@Serializable
data class CustomThemeStorePayload(
    val themes: List<CustomThemeEntry> = emptyList(),
)

@Serializable
data class CustomThemeEntry(
    val id: String,
    val name: String,
    val isLight: Boolean,
    val primary: String,
    val primaryVariant: String,
    val onPrimary: String,
    val secondary: String,
    val secondaryVariant: String,
    val onSecondary: String,
    val background: String,
    val onBackground: String,
    val surface: String,
    val onSurface: String,
    val error: String,
    val onError: String,
    val success: String,
    val onSuccess: String,
    val warning: String,
    val onWarning: String,
    val info: String,
    val onInfo: String,
    val backgroundPresetId: String? = null,
    val customBackgroundPath: String? = null,
    val backgroundOpacity: Float? = null,
    val backgroundBlurRadiusDp: Float? = null,
    val backgroundReadabilityOverlay: Float? = null,
) {
    fun toMyColors(): MyColors? {
        val primaryColor = parseHexColorOrNull(primary) ?: return null
        val primaryVariantColor = parseHexColorOrNull(primaryVariant) ?: primaryColor
        val onPrimaryColor = parseHexColorOrNull(onPrimary) ?: return null
        val secondaryColor = parseHexColorOrNull(secondary) ?: return null
        val secondaryVariantColor = parseHexColorOrNull(secondaryVariant) ?: secondaryColor
        val onSecondaryColor = parseHexColorOrNull(onSecondary) ?: return null
        val backgroundColor = parseHexColorOrNull(background) ?: return null
        val onBackgroundColor = parseHexColorOrNull(onBackground) ?: return null
        val surfaceColor = parseHexColorOrNull(surface) ?: return null
        val onSurfaceColor = parseHexColorOrNull(onSurface) ?: return null
        val errorColor = parseHexColorOrNull(error) ?: return null
        val onErrorColor = parseHexColorOrNull(onError) ?: return null
        val successColor = parseHexColorOrNull(success) ?: return null
        val onSuccessColor = parseHexColorOrNull(onSuccess) ?: return null
        val warningColor = parseHexColorOrNull(warning) ?: return null
        val onWarningColor = parseHexColorOrNull(onWarning) ?: return null
        val infoColor = parseHexColorOrNull(info) ?: return null
        val onInfoColor = parseHexColorOrNull(onInfo) ?: return null

        return MyColors(
            id = id,
            name = name,
            primary = primaryColor,
            primaryVariant = primaryVariantColor,
            onPrimary = onPrimaryColor,
            secondary = secondaryColor,
            secondaryVariant = secondaryVariantColor,
            onSecondary = onSecondaryColor,
            background = backgroundColor,
            onBackground = onBackgroundColor,
            onSurface = onSurfaceColor,
            surface = surfaceColor,
            error = errorColor,
            onError = onErrorColor,
            success = successColor,
            onSuccess = onSuccessColor,
            warning = warningColor,
            onWarning = onWarningColor,
            info = infoColor,
            onInfo = onInfoColor,
            isLight = isLight,
            backgroundPresetId = backgroundPresetId,
            customBackgroundPath = customBackgroundPath,
            backgroundOpacity = backgroundOpacity?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
            backgroundBlurRadiusDp = backgroundBlurRadiusDp?.takeIf { it.isFinite() }?.coerceIn(0f, 32f),
            backgroundReadabilityOverlay = backgroundReadabilityOverlay?.takeIf { it.isFinite() }?.coerceIn(0f, 0.85f),
        )
    }

    companion object {
        fun fromMyColors(colors: MyColors): CustomThemeEntry {
            return CustomThemeEntry(
                id = colors.id,
                name = colors.name,
                isLight = colors.isLight,
                primary = colors.primary.toHexRgb(),
                primaryVariant = colors.primaryVariant.toHexRgb(),
                onPrimary = colors.onPrimary.toHexRgb(),
                secondary = colors.secondary.toHexRgb(),
                secondaryVariant = colors.secondaryVariant.toHexRgb(),
                onSecondary = colors.onSecondary.toHexRgb(),
                background = colors.background.toHexRgb(),
                onBackground = colors.onBackground.toHexRgb(),
                surface = colors.surface.toHexRgb(),
                onSurface = colors.onSurface.toHexRgb(),
                error = colors.error.toHexRgb(),
                onError = colors.onError.toHexRgb(),
                success = colors.success.toHexRgb(),
                onSuccess = colors.onSuccess.toHexRgb(),
                warning = colors.warning.toHexRgb(),
                onWarning = colors.onWarning.toHexRgb(),
                info = colors.info.toHexRgb(),
                onInfo = colors.onInfo.toHexRgb(),
                backgroundPresetId = colors.backgroundPresetId,
                customBackgroundPath = colors.customBackgroundPath,
                backgroundOpacity = colors.backgroundOpacity,
                backgroundBlurRadiusDp = colors.backgroundBlurRadiusDp,
                backgroundReadabilityOverlay = colors.backgroundReadabilityOverlay,
            )
        }
    }
}

fun Color.toHexRgb(): String {
    val rgb = toArgb() and 0xFFFFFF
    return "#${rgb.toString(16).uppercase().padStart(6, '0')}"
}

fun parseHexColorOrNull(input: String): Color? {
    val cleaned = input.trim().removePrefix("#")
    return when (cleaned.length) {
        6 -> cleaned.toLongOrNull(16)?.let { Color(0xFF000000L or it) }
        8 -> cleaned.toLongOrNull(16)?.let { Color(it) }
        else -> null
    }
}

class ThemeManager(
    private val scope: CoroutineScope,
    private val appSettings: ThemeSettingsStorage,
    private val osThemeDetector: ISystemThemeDetector,
    private val customThemePersistence: CustomThemePersistence = NoOpCustomThemePersistence,
) {
    companion object {
        val defaultThemes = DefaultThemes.getAll()
        val DefaultDarkTheme = DefaultThemes.getDefaultDark()
        val DefaultLightTheme = DefaultThemes.getDefaultLight()
        val DefaultTheme = DefaultDarkTheme
        val DEFAULT_THEME_ID = DefaultTheme.id
        val systemThemeInfo = ThemeInfo(
            id = "system",
            name = Res.string.system.asStringSource(),
            color = Color.Gray,
        )
    }

    private val savedCustomEntries = mutableMapOf<String, CustomThemeEntry>()

    private val _availableThemes = MutableStateFlow(emptyList<MyColors>())
    val availableThemes = _availableThemes.asStateFlow()

    fun getThemeById(themeId: String): MyColors? {
        return availableThemes.value.find {
            it.id == themeId
        }
    }

    fun isBuiltInTheme(themeId: String): Boolean {
        return defaultThemes.any { it.id == themeId }
    }

    fun hasBuiltInOverride(themeId: String): Boolean {
        return synchronized(this) {
            isBuiltInTheme(themeId) && savedCustomEntries.containsKey(themeId)
        }
    }

    val selectableThemes = availableThemes.mapStateFlow {
        buildList {
            if (osThemeDetector.isSupported) {
                add(systemThemeInfo)
            }
            addAll(it.map { colors ->
                colors.toThemeInfo()
            })
        }
    }

    val selectableDarkThemes = availableThemes.mapStateFlow {
        it.filter { !it.isLight }.map { colors -> colors.toThemeInfo() }
    }

    val selectableLightThemes = availableThemes.mapStateFlow {
        it.filter { it.isLight }.map { colors -> colors.toThemeInfo() }
    }

    private val themeIds = selectableThemes.mapStateFlow {
        it.map { themeInfo -> themeInfo.id }
    }

    val currentThemeInfo = combineStateFlows(
        appSettings.theme, selectableThemes
    ) { themeId, possibleThemes ->
        possibleThemes.find {
            it.id == themeId
        } ?: possibleThemes.find {
            it.id == DEFAULT_THEME_ID
        } ?: systemThemeInfo
    }

    val selectedDarkThemeInfo = combineStateFlows(
        appSettings.defaultDarkTheme, selectableThemes
    ) { themeId, possibleThemes ->
        possibleThemes.find {
            it.id == themeId
        } ?: possibleThemes.find {
            it.id == DefaultDarkTheme.id
        } ?: DefaultDarkTheme.toThemeInfo()
    }

    val selectedLightThemeInfo = combineStateFlows(
        appSettings.defaultLightTheme, selectableThemes
    ) { themeId, possibleThemes ->
        possibleThemes.find {
            it.id == themeId
        } ?: possibleThemes.find {
            it.id == DefaultLightTheme.id
        } ?: DefaultLightTheme.toThemeInfo()
    }

    private val osDarkModeFlow = MutableStateFlow(false)

    // 观察 availableThemes 而非仅观察 themeIds，确保编辑已有预设后调色板立即热刷新
    val currentThemeColor = combineStateFlows(
        availableThemes,
        appSettings.theme,
        appSettings.defaultDarkTheme,
        appSettings.defaultLightTheme,
        osDarkModeFlow,
    ) { themes, themeId, userDefaultDarkThemeId, userDefaultLightThemeId, osThemeIsDark ->
        val id = if (themeId == systemThemeInfo.id) {
            if (osThemeIsDark) {
                userDefaultDarkThemeId
            } else {
                userDefaultLightThemeId
            }
        } else {
            themeId
        }
        themes.find { it.id == id } ?: DefaultTheme
    }

    fun setTheme(themeId: String) {
        synchronized(this) {
            if (themeId == systemThemeInfo.id) {
                registerSystemThemeDetector()
            } else {
                unRegisterSystemThemeDetector()
            }
            if (themeIds.value.contains(themeId)) {
                appSettings.theme.value = themeId
            } else {
                // 主题 ID 无效时回退默认主题
                appSettings.theme.value = DEFAULT_THEME_ID
            }
        }
    }

    fun setDarkTheme(themeId: String) {
        synchronized(this) {
            appSettings.defaultDarkTheme.value = if (themeIds.value.contains(themeId)) {
                themeId
            } else {
                DefaultDarkTheme.id
            }
        }
    }

    fun setLightTheme(themeId: String) {
        synchronized(this) {
            appSettings.defaultLightTheme.value = if (themeIds.value.contains(themeId)) {
                themeId
            } else {
                DefaultLightTheme.id
            }
        }
    }

    /**
     * 保存新增自定义主题或覆盖修改已有预设主题，并持久化到磁盘。
     */
    fun saveTheme(colors: MyColors, selectAfterSave: Boolean = true): MyColors {
        val sanitized = colors.copy(
            id = colors.id.trim().ifEmpty { generateUniqueCustomThemeId() },
            name = colors.name.trim().ifEmpty { "Custom Theme" },
        )
        synchronized(this) {
            savedCustomEntries[sanitized.id] = CustomThemeEntry.fromMyColors(sanitized)
            rebuildAvailableThemesLocked()
            persistCustomEntriesLocked()
            if (selectAfterSave) {
                setTheme(sanitized.id)
            }
        }
        return sanitized
    }

    /**
     * 将被用户修改过的内置主题还原为官方默认配色。
     */
    fun resetBuiltInTheme(themeId: String): Boolean {
        if (!isBuiltInTheme(themeId)) return false
        synchronized(this) {
            val removed = savedCustomEntries.remove(themeId) ?: return false
            rebuildAvailableThemesLocked()
            persistCustomEntriesLocked()
            return removed.id == themeId
        }
    }

    /**
     * 删除用户自建的自定义主题（内置预设不可删除，只能重置）。
     */
    fun deleteCustomTheme(themeId: String): Boolean {
        if (isBuiltInTheme(themeId)) return false
        synchronized(this) {
            savedCustomEntries.remove(themeId) ?: return false
            rebuildAvailableThemesLocked()
            persistCustomEntriesLocked()
            if (appSettings.theme.value == themeId) {
                setTheme(DEFAULT_THEME_ID)
            }
            if (appSettings.defaultDarkTheme.value == themeId) {
                setDarkTheme(DefaultDarkTheme.id)
            }
            if (appSettings.defaultLightTheme.value == themeId) {
                setLightTheme(DefaultLightTheme.id)
            }
            return true
        }
    }

    fun generateUniqueCustomThemeId(): String {
        val existingIds = _availableThemes.value.map { it.id }.toSet() + savedCustomEntries.keys
        var index = 1
        while (true) {
            val candidate = "custom_theme_$index"
            if (candidate !in existingIds && candidate != systemThemeInfo.id) {
                return candidate
            }
            index++
        }
    }

    private fun rebuildAvailableThemesLocked() {
        val builtIns = defaultThemes.map { builtIn ->
            savedCustomEntries[builtIn.id]?.toMyColors() ?: builtIn
        }
        val builtInIds = defaultThemes.map { it.id }.toSet()
        val extras = savedCustomEntries.values
            .filter { it.id !in builtInIds && it.id != systemThemeInfo.id }
            .mapNotNull { it.toMyColors() }
        _availableThemes.value = builtIns + extras
    }

    private fun persistCustomEntriesLocked() {
        runCatching {
            customThemePersistence.save(savedCustomEntries.values.toList())
        }
    }

    private var booted = guardedEntry()

    fun boot() {
        booted.action {
            synchronized(this) {
                savedCustomEntries.clear()
                runCatching { customThemePersistence.load() }
                    .getOrDefault(emptyList())
                    .forEach { entry ->
                        if (entry.toMyColors() != null) {
                            savedCustomEntries[entry.id] = entry
                        }
                    }
                rebuildAvailableThemesLocked()
            }
            setTheme(appSettings.theme.value)
        }
    }

    private var osUpdateFlowJob: Job? = null
    private fun registerSystemThemeDetector() {
        osUpdateFlowJob?.cancel()
        if (osThemeDetector.isSupported) {
            // 立即同步当前系统深浅色状态
            osDarkModeFlow.value = osThemeDetector.isDark()
            osUpdateFlowJob = osThemeDetector.systemThemeFlow.onEach { isDark ->
                osDarkModeFlow.value = isDark
            }.launchIn(scope)
        }
    }

    private fun unRegisterSystemThemeDetector() {
        osUpdateFlowJob?.cancel()
        osUpdateFlowJob = null
    }
}

/**
 * 主题在下拉列表中的摘要展示模型
 */
@Stable
data class ThemeInfo(
    val id: String,
    val name: StringSource,
    val color: Color,
)

private fun MyColors.toThemeInfo(): ThemeInfo {
    val localizedName = when {
        id == DefaultThemes.chinaInk.id && name == DefaultThemes.chinaInk.name ->
            Res.string.background_preset_china_ink.asStringSource()

        id == DefaultThemes.moonlitNight.id && name == DefaultThemes.moonlitNight.name ->
            Res.string.background_preset_moonlit_night.asStringSource()

        id == DefaultThemes.midAutumnMoon.id && name == DefaultThemes.midAutumnMoon.name ->
            Res.string.background_preset_mid_autumn_moon.asStringSource()

        id == DefaultThemes.verdantBreeze.id && name == DefaultThemes.verdantBreeze.name ->
            Res.string.background_preset_verdant_breeze.asStringSource()

        id == DefaultThemes.crimsonLantern.id && name == DefaultThemes.crimsonLantern.name ->
            Res.string.background_preset_crimson_lantern.asStringSource()

        else -> name.asStringSource()
    }
    return ThemeInfo(
        id = id,
        name = localizedName,
        color = if (backgroundPresetId != null || !customBackgroundPath.isNullOrBlank()) primary else surface,
    )
}
