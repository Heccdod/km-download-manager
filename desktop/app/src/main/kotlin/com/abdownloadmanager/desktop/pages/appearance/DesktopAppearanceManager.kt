package com.abdownloadmanager.desktop.pages.appearance

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.abdownloadmanager.desktop.pages.home.ToolbarActionId
import com.abdownloadmanager.desktop.storage.AppSettingsStorage
import com.abdownloadmanager.desktop.storage.DesktopDefinedPaths
import com.abdownloadmanager.shared.ui.theme.parseHexColorOrNull
import com.abdownloadmanager.shared.ui.theme.toHexRgb
import ir.amirab.util.compose.IconSource
import ir.amirab.util.flow.mapStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * 桌面端外观自定义管理器（负责窗口背景预设/图片导入与透明度/模糊度调节、功能栏色彩与图标自定义）
 */
class DesktopAppearanceManager(
    private val scope: CoroutineScope,
    private val paths: DesktopDefinedPaths,
    private val persistence: AppearanceCustomizationPersistence,
    private val appSettings: AppSettingsStorage,
) {
    private val _config = MutableStateFlow(loadNormalizedConfig())
    val config = _config.asStateFlow()

    val toolbarColoredIcons = appSettings.toolbarColoredIcons

    private val _currentBackgroundBitmap = MutableStateFlow<ImageBitmap?>(null)
    val currentBackgroundBitmap = _currentBackgroundBitmap.asStateFlow()

    private val _presetThumbnails = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val presetThumbnails = _presetThumbnails.asStateFlow()

    val toolbarColorOverrides = config.mapStateFlow { cfg ->
        buildMap {
            cfg.toolbarColorOverrides.forEach { (key, hex) ->
                val actionId = ToolbarActionId.entries.find { it.name == key } ?: return@forEach
                val color = parseHexColorOrNull(hex) ?: return@forEach
                put(actionId, color)
            }
        }
    }

    private val _toolbarIconOverrides = MutableStateFlow<Map<ToolbarActionId, IconSource>>(emptyMap())
    val toolbarIconOverrides = _toolbarIconOverrides.asStateFlow()

    init {
        refreshBackgroundBitmapAsync(_config.value)
        refreshToolbarIconsAsync(_config.value)
        preloadPresetThumbnailsAsync()
    }

    private fun loadNormalizedConfig(): AppearanceCustomizationConfig {
        val loaded = runCatching { persistence.load() }.getOrDefault(AppearanceCustomizationConfig())
        return loaded.copy(
            backgroundOpacity = loaded.backgroundOpacity.coerceIn(0f, 1f),
            backgroundBlurRadiusDp = loaded.backgroundBlurRadiusDp.coerceIn(0f, 32f),
            backgroundReadabilityOverlay = loaded.backgroundReadabilityOverlay.coerceIn(0f, 0.85f),
        )
    }

    private fun commitConfig(transform: (AppearanceCustomizationConfig) -> AppearanceCustomizationConfig) {
        val updated = synchronized(this) {
            val next = transform(_config.value)
            _config.value = next
            scope.launch(Dispatchers.IO) {
                runCatching { persistence.save(next) }
            }
            next
        }
        return updated.let { Unit }
    }

    fun selectPresetBackground(presetId: String) {
        if (BUILTIN_BACKGROUND_PRESETS.none { it.id == presetId }) return
        commitConfig {
            it.copy(
                backgroundMode = BackgroundMode.PRESET,
                selectedPresetId = presetId,
            )
        }
        refreshBackgroundBitmapAsync(_config.value)
    }

    fun disableBackground() {
        commitConfig {
            it.copy(backgroundMode = BackgroundMode.NONE)
        }
        _currentBackgroundBitmap.value = null
    }

    fun importCustomBackground(sourceFile: File): Boolean {
        if (!sourceFile.exists() || !sourceFile.isFile) return false
        val ext = sourceFile.extension.lowercase()
        if (ext !in CustomIconLoader.SUPPORTED_IMAGE_EXTENSIONS) return false
        val decoded = CustomIconLoader.loadImageBitmap(sourceFile) ?: return false

        val dir = paths.customBackgroundsDir.toFile().apply { mkdirs() }
        // 清理旧自定义背景副本以防无限积累
        dir.listFiles()?.forEach { oldFile ->
            if (oldFile.isFile) oldFile.delete()
        }
        val destFile = File(dir, "bg_${System.currentTimeMillis()}.$ext")
        return runCatching {
            sourceFile.copyTo(destFile, overwrite = true)
            commitConfig {
                it.copy(
                    backgroundMode = BackgroundMode.CUSTOM_FILE,
                    customBackgroundPath = destFile.absolutePath,
                )
            }
            _currentBackgroundBitmap.value = decoded
            true
        }.getOrDefault(false)
    }

    fun updateBackgroundAppearance(
        opacity: Float? = null,
        blurRadiusDp: Float? = null,
        readabilityOverlay: Float? = null,
    ) {
        commitConfig { cur ->
            cur.copy(
                backgroundOpacity = (opacity ?: cur.backgroundOpacity).coerceIn(0f, 1f),
                backgroundBlurRadiusDp = (blurRadiusDp ?: cur.backgroundBlurRadiusDp).coerceIn(0f, 32f),
                backgroundReadabilityOverlay = (readabilityOverlay ?: cur.backgroundReadabilityOverlay).coerceIn(0f, 0.85f),
            )
        }
    }

    fun setToolbarColoredIcons(enabled: Boolean) {
        appSettings.toolbarColoredIcons.value = enabled
    }

    fun setToolbarActionColor(actionId: ToolbarActionId, color: Color?) {
        commitConfig { cur ->
            val nextMap = cur.toolbarColorOverrides.toMutableMap()
            if (color == null) {
                nextMap.remove(actionId.name)
            } else {
                nextMap[actionId.name] = color.toHexRgb()
            }
            cur.copy(toolbarColorOverrides = nextMap)
        }
    }

    fun importToolbarActionIcon(
        actionId: ToolbarActionId,
        sourceFile: File,
        tinted: Boolean = false,
    ): Boolean {
        if (!sourceFile.exists() || !sourceFile.isFile) return false
        val ext = sourceFile.extension.lowercase()
        if (ext !in CustomIconLoader.SUPPORTED_ICON_EXTENSIONS) return false

        val dir = paths.customIconsDir.toFile().apply { mkdirs() }
        val prefix = "${actionId.name}_"
        dir.listFiles()?.filter { it.isFile && it.name.startsWith(prefix) }?.forEach { it.delete() }
        val destFile = File(dir, "${prefix}${System.currentTimeMillis()}.$ext")

        return runCatching {
            sourceFile.copyTo(destFile, overwrite = true)
            val iconSource = CustomIconLoader.loadIconSource(destFile, requiredTint = tinted)
            if (iconSource == null) {
                destFile.delete()
                return false
            }
            commitConfig { cur ->
                val nextIcons = cur.toolbarIconOverrides.toMutableMap().apply {
                    put(actionId.name, destFile.absolutePath)
                }
                val nextTinted = cur.toolbarIconTintedActions.toMutableSet().apply {
                    if (tinted) add(actionId.name) else remove(actionId.name)
                }
                cur.copy(
                    toolbarIconOverrides = nextIcons,
                    toolbarIconTintedActions = nextTinted,
                )
            }
            _toolbarIconOverrides.update { it + (actionId to iconSource) }
            true
        }.getOrDefault(false)
    }

    fun setToolbarIconTinted(actionId: ToolbarActionId, tinted: Boolean) {
        val currentPath = _config.value.toolbarIconOverrides[actionId.name] ?: return
        val file = File(currentPath)
        val iconSource = CustomIconLoader.loadIconSource(file, requiredTint = tinted) ?: return
        commitConfig { cur ->
            val nextTinted = cur.toolbarIconTintedActions.toMutableSet().apply {
                if (tinted) add(actionId.name) else remove(actionId.name)
            }
            cur.copy(toolbarIconTintedActions = nextTinted)
        }
        _toolbarIconOverrides.update { it + (actionId to iconSource) }
    }

    fun resetToolbarActionIcon(actionId: ToolbarActionId) {
        val oldPath = _config.value.toolbarIconOverrides[actionId.name]
        commitConfig { cur ->
            cur.copy(
                toolbarIconOverrides = cur.toolbarIconOverrides - actionId.name,
                toolbarIconTintedActions = cur.toolbarIconTintedActions - actionId.name,
            )
        }
        _toolbarIconOverrides.update { it - actionId }
        oldPath?.let { runCatching { File(it).delete() } }
    }

    fun resetAllToolbarCustomizations() {
        val pathsToDelete = _config.value.toolbarIconOverrides.values.toList()
        commitConfig { cur ->
            cur.copy(
                toolbarColorOverrides = emptyMap(),
                toolbarIconOverrides = emptyMap(),
                toolbarIconTintedActions = emptySet(),
            )
        }
        _toolbarIconOverrides.value = emptyMap()
        appSettings.toolbarColoredIcons.value = true
        scope.launch(Dispatchers.IO) {
            pathsToDelete.forEach { runCatching { File(it).delete() } }
        }
    }

    private fun refreshBackgroundBitmapAsync(cfg: AppearanceCustomizationConfig) {
        scope.launch(Dispatchers.IO) {
            val bitmap = when (cfg.backgroundMode) {
                BackgroundMode.NONE -> null
                BackgroundMode.PRESET -> {
                    val preset = BUILTIN_BACKGROUND_PRESETS.find { it.id == cfg.selectedPresetId }
                        ?: BUILTIN_BACKGROUND_PRESETS.first()
                    CustomIconLoader.loadResourceBitmap(preset.resourcePath)
                }

                BackgroundMode.CUSTOM_FILE -> {
                    val file = cfg.customBackgroundPath?.let(::File)
                    if (file != null && file.exists()) CustomIconLoader.loadImageBitmap(file) else null
                }
            }
            _currentBackgroundBitmap.value = bitmap
        }
    }

    private fun refreshToolbarIconsAsync(cfg: AppearanceCustomizationConfig) {
        scope.launch(Dispatchers.IO) {
            val map = buildMap {
                cfg.toolbarIconOverrides.forEach { (key, path) ->
                    val actionId = ToolbarActionId.entries.find { it.name == key } ?: return@forEach
                    val tinted = key in cfg.toolbarIconTintedActions
                    val icon = CustomIconLoader.loadIconSource(File(path), requiredTint = tinted)
                    if (icon != null) {
                        put(actionId, icon)
                    }
                }
            }
            _toolbarIconOverrides.value = map
        }
    }

    private fun preloadPresetThumbnailsAsync() {
        scope.launch(Dispatchers.IO) {
            val loaded = buildMap {
                BUILTIN_BACKGROUND_PRESETS.forEach { preset ->
                    CustomIconLoader.loadResourceBitmap(preset.resourcePath)?.let { bmp ->
                        put(preset.id, bmp)
                    }
                }
            }
            _presetThumbnails.value = loaded
        }
    }
}
