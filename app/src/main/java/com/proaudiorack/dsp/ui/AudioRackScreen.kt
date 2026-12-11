package com.proaudiorack.dsp.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.proaudiorack.dsp.engine.DspTelemetry
import com.proaudiorack.dsp.engine.RackConstants
import com.proaudiorack.dsp.engine.RackDspParams
import com.proaudiorack.dsp.engine.RackModuleId
import com.proaudiorack.dsp.engine.RackProfile
import com.proaudiorack.dsp.engine.RackSide
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

private const val DIM_AFTER_MS = 20_000L

/** Estado de bloqueo/precisión que se pasa a todas las perillas. */
private class Ctl(val locked: Boolean, val fine: Boolean)

@Composable
fun AudioRackScreen(vm: RackViewModel, modifier: Modifier = Modifier) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val p = ui.skin.palette
    val tick = rememberFrameTick(ui.savingVisuals)

    // Atenuación inteligente del chasis (ALWAYS-ON): LEDs y analizadores se mantienen al 100 %
    var lastTouch by remember { mutableStateOf(System.currentTimeMillis()) }
    var dim by remember { mutableStateOf(0f) }
    val alwaysOn by rememberUpdatedState(ui.alwaysOn)
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val idle = System.currentTimeMillis() - lastTouch
            dim = if (alwaysOn && idle > DIM_AFTER_MS) 0.6f else 0f
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        if (r.resultCode == Activity.RESULT_OK && d != null) vm.onProjectionResult(r.resultCode, d)
    }

    CompositionLocalProvider(LocalDim provides dim) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            lastTouch = System.currentTimeMillis()
                            if (dim != 0f) dim = 0f
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawFinish(p.copy(chassisTop = p.chassisTop.dimmed(dim), chassisBottom = p.chassisBottom.dimmed(dim)), size.width, size.height)
            }
            Column(modifier = Modifier.fillMaxSize()) {
                MasterTopBar(vm, ui, tick)
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    SideRail(vm.telemetry, tick, input = true)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (ui.showGallery) {
                            RackPanel(title = "GALERÍA DE SKINS (15)") {
                                SkinGallery(selected = ui.skin, onSelect = { vm.setSkin(it) })
                            }
                        }
                        if (ui.showCalibration) {
                            CalibrationPanel(selected = ui.calibration, onSelect = { vm.setCalibration(it) })
                        }
                        Crossfade(targetState = ui.side, label = "face") { side ->
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (side == RackSide.LADO_1) {
                                    DspFace(vm, ui, tick)
                                } else {
                                    SideDrawerSheet(
                                        vm = vm,
                                        ui = ui,
                                        onRequestProjection = { projectionLauncher.launch(vm.createProjectionIntent()) }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                    SideRail(vm.telemetry, tick, input = false)
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Rieles laterales compactos de 12 dp
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun SideRail(telemetry: () -> DspTelemetry, tick: State<Long>, input: Boolean) {
    val p = LocalSkin.current
    val dim = LocalDim.current
    Column(
        modifier = Modifier
            .width(12.dp)
            .fillMaxHeight()
            .background(p.panelEdge.copy(alpha = 0.5f).dimmed(dim)),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(modifier = Modifier.width(12.dp).height(14.dp)) { drawScrew(Offset(size.width / 2f, size.height / 2f), 3.5f, p) }
        VuRail(telemetry, tick, input, Modifier.weight(1f).padding(vertical = 2.dp))
        Canvas(modifier = Modifier.width(12.dp).height(14.dp)) { drawScrew(Offset(size.width / 2f, size.height / 2f), 3.5f, p) }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Barra maestra superior
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MasterTopBar(vm: RackViewModel, ui: RackUiState, tick: State<Long>) {
    val p = LocalSkin.current
    val dim = LocalDim.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(p.panel.dimmed(dim))
            .border(1.dp, p.panelEdge.dimmed(dim))
            .padding(horizontal = 6.dp, vertical = 4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "BY. JESÚS CAZARES.",
                modifier = Modifier.weight(1f),
                color = p.accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(shadow = Shadow(color = p.accent, blurRadius = 14f))
            )
            LabelText(ui.route.label, p.text, Modifier.padding(horizontal = 6.dp), 9.sp)
            ClipLed(vm.telemetry)
            CarVoltmeter(vm.telemetry, tick, Modifier.padding(start = 6.dp))
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (prof in RackProfile.values()) {
                ToggleChip(prof.label, ui.profile == prof, { vm.applyProfile(prof) }, onColor = p.accent)
            }
            ToggleChip("DSP A/B", !ui.params.bypassAB, { vm.toggleAB() }, onColor = p.accent2)
            ToggleChip("MATCH", ui.params.autoGainMatch, { vm.toggleMatch() }, onColor = p.accent2)
            ToggleChip(if (ui.locked) "LOCK ON" else "LOCK", ui.locked, { vm.toggleLock() }, onColor = Color(0xFFFF1744))
            ToggleChip("SKINS", ui.showGallery, { vm.toggleGallery() })
            ToggleChip("FINE x0.25", ui.fine, { vm.toggleFine() })
            ToggleChip("ALWAYS-ON", ui.alwaysOn, { vm.toggleAlwaysOn() })
            ToggleChip("HEADROOM -6dB", ui.params.headroomTrim, { vm.toggleHeadroom() })
            ToggleChip("CALIB", ui.showCalibration, { vm.toggleCalibrationPanel() })
            ToggleChip(
                ui.side.label,
                ui.side == RackSide.LADO_2,
                { vm.setSide(if (ui.side == RackSide.LADO_1) RackSide.LADO_2 else RackSide.LADO_1) },
                onColor = ui.skin.palette.side2
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// LADO 1 • DSP
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KnobFlow(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        maxItemsInEachRow = 5
    ) { content() }
}

@Composable
private fun Knob(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    ctl: Ctl,
    unit: String = "",
    decimals: Int = 1,
    default: Float = range.start,
    detent: Boolean = false,
    onChange: (Float) -> Unit
) {
    ProAudioKnob(
        label = label,
        value = value,
        onValueChange = onChange,
        valueRange = range,
        defaultValue = default,
        unit = unit,
        decimals = decimals,
        centerDetent = detent,
        locked = ctl.locked,
        fineMode = ctl.fine,
        size = 46.dp
    )
}

@Composable
private fun ReadoutRow(telemetry: () -> DspTelemetry, tick: State<Long>) {
    val p = LocalSkin.current
    val tel by rememberUpdatedState(telemetry)
    val lufs by remember { derivedStateOf { tick.value; (tel().lufs * 10f).roundToInt() } }
    val gr by remember { derivedStateOf { tick.value; (tel().grDb * 10f).roundToInt() } }
    val sub by remember { derivedStateOf { tick.value; (tel().subLevel * 100f).roundToInt() } }
    Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        NumText(String.format(Locale.US, "LUFS %.1f", lufs / 10f), p.text, Modifier.width(96.dp), 10.sp)
        NumText(String.format(Locale.US, "GR %.1f dB", gr / 10f), p.accent2, Modifier.width(96.dp), 10.sp)
        NumText(String.format(Locale.US, "SUB %d%%", sub), p.accent, Modifier.width(80.dp), 10.sp)
    }
}

@Composable
private fun DspFace(vm: RackViewModel, ui: RackUiState, tick: State<Long>) {
    val prm = ui.params
    val ctl = remember(ui.locked, ui.fine) { Ctl(ui.locked, ui.fine) }
    val set: (RackDspParams) -> Unit = { vm.updateParams(it) }
    val lock = ui.locked

    RackPanel(title = "ANALIZADORES") {
        TelemetryVisualSuite(telemetry = vm.telemetry, tick = tick)
        ReadoutRow(vm.telemetry, tick)
    }

    // ── SUB RESTORER ──
    RackPanel(title = "SUB RESTORER • EPICENTER") {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToggleChip("SUBSÓNICO", prm.subsonicOn, { if (!lock) set(prm.copy(subsonicOn = !prm.subsonicOn)) })
            ToggleChip("EPICENTER", prm.epiOn, { if (!lock) set(prm.copy(epiOn = !prm.epiOn)) })
        }
        KnobFlow {
            Knob("PFM", prm.pfmCutoffHz, 20f..45f, ctl, "Hz", 1, 28f) { set(prm.copy(pfmCutoffHz = it)) }
            Knob("WIDE", prm.epiWide, 0f..1f, ctl, "", 2, 0.5f) { set(prm.copy(epiWide = it)) }
            Knob("SWEEP", prm.epiSweep, 0f..1f, ctl, "", 2, 0.45f) { set(prm.copy(epiSweep = it)) }
            Knob("EFFECT", prm.epiEffect, 0f..1f, ctl, "", 2, 0.35f) { set(prm.copy(epiEffect = it)) }
        }
    }

    PhaseAndTimeAlignmentModule(
        params = prm,
        onParams = set,
        telemetry = vm.telemetry,
        tick = tick,
        locked = ui.locked,
        fine = ui.fine
    )

    // ── SONIC MAXIMIZER ──
    RackPanel(title = "SONIC MAXIMIZER • BBE 882i") {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToggleChip("BBE", prm.bbeOn, { if (!lock) set(prm.copy(bbeOn = !prm.bbeOn)) })
            ToggleChip("CRYSTALIZER", prm.crysOn, { if (!lock) set(prm.copy(crysOn = !prm.crysOn)) })
        }
        KnobFlow {
            Knob("PROCESS", prm.bbeProcess, 0f..1f, ctl, "", 2, 0.4f) { set(prm.copy(bbeProcess = it)) }
            Knob("LO CONT", prm.bbeLoContour, 0f..1f, ctl, "", 2, 0.4f) { set(prm.copy(bbeLoContour = it)) }
            Knob("LOUDNESS", prm.loudness, 0f..1f, ctl, "", 2, 0f) { set(prm.copy(loudness = it)) }
            Knob("CLARITY", prm.crysClarity, 0f..1f, ctl, "", 2, 0.4f) { set(prm.copy(crysClarity = it)) }
            Knob("PRESENCE", prm.crysPresence, 0f..1f, ctl, "", 2, 0.4f) { set(prm.copy(crysPresence = it)) }
            Knob("AIR", prm.crysAir, 0f..1f, ctl, "", 2, 0.4f) { set(prm.copy(crysAir = it)) }
            Knob("EXCITER", prm.crysExciter, 0f..1f, ctl, "", 2, 0.3f) { set(prm.copy(crysExciter = it)) }
        }
    }

    // ── PARAMÉTRICO + AI EQ ──
    RackPanel(title = "PARAMÉTRICO • AI AUTO-EQ • GEQ 31") {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToggleChip("AI EQ", prm.aiEqOn, { if (!lock) set(prm.copy(aiEqOn = !prm.aiEqOn)) })
            ToggleChip("PEQ 5", prm.peqOn, { if (!lock) set(prm.copy(peqOn = !prm.peqOn)) })
            ToggleChip("GEQ", prm.geqOn, { if (!lock) set(prm.copy(geqOn = !prm.geqOn)) })
        }
        KnobFlow {
            Knob("AI AMOUNT", prm.aiEqAmount, 0f..1f, ctl, "", 2, 0.5f) { set(prm.copy(aiEqAmount = it)) }
            for (i in 0 until RackConstants.PEQ_NODES) {
                val f = prm.peqFreqs.getOrElse(i) { 1000f }
                val g = prm.peqGainsDb.getOrElse(i) { 0f }
                Knob(freqLabel(f), g, -12f..12f, ctl, "dB", 1, 0f, true) { v ->
                    val list = prm.peqGainsDb.toMutableList()
                    while (list.size < RackConstants.PEQ_NODES) list.add(0f)
                    list[i] = v
                    set(prm.copy(peqGainsDb = list))
                }
            }
            for (i in 0 until RackConstants.PEQ_NODES) {
                val q = prm.peqQs.getOrElse(i) { 1f }
                Knob("Q" + (i + 1), q, 0.3f..8f, ctl, "", 2, 1f) { v ->
                    val list = prm.peqQs.toMutableList()
                    while (list.size < RackConstants.PEQ_NODES) list.add(1f)
                    list[i] = v
                    set(prm.copy(peqQs = list))
                }
            }
        }
        LabelText("GEQ AMPLIO ±12 dB (arrastra, doble toque = plano)", LocalSkin.current.textDim, Modifier.fillMaxWidth().padding(top = 4.dp), 8.sp)
        GeqEditor(prm.geqWideDb, 12f, lock) { set(prm.copy(geqWideDb = it)) }
        LabelText("GEQ FINO ±6 dB", LocalSkin.current.textDim, Modifier.fillMaxWidth().padding(top = 4.dp), 8.sp)
        GeqEditor(prm.geqFineDb, 6f, lock) { set(prm.copy(geqFineDb = it)) }
    }

    RackPanel(title = "CROSSOVER • TONO • MASTER") {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToggleChip("CROSSOVER", prm.xoverOn, { if (!lock) set(prm.copy(xoverOn = !prm.xoverOn)) })
        }
        KnobFlow {
            Knob("XOVER", prm.xoverHz, 40f..400f, ctl, "Hz", 0, 120f) { set(prm.copy(xoverHz = it)) }
            Knob("LOW", prm.lowTrimDb, -6f..6f, ctl, "dB", 1, 0f, true) { set(prm.copy(lowTrimDb = it)) }
            Knob("HIGH", prm.highTrimDb, -6f..6f, ctl, "dB", 1, 0f, true) { set(prm.copy(highTrimDb = it)) }
            Knob("BASS", prm.bassDb, -12f..12f, ctl, "dB", 1, 0f, true) { set(prm.copy(bassDb = it)) }
            Knob("MID", prm.midDb, -12f..12f, ctl, "dB", 1, 0f, true) { set(prm.copy(midDb = it)) }
            Knob("TREBLE", prm.trebleDb, -12f..12f, ctl, "dB", 1, 0f, true) { set(prm.copy(trebleDb = it)) }
            Knob("MASTER", prm.masterGainDb, -12f..12f, ctl, "dB", 1, 0f, true) { set(prm.copy(masterGainDb = it)) }
            Knob("BALANCE", prm.balance, -1f..1f, ctl, "", 2, 0f, true) { set(prm.copy(balance = it)) }
        }
    }

    // ── AGC + BRICKWALL ──
    RackPanel(title = "AGC • COMPRESOR • BRICKWALL") {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToggleChip("COMP", prm.compOn, { if (!lock) set(prm.copy(compOn = !prm.compOn)) })
            ToggleChip("MULTIBANDA", prm.multibandOn, { if (!lock) set(prm.copy(multibandOn = !prm.multibandOn)) })
            ToggleChip("LIMITER", prm.limiterOn, { if (!lock) set(prm.copy(limiterOn = !prm.limiterOn)) })
        }
        KnobFlow {
            Knob("THRESH", prm.compThresholdDb, -40f..0f, ctl, "dB", 1, -18f) { set(prm.copy(compThresholdDb = it)) }
            Knob("RATIO", prm.compRatio, 1f..20f, ctl, ":1", 1, 3f) { set(prm.copy(compRatio = it)) }
            Knob("MULTI", prm.multibandAmount, 0f..1f, ctl, "", 2, 0.4f) { set(prm.copy(multibandAmount = it)) }
            Knob("CEILING", prm.limiterCeilingDb, -12f..0f, ctl, "dB", 1, -1f) { set(prm.copy(limiterCeilingDb = it)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
            ToggleChip("AI LIMITER", prm.aiLimiterOn, { if (!lock) set(prm.copy(aiLimiterOn = !prm.aiLimiterOn)) })
            ToggleChip("MEGAMIX AGC", prm.megamixOn, { if (!lock) set(prm.copy(megamixOn = !prm.megamixOn)) })
        }
        KnobFlow {
            Knob("AI AMT", prm.aiLimiterAmount, 0f..1f, ctl, "", 2, 0.5f) { set(prm.copy(aiLimiterAmount = it)) }
            Knob("AI LUFS", prm.aiTargetLufs, -24f..-6f, ctl, "", 1, -14f) { set(prm.copy(aiTargetLufs = it)) }
            Knob("MEGA LUFS", prm.megamixTargetLufs, -24f..-6f, ctl, "", 1, -14f) { set(prm.copy(megamixTargetLufs = it)) }
        }
    }

    ModuleOrderPanel(prm, lock, set)
}

private fun freqLabel(f: Float): String =
    if (f >= 1000f) String.format(Locale.US, "%.1fk", f / 1000f) else String.format(Locale.US, "%.0f", f)

/** Orden de la cadena: sube o baja cada módulo (se aplica en caliente). */
@Composable
private fun ModuleOrderPanel(prm: RackDspParams, locked: Boolean, set: (RackDspParams) -> Unit) {
    val p = LocalSkin.current
    RackPanel(title = "ORDEN DE LA CADENA") {
        prm.moduleOrder.forEachIndexed { idx, m: RackModuleId ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NumText((idx + 1).toString(), p.accent, Modifier.width(18.dp), 10.sp)
                LabelText(m.label, p.text, Modifier.weight(1f), 10.sp, textAlign = TextAlign.Start)
                ToggleChip("▲", false, {
                    if (!locked && idx > 0) {
                        val l = prm.moduleOrder.toMutableList()
                        val t = l[idx]; l[idx] = l[idx - 1]; l[idx - 1] = t
                        set(prm.copy(moduleOrder = l))
                    }
                })
                Spacer(Modifier.width(4.dp))
                ToggleChip("▼", false, {
                    if (!locked && idx < prm.moduleOrder.size - 1) {
                        val l = prm.moduleOrder.toMutableList()
                        val t = l[idx]; l[idx] = l[idx + 1]; l[idx + 1] = t
                        set(prm.copy(moduleOrder = l))
                    }
                })
            }
        }
    }
}

/** Ecualizador gráfico de 31 bandas: se arrastra con el dedo; doble toque lo deja plano. */
@Composable
private fun GeqEditor(values: List<Float>, range: Float, locked: Boolean, onChange: (List<Float>) -> Unit) {
    val p = LocalSkin.current
    val cur by rememberUpdatedState(values)
    val curLocked by rememberUpdatedState(locked)
    val curChange by rememberUpdatedState(onChange)
    val n = RackConstants.GEQ_BANDS
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(84.dp)
            .background(p.display, RoundedCornerShape(4.dp))
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    if (!curLocked) curChange(List(n) { 0f })
                })
            }
            .pointerInput(Unit) {
                fun apply(o: Offset) {
                    if (curLocked) return
                    val band = (o.x / size.width * n).toInt().coerceIn(0, n - 1)
                    val raw = (0.5f - o.y / size.height) * 2f * range
                    val v = ((raw * 2f).roundToInt() / 2f).coerceIn(-range, range)
                    val l = cur.toMutableList()
                    while (l.size < n) l.add(0f)
                    l[band] = v
                    curChange(l)
                }
                detectDragGestures(onDragStart = { apply(it) }) { change, _ ->
                    change.consume()
                    apply(change.position)
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val slot = w / n
        drawLine(p.grid, Offset(0f, h / 2f), Offset(w, h / 2f), 1f)
        for (i in 0 until n) {
            val v = cur.getOrElse(i) { 0f }
            val y = h / 2f - (v / range) * (h / 2f)
            val top = minOf(y, h / 2f)
            val bh = kotlin.math.abs(y - h / 2f).coerceAtLeast(1.5f)
            drawRect(if (v >= 0f) p.accent else p.accent2, Offset(i * slot + slot * 0.18f, top), Size(slot * 0.64f, bh))
        }
    }
}
