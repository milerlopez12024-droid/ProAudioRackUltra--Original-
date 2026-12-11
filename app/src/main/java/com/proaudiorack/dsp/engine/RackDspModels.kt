package com.proaudiorack.dsp.engine

/** Módulos de la cadena. El orden se puede cambiar en tiempo real con RackDspParams.moduleOrder. */
enum class RackModuleId(val label: String) {
    SUB_RESTORER("SUB RESTORER"),
    SONIC_MAXIMIZER("SONIC MAXIMIZER"),
    PARAMETRIC_AI_EQ("PARAMETRIC + AI EQ"),
    TIME_ALIGNMENT("TIME ALIGNMENT"),
    AGC_BRICKWALL("AGC + BRICKWALL")
}

enum class RackSide(val label: String) {
    LADO_1("LADO 1 • DSP"),
    LADO_2("LADO 2 • CONTROLES")
}

enum class OutputRoute(val label: String) {
    SPEAKER("Altavoz"),
    WIRED_JACK("Jack 3.5mm"),
    BLUETOOTH_A2DP("Bluetooth A2DP"),
    USB_DAC("USB DAC")
}

enum class RackProfile(val label: String) {
    HEADPHONES("Audífonos"),
    SPEAKER("Altavoz"),
    CAR_3WAY("Audio Car 3 Vías")
}

enum class CalibrationSignal(val label: String) {
    SINE("SENO 20Hz–20kHz"),
    SWEEP("BARRIDO"),
    PINK_NOISE("RUIDO ROSA"),
    SUB_GROOVE("SUB GROOVE"),
    STOP("STOP")
}

object RackConstants {
    const val RTA_BANDS = 31
    const val WAVE_POINTS = 64
    const val GEQ_BANDS = 31
    const val PEQ_NODES = 5
    const val MAX_DELAY_MS = 15.0f
    const val MAX_LIPSYNC_MS = 250.0f

    /** Centros ISO de 1/3 de octava, 20 Hz a 20 kHz. */
    val ISO_BANDS = floatArrayOf(
        20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f, 125f, 160f, 200f, 250f, 315f, 400f, 500f, 630f,
        800f, 1000f, 1250f, 1600f, 2000f, 2500f, 3150f, 4000f, 5000f, 6300f, 8000f, 10000f,
        12500f, 16000f, 20000f
    )

    val DEFAULT_ORDER: List<RackModuleId> = listOf(
        RackModuleId.SUB_RESTORER,
        RackModuleId.SONIC_MAXIMIZER,
        RackModuleId.PARAMETRIC_AI_EQ,
        RackModuleId.TIME_ALIGNMENT,
        RackModuleId.AGC_BRICKWALL
    )
}

/**
 * Parámetros completos del DSP. Es inmutable: la UI crea una copia y el motor la detecta por
 * referencia al inicio de cada bloque de audio.
 */
data class RackDspParams(
    // ── Global ──
    val moduleOrder: List<RackModuleId> = RackConstants.DEFAULT_ORDER,
    val bypassAB: Boolean = false,          // true = se escucha el original (A), false = procesado (B)
    val autoGainMatch: Boolean = true,
    val headroomTrim: Boolean = false,      // -6 dB a la entrada de la cadena
    val tvMode: Boolean = false,
    val lipSyncMs: Float = 0f,              // 0..250 ms
    val ultraLowLatency: Boolean = false,   // 192 frames en vez de 512

    // ── SUB_RESTORER ──
    val subsonicOn: Boolean = true,
    val pfmCutoffHz: Float = 28f,           // 20..45 Hz
    val epiOn: Boolean = true,
    val epiWide: Float = 0.5f,              // 0..1
    val epiSweep: Float = 0.45f,            // 0..1
    val epiEffect: Float = 0.35f,           // 0..1
    val phaseDeg: Float = 0f,               // 0..180
    val allPassFreqHz: Float = 80f,         // frecuencia de referencia de la fase
    val polarityInvert: Boolean = false,
    val subMonoSum: Boolean = false,        // suma mono < subMonoHz
    val subMonoHz: Float = 80f,

    // ── SONIC_MAXIMIZER ──
    val bbeOn: Boolean = true,
    val bbeProcess: Float = 0.4f,           // 0..1
    val bbeLoContour: Float = 0.4f,         // 0..1
    val loudness: Float = 0f,               // 0..1
    val crysOn: Boolean = false,
    val crysClarity: Float = 0.4f,          // 280 Hz
    val crysPresence: Float = 0.4f,         // 3.2 kHz
    val crysAir: Float = 0.4f,              // 11.5 kHz
    val crysExciter: Float = 0.3f,

    // ── PARAMETRIC_AI_EQ ──
    val aiEqOn: Boolean = false,
    val aiEqAmount: Float = 0.5f,
    val peqOn: Boolean = false,
    val peqFreqs: List<Float> = listOf(80f, 250f, 1000f, 3500f, 10000f),
    val peqGainsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val peqQs: List<Float> = listOf(1f, 1f, 1f, 1f, 1f),
    val geqOn: Boolean = false,
    val geqWideDb: List<Float> = List(RackConstants.GEQ_BANDS) { 0f },   // ±12 dB
    val geqFineDb: List<Float> = List(RackConstants.GEQ_BANDS) { 0f },   // ±6 dB
    val xoverOn: Boolean = false,
    val xoverHz: Float = 120f,
    val lowTrimDb: Float = 0f,
    val highTrimDb: Float = 0f,
    val bassDb: Float = 0f,
    val midDb: Float = 0f,
    val trebleDb: Float = 0f,
    val masterGainDb: Float = 0f,
    val balance: Float = 0f,                // -1 izq .. +1 der

    // ── TIME_ALIGNMENT ──
    val taOn: Boolean = false,
    val taSubMs: Float = 0f,                // < 120 Hz
    val taMidMs: Float = 0f,                // 120..2800 Hz
    val taHighMs: Float = 0f,               // > 2800 Hz

    // ── AGC_BRICKWALL ──
    val compOn: Boolean = false,
    val compThresholdDb: Float = -18f,
    val compRatio: Float = 3f,
    val multibandOn: Boolean = false,
    val multibandAmount: Float = 0.4f,
    val limiterOn: Boolean = true,
    val limiterCeilingDb: Float = -1f,
    val aiLimiterOn: Boolean = true,
    val aiLimiterAmount: Float = 0.5f,
    val aiTargetLufs: Float = -14f,
    val megamixOn: Boolean = false,
    val megamixTargetLufs: Float = -14f
)

/** Perfiles rápidos de la barra maestra. */
fun RackDspParams.withProfile(profile: RackProfile): RackDspParams = when (profile) {
    RackProfile.HEADPHONES -> copy(
        subsonicOn = true, pfmCutoffHz = 22f, epiOn = true, epiEffect = 0.25f, subMonoSum = false,
        bbeOn = true, bbeProcess = 0.35f, bbeLoContour = 0.3f,
        xoverOn = false, taOn = false, limiterOn = true, aiLimiterOn = true, headroomTrim = false
    )
    RackProfile.SPEAKER -> copy(
        subsonicOn = true, pfmCutoffHz = 42f, epiOn = true, epiEffect = 0.15f, subMonoSum = true,
        bbeOn = true, bbeProcess = 0.5f, bbeLoContour = 0.2f,
        xoverOn = false, taOn = false, limiterOn = true, aiLimiterOn = true, headroomTrim = true
    )
    RackProfile.CAR_3WAY -> copy(
        subsonicOn = true, pfmCutoffHz = 25f, epiOn = true, epiEffect = 0.6f, subMonoSum = true,
        bbeOn = true, bbeProcess = 0.45f, bbeLoContour = 0.5f,
        xoverOn = true, xoverHz = 100f, lowTrimDb = 1.5f,
        taOn = true, taSubMs = 2.0f, taMidMs = 1.0f, taHighMs = 0f,
        limiterOn = true, aiLimiterOn = true, headroomTrim = false
    )
}

/**
 * Telemetría publicada por el motor. El motor mantiene dos instancias y las alterna para que la
 * interfaz lea sin asignar memoria ni bloquear el hilo de audio.
 */
class DspTelemetry {
    @JvmField var peakInL = 0f
    @JvmField var peakInR = 0f
    @JvmField var peakOutL = 0f
    @JvmField var peakOutR = 0f
    @JvmField var subLevel = 0f
    @JvmField var grDb = 0f
    @JvmField var lufs = -70f
    @JvmField var correlation = 1f
    @JvmField var clipping = false
    @JvmField var voltage = 14.4f
    @JvmField var frame = 0L
    @JvmField val rtaBands = FloatArray(RackConstants.RTA_BANDS)
    @JvmField val waveform = FloatArray(RackConstants.WAVE_POINTS)
    @JvmField val waveformL = FloatArray(RackConstants.WAVE_POINTS)
    @JvmField val waveformR = FloatArray(RackConstants.WAVE_POINTS)
}
