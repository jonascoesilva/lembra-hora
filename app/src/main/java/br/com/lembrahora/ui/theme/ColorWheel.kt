package br.com.lembrahora.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import br.com.lembrahora.R
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private val wheelWidth = 248.dp
private val markerRadius = 7.dp
private val markerInset = 8.dp

internal fun hueSpectrum(brightness: Float = 1f): List<Color> =
    (0..6).map { Color.hsv((it % 6) * 60f, 1f, brightness) }

@Composable
internal fun ColorWheel(hue: Float, saturation: Float, brightness: Float, onChange: (Float, Float) -> Unit) {
    val inset = with(LocalDensity.current) { markerInset.toPx() }
    val label = stringResource(R.string.hsv_wheel)
    val description = stringResource(R.string.hsv_wheel_value,
        hue.roundToInt() % 360, (saturation * 100).roundToInt())
    val previousHue = stringResource(R.string.hsv_previous_hue)
    val nextHue = stringResource(R.string.hsv_next_hue)
    val lowerSaturation = stringResource(R.string.hsv_lower_saturation)
    val higherSaturation = stringResource(R.string.hsv_higher_saturation)

    Canvas(
        Modifier.widthIn(max = wheelWidth).fillMaxWidth().aspectRatio(1f)
            .semantics {
                contentDescription = label
                stateDescription = description
                customActions = listOf(
                    CustomAccessibilityAction(previousHue) { onChange((hue + 330f) % 360f, saturation); true },
                    CustomAccessibilityAction(nextHue) { onChange((hue + 30f) % 360f, saturation); true },
                    CustomAccessibilityAction(lowerSaturation) { onChange(hue, (saturation - 0.1f).coerceAtLeast(0f)); true },
                    CustomAccessibilityAction(higherSaturation) { onChange(hue, (saturation + 0.1f).coerceAtMost(1f)); true }
                )
            }
            .colorGesture(
                accepts = { position, size -> (position - size.midpoint).getDistance() <= size.radius },
                onPosition = { position, size ->
                    val distance = position - size.midpoint
                    val (angle, amount) = wheelSelection(distance, (size.radius - inset).coerceAtLeast(1f), hue)
                    onChange(angle, amount)
                }
            )
    ) {
        val radius = size.minDimension / 2f
        val selectionRadius = (radius - markerInset.toPx()).coerceAtLeast(1f)
        drawCircle(Brush.sweepGradient(hueSpectrum(brightness), center), radius)

        // The inner disk reaches full saturation at the last position where the marker fits.
        // Its outer edge keeps that saturation through the remainder of the visible disk.
        val neutral = Color.hsv(0f, 0f, brightness)
        drawCircle(
            Brush.radialGradient(listOf(neutral, neutral.copy(alpha = 0f)), center, selectionRadius),
            radius
        )

        val position = center + wheelMarkerOffset(hue, saturation, selectionRadius)
        drawColorMarker(position, Color.hsv(hue, saturation, brightness))
    }
}

@Composable
internal fun ColorBrightness(hue: Float, saturation: Float, brightness: Float, onChange: (Float) -> Unit) {
    val inset = with(LocalDensity.current) { markerInset.toPx() }
    val label = stringResource(R.string.brightness)
    val description = stringResource(R.string.hsv_brightness_value, (brightness * 100).roundToInt())
    val maximumColor = Color.hsv(hue, saturation, 1f)
    Canvas(
        Modifier.widthIn(max = wheelWidth).fillMaxWidth().height(48.dp)
            .semantics {
                contentDescription = label
                stateDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(brightness, 0f..1f)
                setProgress {
                    onChange(it.coerceIn(0f, 1f))
                    true
                }
            }
            .onKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
                val next = when (it.key) {
                    Key.DirectionLeft -> brightness - 0.05f
                    Key.DirectionRight -> brightness + 0.05f
                    else -> return@onKeyEvent false
                }
                onChange(next.coerceIn(0f, 1f))
                true
            }
            .focusable()
            .colorGesture { position, size ->
                onChange(((position.x - inset) / (size.width - inset * 2f).coerceAtLeast(1f)).coerceIn(0f, 1f))
            }
    ) {
        val start = markerInset.toPx()
        val end = (size.width - start).coerceAtLeast(start + 1f)
        val trackHeight = 12.dp.toPx()
        drawRoundRect(
            brush = Brush.horizontalGradient(listOf(Color.Black, maximumColor), start, end),
            topLeft = Offset(start, center.y - trackHeight / 2f),
            size = Size(end - start, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f)
        )
        drawColorMarker(Offset(start + (end - start) * brightness, center.y), Color.hsv(hue, saturation, brightness))
    }
}

internal fun wheelSelection(distance: Offset, radius: Float, previousHue: Float): Pair<Float, Float> {
    val length = distance.getDistance()
    val hue = if (length == 0f) previousHue else
        ((Math.toDegrees(atan2(distance.y, distance.x).toDouble()) + 360.0) % 360.0).toFloat()
    return hue to (length / radius).coerceIn(0f, 1f)
}

internal fun wheelMarkerOffset(hue: Float, saturation: Float, radius: Float): Offset {
    val angle = Math.toRadians(hue.toDouble())
    return Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (saturation * radius)
}

private fun DrawScope.drawColorMarker(position: Offset, color: Color) {
    val radius = markerRadius.toPx()
    drawCircle(color, radius, position)
    drawCircle(Color.Black, radius, position, style = Stroke(1.5.dp.toPx()))
    drawCircle(Color.White, radius - 1.5.dp.toPx(), position, style = Stroke(1.5.dp.toPx()))
}

private val IntSize.radius get() = min(width, height) / 2f
private val IntSize.midpoint get() = Offset(width / 2f, height / 2f)

@Composable
private fun Modifier.colorGesture(
    accepts: (Offset, IntSize) -> Boolean = { _, _ -> true },
    onPosition: (Offset, IntSize) -> Unit
): Modifier {
    val canStart by rememberUpdatedState(accepts)
    val select by rememberUpdatedState(onPosition)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (!canStart(down.position, size)) return@awaitEachGesture
            down.consume()
            select(down.position, size)
            do {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                change.consume()
                select(change.position, size)
            } while (true)
        }
    }
}
