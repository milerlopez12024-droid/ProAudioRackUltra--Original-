package com.proaudiorack.dsp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.runtime.withFrameNanos
import com.proaudiorack.dsp.engine.DspTelemetry
import com.proaudiorack.dsp.engine.RackConstants
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Reloj de fotogramas compartido. Solo se LEE dentro de bloques de dibujo (Canvas), así que
 * cambiarlo invalida el dibujo pero nunca provoca recomposición.
 * En modo ahorro baja a ~4 FPS; si no, sigue la frecuencia de la pantalla (90/120 Hz).
 */
@Composable
fun rememberFrameTick(saving: Boolean): State<Long> {
    val tick = remember { mutableLongStateOf(0L) }
    val sv by rememberUpdatedState(saving)
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { tick.longValue = it }
            if (sv) delay(250)
        }
    }
    return tick
}

private fun levelToNorm(v: Float): Float {
    val db = 20f * log10(v + 1e-6f)
    return ((db + 60f) / 60f).coerceIn(0f, 1f)
}

// ─────────────────────────────────────────────────────────────────────────────
// Visualizadores
// ─────────────────────────────────────────────────────────────────────────────

private fun DrawScope.drawRta(t: DspTelemetry, peaks: FloatArray, p: SkinPalette) {
    val w = size.width
    val h = size.height
    // cuadrícula
    for (i in 1..3) {
        val y = h * i / 4f
        drawLine(p.grid, Offset(0f, y), Offset(w, y), 1f)
    }
    val n = RackConstants.RTA_BANDS
    val slot = w / n
    val bw = slot * 0.72f
    // aura de sub-graves (20–80 Hz = bandas 0..6)
    var sub = 0f
    for (i in 0..6) sub += t.rtaBands[i]
    sub /= 7f
    val auraW = slot * 7f
    for (k in 0 until 4) {
        val grow = k * slot * 0.5f
        drawRect(
            p.accent.copy(alpha = (sub * 0.16f) * (1f - k * 0.2f)),
            Offset(0f, 0f),
            Size(auraW + grow, h)
        )
    }
    for (i in 0 until n) {
        val v = t.rtaBands[i]
        if (v > peaks[i]) peaks[i] = v else peaks[i] = (peaks[i] - 0.004f).coerceAtLeast(0f)
        val x = i * slot + (slot - bw) / 2f
        val bh = v * h
        val col = if (v > 0.9f) Color(0xFFFF3B30) else if (v > 0.7f) p.accent2 else p.accent
        drawRect(col, Offset(x, h - bh), Size(bw, bh))
        // pico blanco
        val py = h - peaks[i] * h
        drawRect(Color.White, Offset(x, py.coerceAtMost(h - 2f)), Size(bw, 2f))
    }
}

private fun DrawScope.drawScope(t: DspTelemetry, pathL: Path, pathR: Path, p: SkinPalette) {
    val w = size.width
    val h = size.height
    val half = h / 2f
    val n = RackConstants.WAVE_POINTS
    drawLine(p.grid, Offset(0f, half / 2f), Offset(w, half / 2f), 1f)
    drawLine(p.grid, Offset(0f, half + half / 2f), Offset(w, half + half / 2f), 1f)
    drawLine(p.grid, Offset(0f, half), Offset(w, half), 1f)
    var clipL = false
    var clipR = false
    pathL.rewind()
    pathR.rewind()
    for (i in 0 until n) {
        val x = w * i / (n - 1).toFloat()
        val l = t.waveformL[i].coerceIn(-1f, 1f)
        val r = t.waveformR[i].coerceIn(-1f, 1f)
        if (abs(l) >= 0.98f) clipL = true
        if (abs(r) >= 0.98f) clipR = true
        val yl = half / 2f - l * (half / 2f)
        val yr = half + half / 2f - r * (half / 2f)
        if (i == 0) {
            pathL.moveTo(x, yl)
            pathR.moveTo(x, yr)
        } else {
            pathL.lineTo(x, yl)
            pathR.lineTo(x, yr)
        }
    }
    // líneas rojas de saturación
    val red = Color(0xFFFF1744)
    val aL = if (clipL) 1f else 0.3f
    val aR = if (clipR) 1f else 0.3f
    drawLine(red.copy(alpha = aL), Offset(0f, 1f), Offset(w, 1f), 2f)
    drawLine(red.copy(alpha = aL), Offset(0f, half - 1f), Offset(w, half - 1f), 2f)
    drawLine(red.copy(alpha = aR), Offset(0f, half + 1f), Offset(w, half + 1f), 2f)
    drawLine(red.copy(alpha = aR), Offset(0f, h - 1f), Offset(w, h - 1f), 2f)
    drawPath(pathL, p.accent, style = Stroke(width = 2f))
    drawPath(pathR, p.accent2, style = Stroke(width = 2f))
}

private fun DrawScope.drawGonio(t: DspTelemetry, path: Path, p: SkinPalette) {
    val w = size.width
    val h = size.height
    val barH = 8f
    val areaH = h - barH - 6f
    val cx = w / 2f
    val cy = areaH / 2f
    val rad = minOf(w, areaH) / 2f - 4f
    // ejes: M (vertical) y S (horizontal) + diagonales L/R a 45°
    drawLine(p.grid, Offset(cx, cy - rad), Offset(cx, cy + rad), 1f)
    drawLine(p.grid, Offset(cx - rad, cy), Offset(cx + rad, cy), 1f)
    drawLine(p.grid.copy(alpha = 0.6f), Offset(cx - rad * 0.7f, cy + rad * 0.7f), Offset(cx + rad * 0.7f, cy - rad * 0.7f), 1f)
    drawLine(p.grid.copy(alpha = 0.6f), Offset(cx - rad * 0.7f, cy - rad * 0.7f), Offset(cx + rad * 0.7f, cy + rad * 0.7f), 1f)
    drawCircle(p.grid, rad, Offset(cx, cy), style = Stroke(1f))
    path.rewind()
    val n = RackConstants.WAVE_POINTS
    val k = 0.70710678f
    for (i in 0 until n) {
        val l = t.waveformL[i]
        val r = t.waveformR[i]
        val s = (l - r) * k
        val m = (l + r) * k
        val x = cx + s * rad
        val y = cy - m * rad
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, p.accent, style = Stroke(width = 1.6f))
    // barra de correlación -1..+1
    val by = h - barH
    drawRect(p.grid, Offset(0f, by), Size(w, barH))
    val corr = t.correlation.coerceIn(-1f, 1f)
    val mid = w / 2f
    val end = mid + corr * mid
    val col = if (corr < 0f) Color(0xFFFF1744) else Color(0xFF00E676)
    if (end >= mid) drawRect(col, Offset(mid, by), Size(end - mid, barH)) else drawRect(col, Offset(end, by), Size(mid - end, barH))
    drawLine(p.text, Offset(mid, by - 2f), Offset(mid, by + barH + 2f), 2f)
}

/**
 * Suite de 3 visualizadores: RTA de 31 bandas, osciloscopio L/R y goniómetro Lissajous.
 * Lee la telemetría con una lambda diferida, solo en la fase de dibujo.
 */
@Composable
fun TelemetryVisualSuite(
    telemetry: () -> DspTelemetry,
    tick: State<Long>,
    modifier: Modifier = Modifier
) {
    val p = LocalSkin.current
    val tel by rememberUpdatedState(telemetry)
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val peaks = remember { FloatArray(RackConstants.RTA_BANDS) }
    val pathL = remember { Path() }
    val pathR = remember { Path() }
    val gonioPath = remember { Path() }
    val names = remember { arrayOf("RTA 31", "OSCILOSCOPIO L/R", "GONIÓMETRO") }

    Column(modifier = modifier) {
        Row(modifier = Modifier.fillMaxWidth()) {
            for (i in 0 until 3) {
                val sel = mode == i
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 2.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (sel) p.accent else p.panel)
                        .border(1.dp, p.panelEdge, RoundedCornerShape(4.dp))
                        .clickable { mode = i }
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LabelText(names[i], if (sel) p.display else p.text, fontSize = 8.sp)
                }
            }
        }
        Box(
            modifier = Modifier
                .padding(top = 4.dp)
                .fillMaxWidth()
                .height(128.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(p.display)
                .border(1.dp, p.panelEdge, RoundedCornerShape(6.dp))
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(128.dp)) {
                tick.value // lectura SOLO en dibujo: invalida el lienzo, no recompone
                val t = tel()
                when (mode) {
                    0 -> drawRta(t, peaks, p)
                    1 -> drawScope(t, pathL, pathR, p)
                    else -> drawGonio(t, gonioPath, p)
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Rieles VU
// ─────────────────────────────────────────────────────────────────────────────

/** Riel VU estéreo vertical y compacto. [input] elige entrada o salida. */
@Composable
fun VuRail(
    telemetry: () -> DspTelemetry,
    tick: State<Long>,
    input: Boolean,
    modifier: Modifier = Modifier
) {
    val p = LocalSkin.current
    val tel by rememberUpdatedState(telemetry)
    val hold = remember { FloatArray(2) }
    Canvas(modifier = modifier.width(12.dp)) {
        tick.value
        val t = tel()
        val w = size.width
        val h = size.height
        val segs = 24
        val gap = 1.5f
        val segH = (h - gap * (segs - 1)) / segs
        val colW = (w - 2f) / 2f
        for (ch in 0 until 2) {
            val raw = if (input) (if (ch == 0) t.peakInL else t.peakInR) else (if (ch == 0) t.peakOutL else t.peakOutR)
            val lvl = levelToNorm(raw)
            if (lvl > hold[ch]) hold[ch] = lvl else hold[ch] = (hold[ch] - 0.006f).coerceAtLeast(0f)
            val x = ch * (colW + 2f)
            val lit = (lvl * segs).toInt()
            val holdSeg = (hold[ch] * segs).toInt().coerceAtMost(segs - 1)
            for (s in 0 until segs) {
                val y = h - (s + 1) * segH - s * gap
                val frac = s / segs.toFloat()
                val base = if (frac > 0.88f) Color(0xFFFF1744) else if (frac > 0.7f) Color(0xFFFFC400) else p.led
                val on = s < lit || s == holdSeg
                drawRect(if (on) base else base.copy(alpha = 0.13f), Offset(x, y), Size(colW, segH))
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Voltímetro y LED de CLIP
// ─────────────────────────────────────────────────────────────────────────────

/** Voltímetro de batería de coche (14.4 V → 13.2 V) con aguja dibujada y valor tabular. */
@Composable
fun CarVoltmeter(
    telemetry: () -> DspTelemetry,
    tick: State<Long>,
    modifier: Modifier = Modifier
) {
    val p = LocalSkin.current
    val tel by rememberUpdatedState(telemetry)
    // Solo recompone cuando cambia la décima de voltio
    val tenths by remember { derivedStateOf { tick.value; (tel().voltage * 10f).roundToInt() } }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Canvas(modifier = Modifier.size(width = 34.dp, height = 10.dp)) {
            tick.value
            val v = tel().voltage.coerceIn(13.2f, 14.4f)
            val frac = (v - 13.2f) / 1.2f
            drawRect(p.grid, Offset.Zero, size)
            drawRect(p.led.copy(alpha = 0.55f), Offset.Zero, Size(size.width * frac, size.height))
            val nx = size.width * frac
            drawLine(p.text, Offset(nx, 0f), Offset(nx, size.height), 2f)
        }
        NumText(
            text = String.format(Locale.US, "%.1fV", tenths / 10f),
            color = p.text,
            modifier = Modifier.width(36.dp),
            fontSize = 9.sp
        )
    }
}

/** LED de CLIP con memoria de 2 segundos; un toque lo apaga. */
@Composable
fun ClipLed(
    telemetry: () -> DspTelemetry,
    modifier: Modifier = Modifier
) {
    val tel by rememberUpdatedState(telemetry)
    val last = remember { longArrayOf(Long.MIN_VALUE / 2) }
    var lit by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameNanos { now ->
                if (tel().clipping) last[0] = now
                val on = now - last[0] < 2_000_000_000L
                if (on != lit) lit = on
            }
        }
    }
    Row(
        modifier = modifier.clickable {
            last[0] = Long.MIN_VALUE / 2
            lit = false
        },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(if (lit) Color(0xFFFF1744) else Color(0xFF3A0A10))
        )
        LabelText("CLIP", if (lit) Color(0xFFFF1744) else LocalSkin.current.textDim, Modifier.padding(start = 3.dp), 8.sp)
    }
}
