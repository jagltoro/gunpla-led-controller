package com.example.ledcontrol

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** HSV color wheel: hue around the circle, saturation from center to rim. */
@Composable
fun ColorWheel(color: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val hsv = remember(color) {
        val h = FloatArray(3)
        runCatching { AndroidColor.colorToHSV(AndroidColor.parseColor(color), h) }
            .onFailure { h[0] = 240f; h[1] = 1f; h[2] = 1f }
        h
    }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    fun pick(pos: Offset) {
        val w = boxSize.width.toFloat()
        val h = boxSize.height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val dx = pos.x - cx
        val dy = pos.y - cy
        val radius = (minOf(w, h) / 2f) * 0.90f
        if (radius <= 0f) return
        val hue = ((Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 360.0) % 360.0).toFloat()
        val sat = (sqrt(dx * dx + dy * dy) / radius).coerceIn(0f, 1f)
        val rgb = Color.hsv(hue, sat, 1f).toArgb() and 0xFFFFFF
        onChange("#%06X".format(rgb))
    }

    Canvas(
        modifier
            .onSizeChanged { boxSize = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    pick(down.position)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        pick(change.position)
                        change.consume()
                    }
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val center = Offset(w / 2f, h / 2f)
        val radius = (minOf(w, h) / 2f) * 0.90f
        drawCircle(
            brush = Brush.sweepGradient(
                listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red),
                center = center
            ),
            radius = radius, center = center
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(Color.White, Color.Transparent), center = center, radius = radius),
            radius = radius, center = center
        )
        val ang = Math.toRadians(hsv[0].toDouble())
        val rr = hsv[1].coerceIn(0f, 1f) * radius
        val px = center.x + (cos(ang) * rr).toFloat()
        val py = center.y + (sin(ang) * rr).toFloat()
        drawCircle(Color.Black.copy(alpha = 0.55f), radius = 11.dp.toPx(), center = Offset(px, py), style = Stroke(3.dp.toPx()))
        drawCircle(Color.White, radius = 11.dp.toPx(), center = Offset(px, py), style = Stroke(2.dp.toPx()))
    }
}
