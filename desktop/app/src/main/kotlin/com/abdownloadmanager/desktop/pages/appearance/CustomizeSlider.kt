package com.abdownloadmanager.desktop.pages.appearance

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.div
import com.abdownloadmanager.shared.util.ui.myColors
import kotlin.math.roundToInt

/**
 * 轻量高性能滑块控件（支持点击跳转与平滑水平拖拽，适用于 RGB 调色及透明度/模糊度调节）
 */
@Composable
fun CustomizeSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    trackBrush: Brush? = null,
    activeColor: Color = myColors.primary,
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-5f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val thumbSize = 14.dp
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = modifier.height(22.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val totalWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val thumbSizePx = with(density) { thumbSize.toPx() }
        val usableWidthPx = (totalWidthPx - thumbSizePx).coerceAtLeast(1f)

        fun updateFromX(xPx: Float) {
            val f = ((xPx - thumbSizePx / 2f) / usableWidthPx).coerceIn(0f, 1f)
            onValueChange((valueRange.start + f * span).coerceIn(valueRange.start, valueRange.endInclusive))
        }

        val gestureModifier = if (enabled) {
            Modifier
                .pointerInput(valueRange, totalWidthPx) {
                    detectTapGestures { offset ->
                        updateFromX(offset.x)
                    }
                }
                .pointerInput(valueRange, totalWidthPx) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        updateFromX(change.position.x)
                    }
                }
        } else {
            Modifier
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(gestureModifier),
            contentAlignment = Alignment.CenterStart,
        ) {
            val trackShape = RoundedCornerShape(999.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(trackShape)
                    .background(trackBrush ?: SolidColor(myColors.onSurface / 0.14f))
                    .border(1.dp, myColors.onBackground / 0.10f, trackShape),
            ) {
                if (trackBrush == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction)
                            .background(activeColor),
                    )
                }
            }

            val thumbOffsetX = (fraction * usableWidthPx).roundToInt()
            Box(
                modifier = Modifier
                    .offset { IntOffset(thumbOffsetX, 0) }
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(2.dp, activeColor, CircleShape),
            )
        }
    }
}
