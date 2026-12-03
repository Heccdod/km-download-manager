package com.abdownloadmanager.desktop.pages.appearance

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import ir.amirab.util.compose.IconSource
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.svg.SVGDOM
import java.io.File

/**
 * 本地自定义图片及 SVG 矢量图标加载器（基于 Skiko SkiaImage & SVGDOM）
 */
object CustomIconLoader {
    private const val MAX_IMAGE_FILE_BYTES = 32L * 1024L * 1024L
    private const val MAX_SVG_FILE_BYTES = 4L * 1024L * 1024L
    const val DEFAULT_BLURRED_WALLPAPER_MAX_DIM_PX = 1280

    val SUPPORTED_IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "bmp")
    val SUPPORTED_ICON_EXTENSIONS = setOf("svg", "png", "jpg", "jpeg", "webp", "bmp")

    fun loadImageBitmap(bytes: ByteArray): ImageBitmap? {
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_FILE_BYTES) return null
        return runCatching {
            SkiaImage.makeFromEncoded(bytes).use { image ->
                image.toComposeImageBitmap()
            }
        }.getOrNull()
    }

    fun readImageBytes(file: File): ByteArray? {
        if (!file.exists() || !file.isFile || file.length() > MAX_IMAGE_FILE_BYTES) return null
        return runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun readResourceBytes(
        resourcePath: String,
        classLoader: ClassLoader = CustomIconLoader::class.java.classLoader,
    ): ByteArray? {
        return runCatching {
            classLoader.getResourceAsStream(resourcePath)?.use { stream ->
                val bytes = stream.readBytes()
                if (bytes.isEmpty() || bytes.size > MAX_IMAGE_FILE_BYTES) null else bytes
            }
        }.getOrNull()
    }

    /**
     * 壁纸离屏处理：
     * - blurRadiusDp <= 0f：保留原图清晰渲染；
     * - blurRadiusDp > 0f：在 CPU 光栅 Surface 上先按长边上限 maxDimensionPx（默认 1280px）等比降采样，
     *   再通过 Skia ImageFilter.makeBlur 离屏预模糊一次，避免首帧 OpenGL blur shader 编译与每帧实时 GPU 模糊开销。
     * 所有临时 Skia 原生对象（Image / Surface / Paint / ImageFilter / Snapshot）均严格释放。
     */
    fun loadProcessedWallpaperBitmap(
        bytes: ByteArray,
        blurRadiusDp: Float,
        maxDimensionPx: Int = DEFAULT_BLURRED_WALLPAPER_MAX_DIM_PX,
    ): ImageBitmap? {
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_FILE_BYTES) return null
        val safeBlur = blurRadiusDp.takeIf { it.isFinite() }?.coerceIn(0f, 32f) ?: 0f
        return runCatching {
            SkiaImage.makeFromEncoded(bytes).use { sourceImage ->
                if (safeBlur <= 0f) {
                    return@use sourceImage.toComposeImageBitmap()
                }
                val srcW = sourceImage.width
                val srcH = sourceImage.height
                if (srcW <= 0 || srcH <= 0) return@use null
                val clampedMaxDim = maxDimensionPx.coerceAtLeast(1)
                val (dstW, dstH) = if (srcW > clampedMaxDim || srcH > clampedMaxDim) {
                    val scale = clampedMaxDim.toFloat() / maxOf(srcW, srcH).toFloat()
                    (srcW * scale).toInt().coerceAtLeast(1) to (srcH * scale).toInt().coerceAtLeast(1)
                } else {
                    srcW to srcH
                }
                // 按 Skia 标准半径换算 sigma（1280px 窗口尺度下与原 Modifier.blur(dp) 观感一致）
                val sigma = safeBlur * 0.57735f + 0.5f
                Surface.makeRasterN32Premul(dstW, dstH).use { surface ->
                    ImageFilter.makeBlur(sigma, sigma, FilterTileMode.CLAMP).use { blurFilter ->
                        SkiaPaint().use { paint ->
                            paint.isAntiAlias = true
                            paint.imageFilter = blurFilter
                            try {
                                surface.canvas.drawImageRect(
                                    sourceImage,
                                    SkiaRect.makeWH(srcW.toFloat(), srcH.toFloat()),
                                    SkiaRect.makeWH(dstW.toFloat(), dstH.toFloat()),
                                    SamplingMode.LINEAR,
                                    paint,
                                    true,
                                )
                                surface.makeImageSnapshot().use { snapshot ->
                                    snapshot.toComposeImageBitmap()
                                }
                            } finally {
                                paint.imageFilter = null
                            }
                        }
                    }
                }
            }
        }.getOrNull()
    }

    fun loadImageBitmap(file: File): ImageBitmap? {
        if (!file.exists() || !file.isFile || file.length() > MAX_IMAGE_FILE_BYTES) return null
        return runCatching {
            loadImageBitmap(file.readBytes())
        }.getOrNull()
    }

    fun loadResourceBitmap(resourcePath: String, classLoader: ClassLoader = CustomIconLoader::class.java.classLoader): ImageBitmap? {
        return runCatching {
            classLoader.getResourceAsStream(resourcePath)?.use { stream ->
                loadImageBitmap(stream.readBytes())
            }
        }.getOrNull()
    }

    fun loadResourceThumbnailBitmap(
        resourcePath: String,
        maxDimensionPx: Int = 320,
        classLoader: ClassLoader = CustomIconLoader::class.java.classLoader,
    ): ImageBitmap? {
        return runCatching {
            classLoader.getResourceAsStream(resourcePath)?.use { stream ->
                val bytes = stream.readBytes()
                if (bytes.isEmpty() || bytes.size > MAX_IMAGE_FILE_BYTES) return null
                SkiaImage.makeFromEncoded(bytes).use { image ->
                    val w = image.width
                    val h = image.height
                    if (w <= maxDimensionPx && h <= maxDimensionPx) {
                        return@use image.toComposeImageBitmap()
                    }
                    val scale = maxDimensionPx.toFloat() / maxOf(w, h).toFloat()
                    val dstW = (w * scale).toInt().coerceAtLeast(1)
                    val dstH = (h * scale).toInt().coerceAtLeast(1)
                    Surface.makeRasterN32Premul(dstW, dstH).use { surface ->
                        surface.canvas.drawImageRect(
                            image,
                            SkiaRect.makeWH(w.toFloat(), h.toFloat()),
                            SkiaRect.makeWH(dstW.toFloat(), dstH.toFloat()),
                        )
                        surface.makeImageSnapshot().use { snapshot ->
                            snapshot.toComposeImageBitmap()
                        }
                    }
                }
            }
        }.getOrNull()
    }

    fun loadIconSource(file: File, requiredTint: Boolean = false): IconSource? {
        if (!file.exists() || !file.isFile) return null
        val ext = file.extension.lowercase()
        if (ext !in SUPPORTED_ICON_EXTENSIONS) return null

        val painter: Painter = if (ext == "svg") {
            loadSvgPainter(file) ?: return null
        } else {
            val bmp = loadImageBitmap(file) ?: return null
            BitmapPainter(bmp)
        }
        return IconSource.PainterIconSource(
            value = painter,
            requiredTint = requiredTint,
            uri = file.toURI().toString(),
        )
    }

    private fun loadSvgPainter(file: File): Painter? {
        if (!file.exists() || !file.isFile || file.length() > MAX_SVG_FILE_BYTES) return null
        return runCatching {
            val bytes = file.readBytes()
            if (bytes.isEmpty()) return null
            val dom = SVGDOM(Data.makeFromBytes(bytes))
            SvgDomPainter(dom)
        }.getOrNull()
    }

    private class SvgDomPainter(
        private val dom: SVGDOM,
    ) : Painter() {
        private var colorFilter: ColorFilter? = null
        private var alpha: Float = 1f

        override val intrinsicSize: Size = Size(24f, 24f)

        override fun applyAlpha(alpha: Float): Boolean {
            this.alpha = alpha
            return true
        }

        override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
            this.colorFilter = colorFilter
            return true
        }

        override fun DrawScope.onDraw() {
            if (size.width <= 0f || size.height <= 0f) return
            drawIntoCanvas { canvas ->
                val needLayer = colorFilter != null || alpha < 0.999f
                if (needLayer) {
                    val paint = Paint().apply {
                        this.alpha = this@SvgDomPainter.alpha
                        this.colorFilter = this@SvgDomPainter.colorFilter
                    }
                    canvas.saveLayer(Rect(Offset.Zero, size), paint)
                }
                runCatching {
                    dom.setContainerSize(size.width, size.height)
                    dom.render(canvas.nativeCanvas)
                }
                if (needLayer) {
                    canvas.restore()
                }
            }
        }
    }
}
