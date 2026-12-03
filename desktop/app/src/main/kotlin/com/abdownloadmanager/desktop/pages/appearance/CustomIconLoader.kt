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
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.Surface
import org.jetbrains.skia.svg.SVGDOM
import java.io.File

/**
 * 本地自定义图片及 SVG 矢量图标加载器（基于 Skiko SkiaImage & SVGDOM）
 */
object CustomIconLoader {
    private const val MAX_IMAGE_FILE_BYTES = 32L * 1024L * 1024L
    private const val MAX_SVG_FILE_BYTES = 4L * 1024L * 1024L

    val SUPPORTED_IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "bmp")
    val SUPPORTED_ICON_EXTENSIONS = setOf("svg", "png", "jpg", "jpeg", "webp", "bmp")

    fun loadImageBitmap(bytes: ByteArray): ImageBitmap? {
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_FILE_BYTES) return null
        return runCatching {
            SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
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
                val image = SkiaImage.makeFromEncoded(bytes)
                val w = image.width
                val h = image.height
                if (w <= maxDimensionPx && h <= maxDimensionPx) {
                    return@use image.toComposeImageBitmap()
                }
                val scale = maxDimensionPx.toFloat() / maxOf(w, h).toFloat()
                val dstW = (w * scale).toInt().coerceAtLeast(1)
                val dstH = (h * scale).toInt().coerceAtLeast(1)
                val surface = Surface.makeRasterN32Premul(dstW, dstH)
                try {
                    surface.canvas.drawImageRect(
                        image,
                        SkiaRect.makeWH(w.toFloat(), h.toFloat()),
                        SkiaRect.makeWH(dstW.toFloat(), dstH.toFloat()),
                    )
                    surface.makeImageSnapshot().toComposeImageBitmap()
                } finally {
                    surface.close()
                    image.close()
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
