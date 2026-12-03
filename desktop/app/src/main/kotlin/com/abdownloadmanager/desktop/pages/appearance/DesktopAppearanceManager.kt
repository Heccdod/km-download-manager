package com.abdownloadmanager.desktop.pages.appearance

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import com.abdownloadmanager.desktop.pages.home.ToolbarActionId
import com.abdownloadmanager.desktop.storage.AppSettingsStorage
import com.abdownloadmanager.desktop.storage.DesktopDefinedPaths
import com.abdownloadmanager.shared.ui.theme.ThemeManager
import com.abdownloadmanager.shared.ui.theme.parseHexColorOrNull
import com.abdownloadmanager.shared.ui.theme.toHexRgb
import com.abdownloadmanager.shared.util.ui.MyColors
import ir.amirab.util.compose.IconSource
import ir.amirab.util.flow.combineStateFlows
import ir.amirab.util.flow.mapStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

data class EffectiveBackgroundRenderState(
    val bitmap: ImageBitmap?,
    val opacity: Float,
    val blurRadiusDp: Float,
    val readabilityOverlay: Float,
)

private data class ThemeBackdropKey(
    val themeId: String,
    val backgroundPresetId: String?,
    val customBackgroundPath: String?,
)

private sealed interface WallpaperSource {
    val cacheSourceId: String

    data class Resource(val resourcePath: String) : WallpaperSource {
        override val cacheSourceId: String = "res:$resourcePath"
    }

    data class LocalFile(
        val absolutePath: String,
        val lastModified: Long,
        val length: Long,
    ) : WallpaperSource {
        override val cacheSourceId: String = "file:$absolutePath:$lastModified:$length"
    }
}

private data class WallpaperRenderRequest(
    val source: WallpaperSource,
    val blurBucket: Int,
) {
    val blurRadiusDp: Float
        get() = blurBucket / 10f
}

internal data class WallpaperCacheKey(
    val sourceId: String,
    val blurBucket: Int,
    val maxDimensionPx: Int,
)

/**
 * 离屏预模糊壁纸 LRU 缓存：
 * - 按（图片来源 + 模糊半径 0.1dp 桶 + 最大边长）缓存已处理的 ImageBitmap，命中时直接复用；
 * - 额外缓存最近一张壁纸的原始字节流，拖动模糊滑块时无需反复读取磁盘。
 */
internal class ProcessedWallpaperCache(
    private val maxEntries: Int = 8,
) {
    private val lock = Any()
    private val bitmapCache = object : LinkedHashMap<WallpaperCacheKey, ImageBitmap>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WallpaperCacheKey, ImageBitmap>?): Boolean {
            return size > maxEntries
        }
    }
    private var lastRawSourceId: String? = null
    private var lastRawBytes: ByteArray? = null

    private val hits = AtomicInteger(0)
    private val misses = AtomicInteger(0)

    fun hitCount(): Int = hits.get()
    fun missCount(): Int = misses.get()
    fun cacheSize(): Int = synchronized(lock) { bitmapCache.size }

    fun getOrProcess(
        sourceId: String,
        blurRadiusDp: Float,
        maxDimensionPx: Int = CustomIconLoader.DEFAULT_BLURRED_WALLPAPER_MAX_DIM_PX,
        bytesProvider: () -> ByteArray?,
    ): ImageBitmap? {
        val safeBlur = blurRadiusDp.takeIf { it.isFinite() }?.coerceIn(0f, 32f) ?: 0f
        val blurBucket = (safeBlur * 10f).roundToInt()
        val effectiveMaxDim = if (blurBucket > 0) maxDimensionPx else 0
        val key = WallpaperCacheKey(
            sourceId = sourceId,
            blurBucket = blurBucket,
            maxDimensionPx = effectiveMaxDim,
        )
        synchronized(lock) {
            bitmapCache[key]?.let { cached ->
                hits.incrementAndGet()
                return cached
            }
        }
        misses.incrementAndGet()

        val rawBytes = synchronized(lock) {
            if (lastRawSourceId == sourceId) lastRawBytes else null
        } ?: bytesProvider()?.also { loaded ->
            synchronized(lock) {
                lastRawSourceId = sourceId
                lastRawBytes = loaded
            }
        } ?: return null

        val processed = CustomIconLoader.loadProcessedWallpaperBitmap(
            bytes = rawBytes,
            blurRadiusDp = blurBucket / 10f,
            maxDimensionPx = maxDimensionPx,
        ) ?: return null

        synchronized(lock) {
            bitmapCache[key] = processed
        }
        return processed
    }
}

/**
 * 桌面端外观自定义管理器（负责窗口背景跟随主题/独立预设/图片导入、透明度/模糊度调节、功能栏色彩与图标自定义）
 */
class DesktopAppearanceManager(
    private val scope: CoroutineScope,
    private val paths: DesktopDefinedPaths,
    private val persistence: AppearanceCustomizationPersistence,
    private val appSettings: AppSettingsStorage,
    private val themeManager: ThemeManager,
) {
    private val _config = MutableStateFlow(loadNormalizedConfig())
    val config = _config.asStateFlow()

    val toolbarColoredIcons = appSettings.toolbarColoredIcons

    private val _currentBackgroundBitmap = MutableStateFlow<ImageBitmap?>(null)
    val currentBackgroundBitmap = _currentBackgroundBitmap.asStateFlow()

    private val _presetThumbnails = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val presetThumbnails = _presetThumbnails.asStateFlow()

    val effectiveBackgroundState: StateFlow<EffectiveBackgroundRenderState> = combineStateFlows(
        config,
        currentBackgroundBitmap,
        themeManager.currentThemeColor,
    ) { cfg, bitmap, themeColors ->
        val themePreset = if (cfg.backgroundMode == BackgroundMode.FOLLOW_THEME) {
            findBuiltinBackgroundPreset(themeColors.backgroundPresetId)
        } else {
            null
        }
        val hasCustomThemeBg = cfg.backgroundMode == BackgroundMode.FOLLOW_THEME &&
            !themeColors.customBackgroundPath.isNullOrBlank()
        val hasThemePreset = cfg.backgroundMode == BackgroundMode.FOLLOW_THEME && themePreset != null

        val resolvedOpacity = when {
            hasCustomThemeBg -> (themeColors.backgroundOpacity ?: cfg.backgroundOpacity.takeIf { !cfg.useThemeDefaultBackdropTuning } ?: 0.45f).coerceIn(0f, 1f)
            hasThemePreset -> (themeColors.backgroundOpacity ?: if (cfg.useThemeDefaultBackdropTuning) themePreset!!.defaultOpacity else cfg.backgroundOpacity).coerceIn(0f, 1f)
            else -> cfg.backgroundOpacity
        }
        val resolvedBlur = when {
            hasCustomThemeBg || hasThemePreset -> (themeColors.backgroundBlurRadiusDp ?: cfg.backgroundBlurRadiusDp).coerceIn(0f, 24f)
            else -> cfg.backgroundBlurRadiusDp
        }
        val resolvedOverlay = when {
            hasCustomThemeBg -> (themeColors.backgroundReadabilityOverlay ?: cfg.backgroundReadabilityOverlay.takeIf { !cfg.useThemeDefaultBackdropTuning } ?: 0.18f).coerceIn(0f, 0.85f)
            hasThemePreset -> (themeColors.backgroundReadabilityOverlay ?: if (cfg.useThemeDefaultBackdropTuning) themePreset!!.defaultReadabilityOverlay else cfg.backgroundReadabilityOverlay).coerceIn(0f, 0.85f)
            else -> cfg.backgroundReadabilityOverlay
        }

        EffectiveBackgroundRenderState(
            bitmap = bitmap,
            opacity = resolvedOpacity,
            blurRadiusDp = resolvedBlur,
            readabilityOverlay = resolvedOverlay,
        )
    }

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

    private val wallpaperCache = ProcessedWallpaperCache(maxEntries = 8)

    init {
        observeThemeBackdropChanges()
        observeBackgroundRenderRequests()
        refreshToolbarIconsAsync(_config.value)
    }

    private val presetThumbnailsRequested = AtomicBoolean(false)

    fun ensurePresetThumbnailsLoaded() {
        if (!presetThumbnailsRequested.compareAndSet(false, true)) return
        preloadPresetThumbnailsAsync()
    }

    private fun observeThemeBackdropChanges() {
        scope.launch {
            var lastObservedKey: ThemeBackdropKey? = null
            themeManager.currentThemeColor
                .map { ThemeBackdropKey(it.id, it.backgroundPresetId, it.customBackgroundPath) }
                .distinctUntilChanged()
                .collect { key ->
                    val isFirst = lastObservedKey == null
                    lastObservedKey = key
                    val hasThemeBackdrop = !key.backgroundPresetId.isNullOrBlank() || !key.customBackgroundPath.isNullOrBlank()
                    val cur = _config.value
                    // 若用户主动切换或保存了带专属背景的主题，切回跟随主题模式以免旧独立设置遮蔽主题背景
                    if (!isFirst && hasThemeBackdrop && cur.backgroundMode != BackgroundMode.FOLLOW_THEME) {
                        commitConfig {
                            it.copy(
                                backgroundMode = BackgroundMode.FOLLOW_THEME,
                                useThemeDefaultBackdropTuning = true,
                            )
                        }
                    }
                }
        }
    }

    private fun observeBackgroundRenderRequests() {
        scope.launch(Dispatchers.IO) {
            combine(config, themeManager.currentThemeColor) { cfg, themeColors ->
                resolveBackgroundRenderRequest(cfg, themeColors)
            }
                .distinctUntilChanged()
                .collectLatest { request ->
                    if (request == null) {
                        _currentBackgroundBitmap.value = null
                        return@collectLatest
                    }
                    val rendered = renderWallpaperFromCache(request)
                    // 离屏渲染为同步 CPU 操作，写入状态前检查协程取消，防止快切无背景/拖滑块时废弃帧回写
                    currentCoroutineContext().ensureActive()
                    _currentBackgroundBitmap.value = rendered
                }
        }
    }

    private fun resolveBackgroundRenderRequest(
        cfg: AppearanceCustomizationConfig,
        themeColors: MyColors,
    ): WallpaperRenderRequest? {
        val themePreset = if (cfg.backgroundMode == BackgroundMode.FOLLOW_THEME) {
            findBuiltinBackgroundPreset(themeColors.backgroundPresetId)
        } else {
            null
        }
        val hasCustomThemeBg = cfg.backgroundMode == BackgroundMode.FOLLOW_THEME &&
            !themeColors.customBackgroundPath.isNullOrBlank()
        val hasThemePreset = cfg.backgroundMode == BackgroundMode.FOLLOW_THEME && themePreset != null

        val source: WallpaperSource? = when (cfg.backgroundMode) {
            BackgroundMode.NONE -> null
            BackgroundMode.FOLLOW_THEME -> {
                resolveLocalFileSource(themeColors.customBackgroundPath)
                    ?: themePreset?.let { WallpaperSource.Resource(it.resourcePath) }
            }

            BackgroundMode.PRESET -> {
                val preset = findBuiltinBackgroundPreset(cfg.selectedPresetId)
                    ?: BUILTIN_BACKGROUND_PRESETS.first()
                WallpaperSource.Resource(preset.resourcePath)
            }

            BackgroundMode.CUSTOM_FILE -> resolveLocalFileSource(cfg.customBackgroundPath)
        }
        if (source == null) return null

        val resolvedBlur = when {
            hasCustomThemeBg || hasThemePreset -> (themeColors.backgroundBlurRadiusDp ?: cfg.backgroundBlurRadiusDp).coerceIn(0f, 24f)
            else -> cfg.backgroundBlurRadiusDp
        }.coerceIn(0f, 32f)

        return WallpaperRenderRequest(
            source = source,
            blurBucket = (resolvedBlur * 10f).roundToInt(),
        )
    }

    private fun resolveLocalFileSource(path: String?): WallpaperSource.LocalFile? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists() || !file.isFile) return null
        return WallpaperSource.LocalFile(
            absolutePath = file.absolutePath,
            lastModified = file.lastModified(),
            length = file.length(),
        )
    }

    private fun renderWallpaperFromCache(request: WallpaperRenderRequest): ImageBitmap? {
        return wallpaperCache.getOrProcess(
            sourceId = request.source.cacheSourceId,
            blurRadiusDp = request.blurRadiusDp,
        ) {
            when (val src = request.source) {
                is WallpaperSource.Resource -> CustomIconLoader.readResourceBytes(src.resourcePath)
                is WallpaperSource.LocalFile -> CustomIconLoader.readImageBytes(File(src.absolutePath))
            }
        }
    }

    private fun loadNormalizedConfig(): AppearanceCustomizationConfig {
        val loaded = runCatching { persistence.load() }.getOrDefault(AppearanceCustomizationConfig())
        val validPreset = findBuiltinBackgroundPreset(loaded.selectedPresetId)
        val normalizedMode = if (loaded.backgroundMode == BackgroundMode.PRESET && validPreset == null) {
            BackgroundMode.FOLLOW_THEME
        } else {
            loaded.backgroundMode
        }
        return loaded.copy(
            backgroundMode = normalizedMode,
            selectedPresetId = validPreset?.id ?: BUILTIN_BACKGROUND_PRESETS.first().id,
            backgroundOpacity = loaded.backgroundOpacity.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.45f,
            backgroundBlurRadiusDp = loaded.backgroundBlurRadiusDp.takeIf { it.isFinite() }?.coerceIn(0f, 32f) ?: 0f,
            backgroundReadabilityOverlay = loaded.backgroundReadabilityOverlay.takeIf { it.isFinite() }?.coerceIn(0f, 0.85f) ?: 0.18f,
        )
    }

    private fun commitConfig(transform: (AppearanceCustomizationConfig) -> AppearanceCustomizationConfig) {
        synchronized(this) {
            val next = transform(_config.value)
            _config.value = next
            scope.launch(Dispatchers.IO) {
                runCatching { persistence.save(next) }
            }
        }
    }

    fun followThemeBackground() {
        commitConfig {
            it.copy(
                backgroundMode = BackgroundMode.FOLLOW_THEME,
                useThemeDefaultBackdropTuning = true,
            )
        }
    }

    fun selectPresetBackground(presetId: String) {
        val preset = findBuiltinBackgroundPreset(presetId) ?: return
        commitConfig {
            it.copy(
                backgroundMode = BackgroundMode.PRESET,
                selectedPresetId = preset.id,
                backgroundOpacity = preset.defaultOpacity,
                backgroundReadabilityOverlay = preset.defaultReadabilityOverlay,
            )
        }
    }

    fun disableBackground() {
        commitConfig {
            it.copy(backgroundMode = BackgroundMode.NONE)
        }
        _currentBackgroundBitmap.value = null
    }

    /**
     * 导入图片供特定主题作为自定义背景，保留已有其他主题的背景文件不被误删。
     */
    fun importThemeBackgroundFile(sourceFile: File): String? {
        if (!sourceFile.exists() || !sourceFile.isFile) return null
        val ext = sourceFile.extension.lowercase()
        if (ext !in CustomIconLoader.SUPPORTED_IMAGE_EXTENSIONS) return null
        CustomIconLoader.loadImageBitmap(sourceFile) ?: return null

        val dir = paths.customBackgroundsDir.toFile().apply { mkdirs() }
        val destFile = File(dir, "theme_bg_${System.currentTimeMillis()}.$ext")
        return runCatching {
            sourceFile.copyTo(destFile, overwrite = true)
            destFile.absolutePath
        }.getOrNull()
    }

    /**
     * 在 IO 线程异步使用本方法加载预览背景图（支持内置预设与本地自定义文件路径）。
     */
    fun loadPreviewBitmap(presetId: String?, customPath: String?): ImageBitmap? {
        if (!customPath.isNullOrBlank()) {
            val file = File(customPath)
            if (file.exists() && file.isFile) {
                CustomIconLoader.loadImageBitmap(file)?.let { return it }
            }
        }
        if (!presetId.isNullOrBlank()) {
            findBuiltinBackgroundPreset(presetId)?.let { preset ->
                return CustomIconLoader.loadResourceBitmap(preset.resourcePath)
            }
        }
        return null
    }

    fun importCustomBackground(sourceFile: File): Boolean {
        if (!sourceFile.exists() || !sourceFile.isFile) return false
        val ext = sourceFile.extension.lowercase()
        if (ext !in CustomIconLoader.SUPPORTED_IMAGE_EXTENSIONS) return false
        val decoded = CustomIconLoader.loadImageBitmap(sourceFile) ?: return false

        val dir = paths.customBackgroundsDir.toFile().apply { mkdirs() }
        dir.listFiles()?.forEach { oldFile ->
            if (oldFile.isFile && oldFile.name.startsWith("bg_")) oldFile.delete()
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
            if (_config.value.backgroundBlurRadiusDp <= 0f) {
                _currentBackgroundBitmap.value = decoded
            }
            true
        }.getOrDefault(false)
    }

    fun updateBackgroundAppearance(
        opacity: Float? = null,
        blurRadiusDp: Float? = null,
        readabilityOverlay: Float? = null,
    ) {
        commitConfig { cur ->
            val currentEffective = effectiveBackgroundState.value
            val nextOpacity = (opacity ?: currentEffective.opacity).coerceIn(0f, 1f)
            val nextOverlay = (readabilityOverlay ?: currentEffective.readabilityOverlay).coerceIn(0f, 0.85f)
            cur.copy(
                useThemeDefaultBackdropTuning = if (opacity != null || readabilityOverlay != null) {
                    false
                } else {
                    cur.useThemeDefaultBackdropTuning
                },
                backgroundOpacity = nextOpacity,
                backgroundBlurRadiusDp = (blurRadiusDp ?: cur.backgroundBlurRadiusDp).coerceIn(0f, 32f),
                backgroundReadabilityOverlay = nextOverlay,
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
                    CustomIconLoader.loadResourceThumbnailBitmap(preset.resourcePath, maxDimensionPx = 320)?.let { bmp ->
                        put(preset.id, bmp)
                    }
                }
            }
            _presetThumbnails.value = loaded
        }
    }
}
