package com.proaudiorack.dsp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.proaudiorack.dsp.engine.DspTelemetry
import com.proaudiorack.dsp.engine.RackConstants
import com.proaudiorack.dsp.engine.RackDspParams
import java.util.Locale

/** Panel de rack con título, tornillos en las esquinas y acabado del skin activo. */
@Composable
fun RackPanel(
    title: String,
    modifier: Modifier = Modifier,
    titleColor: Color = LocalSkin.current.accent,
    content: @Composable ColumnScope.() -> Unit
) {
    val p = LocalSkin.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(p.panel.dimmed(LocalDim.current), RoundedCornerShape(6.dp))
            .border(1.dp, p.panelEdge.dimmed(LocalDim.current), RoundedCornerShape(6.dp))
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val r = 3.2f
            drawScrew(Offset(8f, 8f), r, p)
            drawScrew(Offset(size.width - 8f, 8f), r, p)
            drawScrew(Offset(8f, size.height - 8f), r, p)
            drawScrew(Offset(size.width - 8f, size.height - 8f), r, p)
        }
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) {
            LabelText(title, titleColor, Modifier.fillMaxWidth(), 10.sp)
            Column(modifier = Modifier.padding(top = 4.dp), content = content)
        }
    }
}

/** Interruptor tipo pastilla con LED. */
@Composable
fun ToggleChip(
    label: String,
    on: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onColor: Color = LocalSkin.current.led,
    enabled: Boolean = true
) {
    val p = LocalSkin.current
    Row(
        modifier = modifier
            .background(if (on) onColor.copy(alpha = 0.18f) else p.display, RoundedCornerShape(5.dp))
            .border(1.dp, if (on) onColor else p.panelEdge, RoundedCornerShape(5.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 7.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .width(6.dp)
                .height(6.dp)
                .background(if (on) onColor else onColor.copy(alpha = 0.2f), RoundedCornerShape(3.dp))
        )
        LabelText(label, if (on) p.text else p.textDim, Modifier.padding(start = 4.dp), 8.sp)
    }
}

/**
 * Fase, polaridad, suma mono de subgraves, alineación temporal (0–15 ms con equivalencia en cm)
 * y medidor de correlación.
 */
@Composable
fun PhaseAndTimeAlignmentModule(
    params: RackDspParams,
    onParams: (RackDspParams) -> Unit,
    telemetry: () -> DspTelemetry,
    tick: State<Long>,
    locked: Boolean,
    fine: Boolean,
    modifier: Modifier = Modifier
) {
    val p = LocalSkin.current
    val tel by rememberUpdatedState(telemetry)
    RackPanel(title = "FASE • POLARIDAD • TIME ALIGNMENT", modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProAudioKnob(
                label = "FASE",
                value = params.phaseDeg,
                onValueChange = { onParams(params.copy(phaseDeg = it)) },
                valueRange = 0f..180f,
                defaultValue = 0f,
                unit = "°",
                decimals = 0,
                locked = locked,
                fineMode = fine
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ToggleChip("Ø POLARIDAD", params.polarityInvert, { if (!locked) onParams(params.copy(polarityInvert = !params.polarityInvert)) })
                ToggleChip("SUB MONO <80Hz", params.subMonoSum, { if (!locked) onParams(params.copy(subMonoSum = !params.subMonoSum)) })
                ToggleChip("TIME ALIGN", params.taOn, { if (!locked) onParams(params.copy(taOn = !params.taOn)) }, onColor = p.accent2)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            DelayKnob("SUB", params.taSubMs, locked, fine) { onParams(params.copy(taSubMs = it)) }
            DelayKnob("MEDIOS", params.taMidMs, locked, fine) { onParams(params.copy(taMidMs = it)) }
            DelayKnob("AGUDOS", params.taHighMs, locked, fine) { onParams(params.copy(taHighMs = it)) }
        }
        LabelText("CORRELACIÓN  −1 ◂ 0 ▸ +1", p.textDim, Modifier.fillMaxWidth().padding(top = 6.dp), 8.sp)
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp)
                .height(10.dp)
        ) {
            tick.value
            val corr = tel().correlation.coerceIn(-1f, 1f)
            val w = size.width
            val h = size.height
            drawRect(p.display, Offset.Zero, Size(w, h))
            val mid = w / 2f
            val end = mid + corr * mid
            val col = if (corr < 0f) Color(0xFFFF1744) else Color(0xFF00E676)
            if (end >= mid) drawRect(col, Offset(mid, 0f), Size(end - mid, h)) else drawRect(col, Offset(end, 0f), Size(mid - end, h))
            drawLine(p.text, Offset(mid, 0f), Offset(mid, h), 2f)
        }
    }
}

@Composable
private fun DelayKnob(label: String, ms: Float, locked: Boolean, fine: Boolean, onChange: (Float) -> Unit) {
    val p = LocalSkin.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        ProAudioKnob(
            label = label,
            value = ms,
            onValueChange = onChange,
            valueRange = 0f..RackConstants.MAX_DELAY_MS,
            defaultValue = 0f,
            unit = "ms",
            decimals = 2,
            locked = locked,
            fineMode = fine
        )
        // 1 ms de retardo en aire = 34.3 cm
        NumText(String.format(Locale.US, "%.1f cm", ms * 34.3f), p.textDim, Modifier.width(64.dp), 8.sp)
    }
}
