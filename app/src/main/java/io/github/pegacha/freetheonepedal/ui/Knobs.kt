package io.github.pegacha.freetheonepedal.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.pegacha.freetheonepedal.nam.NamSetting

/** The accent for marks on the caps of knobs and faders, which are dark in every theme. */
@Composable
private fun accentOnDark(): Color = MaterialTheme.colorScheme.primary.let { if (it.luminance() < 0.3f) lerp(it, Color.White, 0.6f) else it }

/** All the way down points to seven o'clock, all the way up to five. */
private const val SWEEP = 290f

/** How far a finger goes from 0 to 10. */
private val TRAVEL = 240.dp

/**
 * Lets a finger turn it up and down, up or to the right being more; two taps put it back to where it came
 * from the factory. [onTurning] tells whether it is being held.
 */
@Composable
private fun Modifier.turnable(setting: NamSetting, value: Float, onTurning: (Boolean) -> Unit, onChange: (Float) -> Unit): Modifier {
    val now by rememberUpdatedState(value)
    val change by rememberUpdatedState(onChange)
    fun turnTo(position: Float) {
        val next = setting.at(position)
        if (setting.range.differs(next, now)) change(next)
    }
    return this
        .semantics {
            contentDescription = setting.range.label
            progressBarRangeInfo = ProgressBarRangeInfo(setting.position(value), 0f..1f)
            setProgress { turnTo(it); true }
        }
        .pointerInput(setting.id) {
            var position = 0f
            detectDragGestures(
                onDragStart = {
                    position = setting.position(now)
                    onTurning(true)
                },
                onDragEnd = { onTurning(false) },
                onDragCancel = { onTurning(false) },
            ) { touch, moved ->
                touch.consume()
                position = (position + (moved.x - moved.y) / TRAVEL.toPx()).coerceIn(0f, 1f)
                turnTo(position)
            }
        }
        .pointerInput(setting.id) { detectTapGestures(onDoubleTap = { change(setting.default) }) }
}

/** From 0 to 10, like on an amp. While it is turned, it tells what that is. */
@Composable
fun Knob(setting: NamSetting, value: Float, size: Dp, modifier: Modifier = Modifier, onChange: (Float) -> Unit) {
    var turning by remember { mutableStateOf(false) }
    val position = setting.position(value)
    val accent = MaterialTheme.colorScheme.primary
    val mark = accentOnDark()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(setting.range.label.uppercase(), style = MaterialTheme.typography.titleSmall, maxLines = 1)
        Canvas(Modifier.size(size).turnable(setting, value, { turning = it }, onChange)) {
            val line = this.size.width * 0.055f
            val start = 270f - SWEEP / 2
            val ring = Size(this.size.width - line, this.size.height - line)
            drawArc(Color.Gray.copy(alpha = 0.25f), start, SWEEP, false, Offset(line / 2, line / 2), ring, style = Stroke(line, cap = StrokeCap.Round))
            // Turned so that the colours start where the ring does.
            rotate(start - 10f) {
                val colors = Brush.sweepGradient(0f to lerp(accent, Color.Black, 0.4f), 0.35f to accent, 1f to accent)
                if (position > 0.003f) drawArc(colors, 10f, SWEEP * position, false, Offset(line / 2, line / 2), ring, style = Stroke(line, cap = StrokeCap.Round))
            }
            val radius = this.size.width / 2 - line * 1.7f
            drawCircle(Color.Black.copy(alpha = 0.35f), radius, center + Offset(line * 0.6f, line * 0.8f))
            drawCircle(Brush.verticalGradient(listOf(Color(0xFF4A4A4A), Color(0xFF2E2E2E)), center.y - radius, center.y + radius), radius)
            rotate(SWEEP * (position - 0.5f)) {
                drawLine(mark, center - Offset(0f, radius * 0.82f), center - Offset(0f, radius * 0.38f), line * 1.1f)
            }
        }
        Text(
            if (turning) setting.range.format(value) else "%.1f".format(position * 10),
            style = MaterialTheme.typography.bodyMedium,
            color = if (turning) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** A row of knobs, in as many equal places as [places]. */
@Composable
fun KnobRow(knobs: List<Pair<NamSetting, Float>>, size: Dp, places: Int = knobs.size, onChange: (NamSetting, Float) -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        for ((setting, value) in knobs) Knob(setting, value, size, Modifier.weight(1f)) { onChange(setting, it) }
        repeat(places - knobs.size) { Column(Modifier.weight(1f)) {} }
    }
}

/** The faders of a graphic equalizer pedal. */
@Composable
fun Faders(faders: List<Pair<NamSetting, Float>>, onChange: (NamSetting, Float) -> Unit) {
    var turned by remember { mutableStateOf<Int?>(null) }
    val accent = MaterialTheme.colorScheme.primary
    val mark = accentOnDark()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            faders.firstOrNull { it.first.id == turned }?.let { (setting, value) -> "${setting.range.label}: ${setting.range.format(value)}" }.orEmpty(),
            Modifier.fillMaxWidth(),
            color = accent,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(Modifier.fillMaxWidth()) {
            for ((setting, value) in faders) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Canvas(Modifier.fillMaxWidth().height(170.dp).turnable(setting, value, { turned = if (it) setting.id else null }) { onChange(setting, it) }) {
                        val cap = Size(minOf(size.width * 0.72f, 26.dp.toPx()), 14.dp.toPx())
                        val room = size.height - cap.height
                        val y = cap.height / 2 + room * (1 - setting.position(value))
                        val zero = cap.height / 2 + room * (1 - setting.position(setting.default))
                        val slot = 4.dp.toPx()
                        drawLine(Color.Gray.copy(alpha = 0.3f), Offset(0f, zero), Offset(size.width, zero), 1.dp.toPx())
                        drawLine(Color.Gray.copy(alpha = 0.35f), Offset(center.x, cap.height / 2), Offset(center.x, size.height - cap.height / 2), slot, StrokeCap.Round)
                        drawLine(accent, Offset(center.x, zero), Offset(center.x, y), slot)
                        val corner = CornerRadius(3.dp.toPx())
                        drawRoundRect(Color(0xFF454545), Offset(center.x - cap.width / 2, y - cap.height / 2), cap, corner)
                        drawLine(mark, Offset(center.x - cap.width / 2, y), Offset(center.x + cap.width / 2, y), 2.dp.toPx())
                    }
                    Text(
                        setting.range.label.removeSuffix(" Hz").replace(" kHz", "k"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
