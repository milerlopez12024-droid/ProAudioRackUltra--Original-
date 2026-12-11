package com.proaudiorack.dsp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val DRAG_PX_FULL_RANGE = 240f
private const val FINE_SLIDE_PX = 28f
private const val FINE_FACTOR = 0.25f
private const val START_ANGLE = 135f
private const val SWEEP_ANGLE = 270f

/**
 * Perilla profesional.
 * - Arrastre vertical: cambia el valor.
 * - Deslizar ≥28 px en horizontal durante el arrastre, o modo FINE global: precisión x0.25.
 * - Doble toque: vuelve a [defaultValue].
 * - Háptico en cada paso y en el centro (detent).
 * - HUD flotante con el valor mientras se arrastra.
 * - Si [locked] es true no responde.
 */
@Composable
fun ProAudioKnob(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    defaultValue: Float = valueRange.start,
    unit: String = "",
    decimals: Int = 1,
    steps: Int = 0,
    centerDetent: Boolean = false,
    locked: Boolean = false,
    fineMode: Boolean = false,
    size: Dp = 52.dp
) {
    val p = LocalSkin.current
    val haptic = LocalHapticFeedback.current
    val curValue by rememberUpdatedState(value)
    val curChange by rememberUpdatedState(onValueChange)
    val curLocked by rememberUpdatedState(locked)
    val curFine by rememberUpdatedState(fineMode)
    val curRange by rememberUpdatedState(valueRange)
    val curDefault by rememberUpdatedState(defaultValue)
    val curSteps by rememberUpdatedState(steps)
    val curDetent by rememberUpdatedState(centerDetent)
    var dragging by remember { mutableStateOf(false) }
    var fineActive by remember { mutableStateOf(false) }

    val span = valueRange.endInclusive - valueRange.start
    val norm = if (span == 0f) 0f else ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val fmt = "%." + decimals + "f"
    val shown = String.format(Locale.US, fmt, value) + unit

    Column(
        modifier = modifier.width(size + 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LabelText(label, p.textDim, Modifier.width(size + 8.dp), 8.sp)
        Box(
            modifier = Modifier
                .size(size)
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        if (!curLocked) {
                            curChange(curDefault)
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    })
                }
                .pointerInput(Unit) {
                    var accN = 0f
                    var accX = 0f
                    var lastStep = -1
                    var wasCenter = false
                    detectDragGestures(
                        onDragStart = {
                            val r = curRange
                            val sp = r.endInclusive - r.start
                            accN = if (sp == 0f) 0f else ((curValue - r.start) / sp).coerceIn(0f, 1f)
                            accX = 0f
                            fineActive = false
                            lastStep = if (curSteps > 0) (accN * curSteps).roundToInt() else -1
                            wasCenter = false
                            if (!curLocked) dragging = true
                        },
                        onDragEnd = { dragging = false; fineActive = false },
                        onDragCancel = { dragging = false; fineActive = false }
                    ) { change, dragAmount ->
                        if (curLocked) return@detectDragGestures
                        change.consume()
                        accX += dragAmount.x
                        if (abs(accX) >= FINE_SLIDE_PX) fineActive = true
                        val mult = if (curFine || fineActive) FINE_FACTOR else 1f
                        accN = (accN - dragAmount.y / DRAG_PX_FULL_RANGE * mult).coerceIn(0f, 1f)
                        var n = accN
                        if (curSteps > 0) {
                            val st = (n * curSteps).roundToInt()
                            n = st.toFloat() / curSteps
                            if (st != lastStep) {
                                lastStep = st
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                        if (curDetent) {
                            val inCenter = abs(n - 0.5f) < 0.012f
                            if (inCenter) n = 0.5f
                            if (inCenter && !wasCenter) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            wasCenter = inCenter
                        }
                        val r = curRange
                        curChange(r.start + n * (r.endInclusive - r.start))
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(size)) {
                val s = this.size.minDimension
                val center = Offset(s / 2f, s / 2f)
                val ringR = s * 0.46f
                val stroke = s * 0.07f
                // pista
                drawArc(
                    color = p.grid,
                    startAngle = START_ANGLE,
                    sweepAngle = SWEEP_ANGLE,
                    useCenter = false,
                    topLeft = Offset(center.x - ringR, center.y - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                // valor
                drawArc(
                    color = if (locked) p.textDim else p.accent,
                    startAngle = START_ANGLE,
                    sweepAngle = SWEEP_ANGLE * norm,
                    useCenter = false,
                    topLeft = Offset(center.x - ringR, center.y - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                // cuerpo
                val bodyR = s * 0.34f
                drawCircle(Color.Black.copy(alpha = 0.45f), bodyR + 2f, Offset(center.x, center.y + 2f))
                drawCircle(Brush.radialGradient(listOf(p.knobCap, p.knobBody), center, bodyR), bodyR, center)
                drawCircle(p.panelEdge.copy(alpha = 0.8f), bodyR, center, style = Stroke(1.2f))
                // indicador
                val ang = Math.toRadians((START_ANGLE + SWEEP_ANGLE * norm).toDouble())
                val c = cos(ang).toFloat()
                val sn = sin(ang).toFloat()
                drawLine(
                    color = if (fineActive || fineMode) p.accent2 else p.accent,
                    start = Offset(center.x + c * bodyR * 0.35f, center.y + sn * bodyR * 0.35f),
                    end = Offset(center.x + c * bodyR * 0.92f, center.y + sn * bodyR * 0.92f),
                    strokeWidth = s * 0.06f,
                    cap = StrokeCap.Round
                )
            }
            if (dragging) {
                Popup(alignment = Alignment.TopCenter, offset = IntOffset(0, -96)) {
                    Box(
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.88f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        NumText(
                            text = shown + if (fineActive || fineMode) "  x0.25" else "",
                            color = p.accent,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
        NumText(shown, if (locked) p.textDim else p.text, Modifier.width(size + 8.dp), 9.sp)
    }
}
