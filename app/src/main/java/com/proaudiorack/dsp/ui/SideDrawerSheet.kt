package com.proaudiorack.dsp.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.proaudiorack.dsp.capture.ShizukuAudioCaptureManager
import com.proaudiorack.dsp.engine.CalibrationSignal
import com.proaudiorack.dsp.engine.RackConstants
import java.util.Locale
import kotlin.math.roundToInt

private fun fmtTime(ms: Long): String {
    val total = (ms / 1000L).toInt().coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", total / 60, total % 60)
}

@Composable
private fun ActionBtn(
    label: String,
    onClick: () -> Unit,
    color: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val p = LocalSkin.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (enabled) color.copy(alpha = 0.22f) else p.display)
            .border(1.dp, if (enabled) color else p.panelEdge, RoundedCornerShape(6.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        LabelText(label, if (enabled) p.text else p.textDim, fontSize = 9.sp)
    }
}

/** Generador de calibración (se puede ocultar desde la barra maestra). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalibrationPanel(
    selected: CalibrationSignal,
    onSelect: (CalibrationSignal) -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalSkin.current
    RackPanel(title = "GENERADOR DE CALIBRACIÓN", modifier = modifier) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (s in CalibrationSignal.values()) {
                ToggleChip(
                    label = s.label,
                    on = selected == s && s != CalibrationSignal.STOP,
                    onClick = { onSelect(s) },
                    onColor = if (s == CalibrationSignal.STOP) Color(0xFFFF1744) else p.accent
                )
            }
        }
    }
}

/**
 * LADO 2 • CONTROLES (carmesí): reproductor Media3, modo TV LG ThinQ, captura global,
 * exportación offline y ahorro visual.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SideDrawerSheet(
    vm: RackViewModel,
    ui: RackUiState,
    onRequestProjection: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalSkin.current
    val crimson = p.side2
    val prm = ui.params
    val lock = ui.locked

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {

        PlayerPanel(vm, crimson)

        // ── TV LG ThinQ ──
        RackPanel(title = "MODO TV • LG ThinQ • LIP-SYNC", titleColor = crimson) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                ToggleChip("MODO TV", prm.tvMode, { if (!lock) vm.toggleTvMode() }, onColor = crimson)
                ProAudioKnob(
                    label = "LIP-SYNC",
                    value = prm.lipSyncMs,
                    onValueChange = { vm.setLipSync(it) },
                    valueRange = 0f..RackConstants.MAX_LIPSYNC_MS,
                    defaultValue = 0f,
                    unit = "ms",
                    decimals = 0,
                    locked = lock,
                    fineMode = ui.fine
                )
            }
        }

        CapturePanel(vm, crimson, onRequestProjection)

        // ── Exportación offline ──
        RackPanel(title = "EXPORTAR AAC 320 kbps (OFFLINE)", titleColor = crimson) {
            LabelText(
                "Procesa la canción actual con el DSP y la guarda en Music/ProAudioRack_Processed. El original no se modifica.",
                p.textDim, Modifier.fillMaxWidth(), 8.sp, FontWeightNormal, TextAlign.Start
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ActionBtn("EXPORTAR", { vm.startExport() }, crimson, enabled = !ui.exportRunning)
                ActionBtn("CANCELAR", { vm.cancelExport() }, Color(0xFFFFC400), enabled = ui.exportRunning)
                NumText(
                    String.format(Locale.US, "%d%%", (ui.exportProgress * 100f).roundToInt()),
                    p.text, Modifier.width(44.dp), 12.sp
                )
            }
            Canvas(modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(8.dp)) {
                drawRect(p.display, Offset.Zero, size)
                drawRect(crimson, Offset.Zero, Size(size.width * ui.exportProgress.coerceIn(0f, 1f), size.height))
            }
            if (ui.exportMessage.isNotEmpty()) {
                LabelText(ui.exportMessage, p.text, Modifier.fillMaxWidth().padding(top = 4.dp), 9.sp, FontWeightNormal, TextAlign.Start)
            }
        }

        // ── Ahorro visual y latencia ──
        RackPanel(title = "RENDIMIENTO", titleColor = crimson) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ToggleChip(
                    if (ui.savingVisuals) "AHORRO VISUAL ON (4 FPS)" else "AHORRO VISUAL OFF (90/120 FPS)",
                    ui.savingVisuals, { vm.toggleSavingVisuals() }, onColor = crimson
                )
                ToggleChip(
                    "BAJA LATENCIA",
                    prm.ultraLowLatency,
                    { if (!lock) vm.updateParams(prm.copy(ultraLowLatency = !prm.ultraLowLatency)) },
                    onColor = crimson
                )
            }
        }
    }
}

private val FontWeightNormal = androidx.compose.ui.text.font.FontWeight.Normal

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerPanel(vm: RackViewModel, crimson: Color) {
    val p = LocalSkin.current
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val art = remember(ps.art) { ps.art?.asImageBitmap() }
    val cur = ps.current

    RackPanel(title = "REPRODUCTOR LOCAL • MEDIA3", titleColor = crimson) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(p.display)
                    .border(1.dp, p.panelEdge, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (art != null) {
                    Image(bitmap = art, contentDescription = "Carátula", contentScale = ContentScale.Crop, modifier = Modifier.size(84.dp))
                } else {
                    LabelText("♪", crimson, fontSize = 32.sp)
                }
            }
            Column(modifier = Modifier.padding(start = 8.dp).weight(1f)) {
                LabelText(cur?.title ?: "Sin reproducción", p.text, Modifier.fillMaxWidth(), 12.sp, textAlign = TextAlign.Start)
                LabelText(cur?.artist ?: "", p.textDim, Modifier.fillMaxWidth(), 10.sp, FontWeightNormal, TextAlign.Start)
                NumText(
                    fmtTime(ps.positionMs) + " / " + fmtTime(ps.durationMs),
                    p.text, Modifier.fillMaxWidth().padding(top = 2.dp), 10.sp, TextAlign.Start
                )
            }
        }
        val frac = if (ps.durationMs > 0L) (ps.positionMs.toFloat() / ps.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .height(16.dp)
                .pointerInput(Unit) {
                    detectTapGestures { vm.seekTo(it.x / size.width) }
                }
                .pointerInput(Unit) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        vm.seekTo(change.position.x / size.width)
                    }
                }
        ) {
            drawRect(p.display, Offset(0f, size.height / 2f - 3f), Size(size.width, 6f))
            drawRect(crimson, Offset(0f, size.height / 2f - 3f), Size(size.width * frac, 6f))
            drawCircle(p.text, 6f, Offset(size.width * frac, size.height / 2f))
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
        ) {
            ActionBtn("⏮", { vm.previousTrack() }, crimson)
            ActionBtn(if (ps.isPlaying) "⏸ PAUSA" else "▶ PLAY", { vm.togglePlay() }, crimson)
            ActionBtn("⏭", { vm.nextTrack() }, crimson)
            ActionBtn("↻", { vm.rescanMusic() }, p.accent2)
        }

        LabelText("CARPETAS", p.textDim, Modifier.fillMaxWidth().padding(top = 8.dp), 8.sp, textAlign = TextAlign.Start)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ToggleChip("TODAS", ps.currentFolder == null, { vm.selectFolder(null) }, onColor = crimson)
            for (f in ps.folders.take(24)) {
                ToggleChip(f.trimEnd('/').substringAfterLast('/').ifEmpty { f }, ps.currentFolder == f, { vm.selectFolder(f) }, onColor = crimson)
            }
        }
        Row(modifier = Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ActionBtn("▶ REPRODUCIR CARPETA", { vm.playFolder(ps.currentFolder) }, crimson, enabled = ps.tracks.isNotEmpty())
        }
        if (ps.message.isNotEmpty()) {
            LabelText(ps.message, p.textDim, Modifier.fillMaxWidth().padding(top = 4.dp), 9.sp, FontWeightNormal, TextAlign.Start)
        }
        val visible = ps.visibleTracks
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .fillMaxWidth()
                .height(200.dp)
                .background(p.display, RoundedCornerShape(6.dp))
                .verticalScroll(rememberScrollState())
        ) {
            Column {
                for (t in visible.take(300)) {
                    val isCur = cur?.id == t.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { vm.playTrack(t) }
                            .background(if (isCur) crimson.copy(alpha = 0.22f) else Color.Transparent)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LabelText(t.title, if (isCur) p.text else p.textDim, Modifier.weight(1f), 10.sp, textAlign = TextAlign.Start)
                        NumText(fmtTime(t.durationMs), p.textDim, Modifier.width(40.dp), 9.sp, TextAlign.End)
                    }
                }
                if (visible.isEmpty()) {
                    LabelText("Sin canciones (concede el permiso de música y pulsa ↻)", p.textDim, Modifier.fillMaxWidth().padding(12.dp), 9.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CapturePanel(vm: RackViewModel, crimson: Color, onRequestProjection: () -> Unit) {
    val p = LocalSkin.current
    val sz by vm.shizukuStatus.collectAsStateWithLifecycle()
    val projRunning by vm.projectionRunning.collectAsStateWithLifecycle()
    val projError by vm.projectionError.collectAsStateWithLifecycle()
    val capturing = sz.state == ShizukuAudioCaptureManager.State.CAPTURING || projRunning

    RackPanel(title = "CAPTURA GLOBAL (YouTube, Spotify…)", titleColor = crimson) {
        LabelText("Shizuku: " + sz.message, p.text, Modifier.fillMaxWidth(), 9.sp, FontWeightNormal, TextAlign.Start)
        FlowRow(
            modifier = Modifier.padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ActionBtn("↻ SHIZUKU", { vm.refreshShizuku() }, p.accent2)
            ActionBtn(
                "PERMISO SHIZUKU", { vm.requestShizukuPermission() }, crimson,
                enabled = sz.state == ShizukuAudioCaptureManager.State.NEEDS_PERMISSION
            )
            ActionBtn(
                "INICIAR (SHIZUKU)", { vm.startShizukuCapture() }, crimson,
                enabled = sz.state == ShizukuAudioCaptureManager.State.READY
            )
            ActionBtn("INICIAR (MEDIAPROJECTION)", { onRequestProjection() }, crimson, enabled = !capturing)
            ActionBtn("DETENER", { vm.stopAllCapture() }, Color(0xFFFFC400), enabled = capturing)
        }
        if (projRunning) {
            LabelText("MediaProjection: capturando", p.led, Modifier.fillMaxWidth().padding(top = 4.dp), 9.sp, FontWeightNormal, TextAlign.Start)
        }
        if (projError.isNotEmpty()) {
            LabelText(projError, Color(0xFFFF5252), Modifier.fillMaxWidth().padding(top = 4.dp), 9.sp, FontWeightNormal, TextAlign.Start)
        }
        Spacer(Modifier.height(2.dp))
    }
}
