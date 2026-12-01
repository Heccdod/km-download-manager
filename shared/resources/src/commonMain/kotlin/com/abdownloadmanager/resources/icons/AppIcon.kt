package com.abdownloadmanager.resources.icons

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

private fun PathBuilder.roundedRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    radius: Float,
) {
    val c = radius * 0.55228475f
    moveTo(left + radius, top)
    horizontalLineTo(right - radius)
    curveTo(right - radius + c, top, right, top + radius - c, right, top + radius)
    verticalLineTo(bottom - radius)
    curveTo(right, bottom - radius + c, right - radius + c, bottom, right - radius, bottom)
    horizontalLineTo(left + radius)
    curveTo(left + radius - c, bottom, left, bottom - radius + c, left, bottom - radius)
    verticalLineTo(top + radius)
    curveTo(left, top + radius - c, left + radius - c, top, left + radius, top)
    close()
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    val c = r * 0.55228475f
    moveTo(cx, cy - r)
    curveTo(cx + c, cy - r, cx + r, cy - c, cx + r, cy)
    curveTo(cx + r, cy + c, cx + c, cy + r, cx, cy + r)
    curveTo(cx - c, cy + r, cx - r, cy + c, cx - r, cy)
    curveTo(cx - r, cy - c, cx - c, cy - r, cx, cy - r)
    close()
}

val ABDMIcons.AppIcon: ImageVector
    get() {
        if (_AppIcon != null) {
            return _AppIcon!!
        }
        val squircleClip = PathData { roundedRect(16f, 16f, 496f, 496f, 112f) }
        _AppIcon = ImageVector.Builder(
            name = "AppIcon",
            defaultWidth = 48.dp,
            defaultHeight = 48.dp,
            viewportWidth = 512f,
            viewportHeight = 512f
        ).apply {
            // 深空曜石圆角底座
            path(
                fill = Brush.linearGradient(
                    colorStops = arrayOf(
                        0f to Color(0xFF141C32),
                        0.48f to Color(0xFF0A0F1E),
                        1f to Color(0xFF050710)
                    ),
                    start = Offset(73.6f, 54.4f),
                    end = Offset(438.4f, 467.2f)
                )
            ) {
                roundedRect(16f, 16f, 496f, 496f, 112f)
            }

            group(clipPathData = squircleClip) {
                // 暗黑环境青蓝/赛博紫反射光晕
                path(
                    fill = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to Color(0x3800F5D4),
                            0.55f to Color(0x1200BBF9),
                            1f to Color(0x0000BBF9)
                        ),
                        center = Offset(380.8f, 121.6f),
                        radius = 230.4f
                    )
                ) {
                    moveTo(16f, 16f)
                    horizontalLineTo(496f)
                    verticalLineTo(496f)
                    horizontalLineTo(16f)
                    close()
                }
                path(
                    fill = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to Color(0x3D9B5DE5),
                            0.55f to Color(0x144361EE),
                            1f to Color(0x004361EE)
                        ),
                        center = Offset(371.2f, 400f),
                        radius = 240f
                    )
                ) {
                    moveTo(16f, 16f)
                    horizontalLineTo(496f)
                    verticalLineTo(496f)
                    horizontalLineTo(16f)
                    close()
                }

                // 背景径向脉冲细环
                path(
                    stroke = SolidColor(Color(0x1438F9D7)),
                    strokeLineWidth = 1.2f,
                ) {
                    circle(212f, 252f, 148f)
                }
                path(
                    stroke = SolidColor(Color(0x178B5CF6)),
                    strokeLineWidth = 1.2f,
                ) {
                    circle(212f, 252f, 212f)
                }

                // 多线程并发下载流光残影（右上切入）
                path(
                    stroke = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0x0064FFDA),
                            0.5f to Color(0x5248CAE4),
                            1f to Color(0x8D64FFDA)
                        ),
                        start = Offset(428f, 88f),
                        end = Offset(366f, 146f)
                    ),
                    strokeLineWidth = 5f,
                    strokeLineCap = StrokeCap.Round
                ) {
                    moveTo(428f, 88f)
                    lineTo(366f, 146f)
                }
                path(
                    stroke = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0x0064FFDA),
                            0.5f to Color(0x3648CAE4),
                            1f to Color(0x5C64FFDA)
                        ),
                        start = Offset(444f, 128f),
                        end = Offset(394f, 174f)
                    ),
                    strokeLineWidth = 3.5f,
                    strokeLineCap = StrokeCap.Round
                ) {
                    moveTo(444f, 128f)
                    lineTo(394f, 174f)
                }
                path(
                    stroke = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0x0064FFDA),
                            0.5f to Color(0x3B48CAE4),
                            1f to Color(0x6664FFDA)
                        ),
                        start = Offset(378f, 62f),
                        end = Offset(338f, 99f)
                    ),
                    strokeLineWidth = 3.5f,
                    strokeLineCap = StrokeCap.Round
                ) {
                    moveTo(378f, 62f)
                    lineTo(338f, 99f)
                }

                // 左侧 I：超导下载主干立柱 + 玻璃折面 + 下行光轨箭头
                path(
                    fill = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0xFF64FFDA),
                            0.46f to Color(0xFF00C8FF),
                            1f to Color(0xFF2557FF)
                        ),
                        start = Offset(158f, 100f),
                        end = Offset(158f, 390f)
                    )
                ) {
                    moveTo(128f, 128f)
                    curveTo(128f, 119f, 132f, 112f, 139f, 107f)
                    lineTo(154f, 98f)
                    curveTo(160f, 94f, 168f, 94f, 174f, 96f)
                    lineTo(182f, 99f)
                    curveTo(186f, 101f, 188f, 106f, 188f, 112f)
                    lineTo(188f, 376f)
                    curveTo(188f, 384f, 182f, 390f, 174f, 390f)
                    lineTo(142f, 390f)
                    curveTo(134f, 390f, 128f, 384f, 128f, 376f)
                    close()
                }
                path(
                    fill = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0x75FFFFFF),
                            0.45f to Color(0x1AFFFFFF),
                            1f to Color(0x00FFFFFF)
                        ),
                        start = Offset(128f, 100f),
                        end = Offset(188f, 390f)
                    )
                ) {
                    moveTo(128f, 128f)
                    curveTo(128f, 119f, 132f, 112f, 139f, 107f)
                    lineTo(154f, 98f)
                    curveTo(158f, 95f, 163f, 94f, 168f, 95f)
                    lineTo(156f, 390f)
                    lineTo(142f, 390f)
                    curveTo(134f, 390f, 128f, 384f, 128f, 376f)
                    close()
                }
                path(
                    stroke = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0x26FFFFFF),
                            0.55f to Color(0xE0A5FFF0),
                            1f to Color(0xFFFFFFFF)
                        ),
                        start = Offset(158f, 144f),
                        end = Offset(158f, 332f)
                    ),
                    strokeLineWidth = 7f,
                    strokeLineCap = StrokeCap.Round
                ) {
                    moveTo(158f, 144f)
                    lineTo(158f, 332f)
                }
                path(
                    stroke = SolidColor(Color(0xF2FFFFFF)),
                    strokeLineWidth = 6.5f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round
                ) {
                    moveTo(145f, 318f)
                    lineTo(158f, 336f)
                    lineTo(171f, 318f)
                }

                // 右下加速冲刺翼 \
                path(
                    fill = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0xFF3B82F6),
                            0.52f to Color(0xFF7C3AED),
                            1f to Color(0xFFE040FB)
                        ),
                        start = Offset(214f, 234f),
                        end = Offset(380f, 388f)
                    )
                ) {
                    moveTo(228f, 242f)
                    lineTo(268f, 214f)
                    lineTo(380f, 368f)
                    curveTo(386f, 376f, 381f, 390f, 370f, 390f)
                    lineTo(316f, 390f)
                    curveTo(309f, 390f, 303f, 386f, 299f, 380f)
                    lineTo(218f, 266f)
                    curveTo(213f, 259f, 219f, 248f, 228f, 242f)
                    close()
                }
                path(
                    fill = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0x6BFFFFFF),
                            0.65f to Color(0x24F0ABFC),
                            1f to Color(0x00FFFFFF)
                        ),
                        start = Offset(220f, 240f),
                        end = Offset(378f, 386f)
                    )
                ) {
                    moveTo(250f, 226f)
                    lineTo(268f, 214f)
                    lineTo(380f, 368f)
                    curveTo(383f, 372f, 383f, 377f, 381f, 381f)
                    lineTo(352f, 381f)
                    close()
                }

                // 右上高速分片翼 /
                path(
                    fill = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0xFF72FFE3),
                            0.48f to Color(0xFF00D2FF),
                            1f to Color(0xFF1E6BFF)
                        ),
                        start = Offset(376f, 104f),
                        end = Offset(196f, 266f)
                    )
                ) {
                    moveTo(314f, 98f)
                    lineTo(368f, 98f)
                    curveTo(379f, 98f, 384f, 111f, 376f, 119f)
                    lineTo(238f, 262f)
                    curveTo(228f, 272f, 210f, 272f, 202f, 260f)
                    curveTo(197f, 253f, 198f, 242f, 205f, 234f)
                    lineTo(301f, 106f)
                    curveTo(304f, 101f, 309f, 98f, 314f, 98f)
                    close()
                }
                path(
                    fill = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0x94FFFFFF),
                            0.6f to Color(0x1FFFFFFF),
                            1f to Color(0x00FFFFFF)
                        ),
                        start = Offset(376f, 104f),
                        end = Offset(210f, 248f)
                    )
                ) {
                    moveTo(314f, 98f)
                    lineTo(368f, 98f)
                    curveTo(374f, 98f, 378f, 102f, 379f, 107f)
                    lineTo(210f, 258f)
                    curveTo(204f, 252f, 203f, 242f, 209f, 235f)
                    lineTo(301f, 106f)
                    curveTo(304f, 101f, 309f, 98f, 314f, 98f)
                    close()
                }

                // 高速汇聚能量菱核
                path(
                    fill = Brush.radialGradient(
                        colorStops = arrayOf(
                            0f to Color(0x9EFFFFFF),
                            0.32f to Color(0x5C64FFDA),
                            1f to Color(0x0000C8FF)
                        ),
                        center = Offset(212f, 248f),
                        radius = 28f
                    )
                ) {
                    circle(212f, 248f, 28f)
                }
                path(
                    fill = SolidColor(Color(0xEBFFFFFF))
                ) {
                    moveTo(212f, 234f)
                    lineTo(222f, 248f)
                    lineTo(212f, 262f)
                    lineTo(202f, 248f)
                    close()
                }

                // 底部高速下载进度托盘光槽
                path(
                    fill = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color(0x1F00F5D4),
                            0.3f to Color(0xF200D2FF),
                            0.7f to Color(0xF28B5CF6),
                            1f to Color(0x1FE040FB)
                        ),
                        start = Offset(126f, 422f),
                        end = Offset(386f, 422f)
                    )
                ) {
                    roundedRect(128f, 418f, 384f, 427f, 4.5f)
                }
                path(
                    fill = SolidColor(Color(0xB8FFFFFF))
                ) {
                    roundedRect(188f, 419.5f, 300f, 425.5f, 3f)
                }
            }

            // 曜石高光内描边
            path(
                stroke = Brush.linearGradient(
                    colorStops = arrayOf(
                        0f to Color(0x6B5CFCE5),
                        0.35f to Color(0x2E3B82F6),
                        0.75f to Color(0x388B5CF6),
                        1f to Color(0x57E879F9)
                    ),
                    start = Offset(16f, 16f),
                    end = Offset(496f, 496f)
                ),
                strokeLineWidth = 2.5f
            ) {
                roundedRect(17.25f, 17.25f, 494.75f, 494.75f, 110.75f)
            }
        }.build()

        return _AppIcon!!
    }

@Suppress("ObjectPropertyName")
private var _AppIcon: ImageVector? = null
