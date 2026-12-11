package com.proaudiorack.dsp.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

private const val BUTTER_Q = 0.7071067811865476

internal fun dbToLin(db: Float): Float = 10f.pow(db / 20f)
internal fun linToDb(x: Float): Float = 20f * log10(max(x, 1e-9f))

// ─────────────────────────────────────────────────────────────────────────────
// Primitivas DSP (sin asignación de memoria en el camino de audio)
// ─────────────────────────────────────────────────────────────────────────────

internal class Biquad {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    fun configure(type: Int, freq: Double, q: Double, gainDb: Double, sr: Double) {
        val f = freq.coerceIn(5.0, sr * 0.45)
        val w0 = 2.0 * PI * f / sr
        val cw = cos(w0)
        val sw = sin(w0)
        val alpha = sw / (2.0 * q)
        val a = 10.0.pow(gainDb / 40.0)
        val sqA2 = 2.0 * sqrt(a) * alpha
        var nb0 = 1.0
        var nb1 = 0.0
        var nb2 = 0.0
        var na0 = 1.0
        var na1 = 0.0
        var na2 = 0.0
        when (type) {
            LP -> {
                nb0 = (1 - cw) / 2; nb1 = 1 - cw; nb2 = (1 - cw) / 2
                na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha
            }
            HP -> {
                nb0 = (1 + cw) / 2; nb1 = -(1 + cw); nb2 = (1 + cw) / 2
                na0 = 1 + alpha; na1 = -2 * cw; na2 = 1 - alpha
            }
            PK -> {
                nb0 = 1 + alpha * a; nb1 = -2 * cw; nb2 = 1 - alpha * a
                na0 = 1 + alpha / a; na1 = -2 * cw; na2 = 1 - alpha / a
            }
            LS -> {
                nb0 = a * ((a + 1) - (a - 1) * cw + sqA2)
                nb1 = 2 * a * ((a - 1) - (a + 1) * cw)
                nb2 = a * ((a + 1) - (a - 1) * cw - sqA2)
                na0 = (a + 1) + (a - 1) * cw + sqA2
                na1 = -2 * ((a - 1) + (a + 1) * cw)
                na2 = (a + 1) + (a - 1) * cw - sqA2
            }
            HS -> {
                nb0 = a * ((a + 1) + (a - 1) * cw + sqA2)
                nb1 = -2 * a * ((a - 1) + (a + 1) * cw)
                nb2 = a * ((a + 1) + (a - 1) * cw - sqA2)
                na0 = (a + 1) - (a - 1) * cw + sqA2
                na1 = 2 * ((a - 1) - (a + 1) * cw)
                na2 = (a + 1) - (a - 1) * cw - sqA2
            }
        }
        b0 = nb0 / na0
        b1 = nb1 / na0
        b2 = nb2 / na0
        a1 = na1 / na0
        a2 = na2 / na0
    }

    fun process(x: Float): Float {
        val xd = x.toDouble()
        val y = b0 * xd + z1
        z1 = b1 * xd - a1 * y + z2
        z2 = b2 * xd - a2 * y
        return y.toFloat()
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }

    companion object {
        const val LP = 0
        const val HP = 1
        const val PK = 2
        const val LS = 3
        const val HS = 4
    }
}

/** Filtro Linkwitz-Riley de 24 dB/oct (dos Butterworth de 2.º orden en cascada). */
internal class Lr4 {
    private val a = Biquad()
    private val b = Biquad()

    fun lowpass(freq: Double, sr: Double) {
        a.configure(Biquad.LP, freq, BUTTER_Q, 0.0, sr)
        b.configure(Biquad.LP, freq, BUTTER_Q, 0.0, sr)
    }

    fun highpass(freq: Double, sr: Double) {
        a.configure(Biquad.HP, freq, BUTTER_Q, 0.0, sr)
        b.configure(Biquad.HP, freq, BUTTER_Q, 0.0, sr)
    }

    fun process(x: Float): Float = b.process(a.process(x))

    fun reset() {
        a.reset()
        b.reset()
    }
}

/** All-pass de primer orden: fase -2·atan(f/fc). */
internal class AllPass1 {
    private var c = 0.0
    private var x1 = 0.0
    private var y1 = 0.0

    fun configure(fc: Double, sr: Double) {
        val t = tan(PI * fc.coerceIn(5.0, sr * 0.45) / sr)
        c = (t - 1.0) / (t + 1.0)
    }

    fun process(x: Float): Float {
        val xd = x.toDouble()
        val y = c * xd + x1 - c * y1
        x1 = xd
        y1 = y
        return y.toFloat()
    }

    fun reset() {
        x1 = 0.0
        y1 = 0.0
    }
}

internal class Delay(length: Int) {
    private val buf = FloatArray(length)
    private var pos = 0

    fun process(x: Float, d: Int): Float {
        buf[pos] = x
        var r = pos - d
        if (r < 0) r += buf.size
        val y = buf[r]
        pos++
        if (pos == buf.size) pos = 0
        return y
    }

    fun reset() {
        java.util.Arrays.fill(buf, 0f)
        pos = 0
    }

    val capacity: Int get() = buf.size
}

/** Medidor de sonoridad con ponderación K (aproximación de ITU-R BS.1770). */
internal class KMeter {
    private val s1 = Array(2) { Biquad() }
    private val s2 = Array(2) { Biquad() }
    private var coef = 0.0001f
    var ms = 0f
        private set

    fun configure(sr: Double, tauSec: Double) {
        for (c in 0..1) {
            s1[c].configure(Biquad.HS, 1681.97, 0.7072, 3.9998, sr)
            s2[c].configure(Biquad.HP, 38.13, 0.5003, 0.0, sr)
        }
        coef = (1.0 - exp(-1.0 / (tauSec * sr))).toFloat()
    }

    fun process(l: Float, r: Float) {
        val a = s2[0].process(s1[0].process(l))
        val b = s2[1].process(s1[1].process(r))
        ms += ((a * a + b * b) - ms) * coef
    }

    fun lufs(): Float = -0.691f + 10f * log10(ms + 1e-10f)

    fun reset() {
        for (c in 0..1) {
            s1[c].reset()
            s2[c].reset()
        }
        ms = 0f
    }
}

/**
 * Limitador con anticipación (look-ahead): mínimo deslizante + media móvil sobre la ganancia
 * necesaria, con detección opcional de picos entre muestras (True-Peak ISP por Catmull-Rom).
 */
internal class LookAheadLimiter(maxLookSamples: Int) {
    private val cap: Int = Integer.highestOneBit(maxLookSamples + 2) * 2
    private val mask = cap - 1
    private val maskL = (cap - 1).toLong()
    private val dqIdx = LongArray(cap)
    private val dqVal = FloatArray(cap)
    private var head = 0
    private var tail = 0
    private val minBuf = FloatArray(cap)
    private val dlyL = FloatArray(cap)
    private val dlyR = FloatArray(cap)
    private var n = 0L
    private var look = 2
    private var sum = 0.0
    private var ceilLin = 0.89f
    private var relCoef = 0.001f
    private var gPrev = 1f
    private val maxLook = maxLookSamples
    private var l0 = 0f
    private var l1 = 0f
    private var l2 = 0f
    private var r0 = 0f
    private var r1 = 0f
    private var r2 = 0f

    init {
        java.util.Arrays.fill(minBuf, 1f)
        sum = look.toDouble()
    }

    var truePeak = false
    @JvmField var outL = 0f
    @JvmField var outR = 0f
    @JvmField var gain = 1f

    fun configure(sr: Double, lookMs: Double, ceilingDb: Float, releaseMs: Double) {
        val newLook = (sr * lookMs / 1000.0).toInt().coerceIn(2, maxLook)
        ceilLin = dbToLin(ceilingDb)
        setRelease(sr, releaseMs)
        if (newLook != look) {
            look = newLook
            reset()
        }
    }

    fun setRelease(sr: Double, releaseMs: Double) {
        relCoef = (1.0 - exp(-1.0 / (releaseMs * 0.001 * sr))).toFloat()
    }

    fun reset() {
        java.util.Arrays.fill(minBuf, 1f)
        java.util.Arrays.fill(dlyL, 0f)
        java.util.Arrays.fill(dlyR, 0f)
        head = 0
        tail = 0
        n = 0L
        sum = look.toDouble()
        gPrev = 1f
        gain = 1f
        l0 = 0f; l1 = 0f; l2 = 0f
        r0 = 0f; r1 = 0f; r2 = 0f
    }

    private fun cr(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * ((2f * p1) + (-p0 + p2) * t + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
            (-p0 + 3f * p1 - 3f * p2 + p3) * t3)
    }

    fun process(l: Float, r: Float) {
        var pk = max(abs(l), abs(r))
        if (truePeak) {
            for (k in 1..3) {
                val t = k * 0.25f
                pk = max(pk, abs(cr(l0, l1, l2, l, t)))
                pk = max(pk, abs(cr(r0, r1, r2, r, t)))
            }
            l0 = l1; l1 = l2; l2 = l
            r0 = r1; r1 = r2; r2 = r
        }
        val g = if (pk > ceilLin) ceilLin / pk else 1f

        // mínimo deslizante (deque monótona)
        while (tail > head && dqVal[(tail - 1) and mask] >= g) tail--
        dqIdx[tail and mask] = n
        dqVal[tail and mask] = g
        tail++
        while (dqIdx[head and mask] <= n - look) head++
        if (head >= cap) {
            head -= cap
            tail -= cap
        }
        val m = dqVal[head and mask]

        // media móvil de longitud `look`
        val oldIdx = ((n - look) and maskL).toInt()
        sum += m - minBuf[oldIdx]
        minBuf[(n and maskL).toInt()] = m
        val gB = (sum / look).toFloat().coerceIn(0f, 1f)

        // liberación
        val gOut = if (gB < gPrev) gB else gPrev + (gB - gPrev) * relCoef
        gPrev = gOut
        gain = gOut

        val wi = (n and maskL).toInt()
        dlyL[wi] = l
        dlyR[wi] = r
        val ri = ((n - (look - 1)) and maskL).toInt()
        outL = dlyL[ri] * gOut
        outR = dlyR[ri] * gOut
        n++
    }
}

/** FFT radix-2 con ventana Hann y agrupación en 31 bandas de 1/3 de octava. */
internal class RtaAnalyzer {
    private val n = 4096
    private val re = FloatArray(n)
    private val im = FloatArray(n)
    private val ring = FloatArray(n)
    private var pos = 0
    private val win = FloatArray(n) { (0.5 - 0.5 * cos(2.0 * PI * it / (n - 1))).toFloat() }
    private val cosT = FloatArray(n / 2) { cos(2.0 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { (-sin(2.0 * PI * it / n)).toFloat() }
    private val rev = IntArray(n) { Integer.reverse(it) ushr (32 - 12) }
    private val lo = IntArray(RackConstants.RTA_BANDS)
    private val hi = IntArray(RackConstants.RTA_BANDS)
    var pending = 0
        private set

    fun configure(sr: Double) {
        val k = 2.0.pow(1.0 / 6.0)
        for (b in 0 until RackConstants.RTA_BANDS) {
            val fc = RackConstants.ISO_BANDS[b].toDouble()
            val a = (fc / k / sr * n).toInt().coerceIn(1, n / 2 - 2)
            val z = (fc * k / sr * n + 0.999).toInt().coerceIn(a + 1, n / 2 - 1)
            lo[b] = a
            hi[b] = z
        }
    }

    fun push(x: Float) {
        ring[pos] = x
        pos++
        if (pos == n) pos = 0
        pending++
    }

    fun due(): Boolean = pending >= 2048

    fun compute(out: FloatArray) {
        pending = 0
        for (i in 0 until n) {
            re[i] = ring[(pos + i) and (n - 1)] * win[i]
            im[i] = 0f
        }
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            val step = n / size
            var i = 0
            while (i < n) {
                var k = 0
                for (j in i until i + half) {
                    val wr = cosT[k]
                    val wi = sinT[k]
                    val xr = re[j + half]
                    val xi = im[j + half]
                    val tr = xr * wr - xi * wi
                    val ti = xr * wi + xi * wr
                    re[j + half] = re[j] - tr
                    im[j + half] = im[j] - ti
                    re[j] += tr
                    im[j] += ti
                    k += step
                }
                i += size
            }
            size *= 2
        }
        for (b in 0 until RackConstants.RTA_BANDS) {
            var m = 0f
            for (k in lo[b]..hi[b]) {
                val mag = sqrt(re[k] * re[k] + im[k] * im[k])
                if (mag > m) m = mag
            }
            val db = 20f * log10(m / (n / 4f) + 1e-9f)
            out[b] = ((db + 80f) / 80f).coerceIn(0f, 1f)
        }
    }

    fun reset() {
        java.util.Arrays.fill(ring, 0f)
        pos = 0
        pending = 0
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Motor
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Motor DSP estéreo en coma flotante de 32 bits para 22.05–96 kHz.
 * Se usa igual en tiempo real (Media3, captura global, generador) y offline (exportador).
 * Cada consumidor debe usar su propia instancia, salvo que sepa que no hay accesos simultáneos.
 */
class RackDspEngine(initialSampleRate: Int = 48000) {

    @Volatile
    var params: RackDspParams = RackDspParams()

    var sampleRate: Int = initialSampleRate
        private set
    private var sr: Double = initialSampleRate.toDouble()
    private var applied: RackDspParams? = null
    private val lock = Any()

    // ── telemetría con doble búfer ──
    private val telA = DspTelemetry()
    private val telB = DspTelemetry()
    private var telBack = telB

    @Volatile
    var telemetry: DspTelemetry = telA
        private set

    private val rta = RtaAnalyzer()

    // ── búferes de trabajo ──
    private val dryL = FloatArray(CHUNK)
    private val dryR = FloatArray(CHUNK)
    private val orderArr = IntArray(5) { it }

    // ── SUB_RESTORER ──
    private var polSign = 1f
    private var subsonicOn = true
    private val subHp = Array(2) { Lr4() }
    private var epiOn = false
    private val epiHp = Biquad()
    private val epiLp1 = Biquad()
    private val epiLp2 = Biquad()
    private var epiEnv = 0f
    private var epiPrev = 0f
    private var epiFlip = 1f
    private var epiK = 4f
    private var epiKNorm = 1f
    private var epiGain = 0f
    private var epiAtk = 0.02f
    private var epiRel = 0.0007f
    private var subLevelEnv = 0f
    private val spLp = Array(2) { Lr4() }
    private val ap = Array(4) { AllPass1() }
    private var phaseOn = false
    private var monoOn = false

    // ── SONIC_MAXIMIZER ──
    private val bbeLp150 = Array(2) { Biquad() }
    private val bbeLp1200 = Array(2) { Biquad() }
    private val bbeDlyLow = Array(2) { Delay(1024) }
    private val bbeDlyMid = Array(2) { Delay(1024) }
    private val bbeAp = Array(2) { AllPass1() }
    private var bbeGl = 1f
    private var bbeGm = 1f
    private var bbeGh = 1f
    private var bbeDLow = 0
    private var bbeDMid = 0
    private var bbeMix = 0f
    private var bbeTarget = 0f
    private val ldLow = Array(2) { Biquad() }
    private val ldHigh = Array(2) { Biquad() }
    private var ldOn = false
    private val crC = Array(2) { Biquad() }
    private val crP = Array(2) { Biquad() }
    private val crA = Array(2) { Biquad() }
    private val crHp = Array(2) { Biquad() }
    private var crysMix = 0f
    private var crysTarget = 0f
    private var crysExc = 0f
    private var fadeCoef = 0.002f

    // ── PARAMETRIC_AI_EQ ──
    private val aiLp = Array(3) { Biquad() }
    private val aiE = FloatArray(4)
    private val aiGain = FloatArray(4)
    private val aiGoal = FloatArray(4)
    private val aiBq = Array(4) { Array(2) { Biquad() } }
    private var aiCtr = 0
    private var aiOn = false
    private var aiAmount = 0.5f
    private var aiEnergyCoef = 0.0001f
    private val peq = Array(RackConstants.PEQ_NODES) { Array(2) { Biquad() } }
    private val peqOnArr = BooleanArray(RackConstants.PEQ_NODES)
    private val geq = Array(2 * RackConstants.GEQ_BANDS * 2) { Biquad() }
    private val geqAct = IntArray(2 * RackConstants.GEQ_BANDS)
    private var geqCount = 0
    private val toneBass = Array(2) { Biquad() }
    private val toneMid = Array(2) { Biquad() }
    private val toneTreble = Array(2) { Biquad() }
    private var toneBassOn = false
    private var toneMidOn = false
    private var toneTrebleOn = false
    private val xoLp = Array(2) { Lr4() }
    private var xoOn = false
    private var xoLow = 1f
    private var xoHigh = 1f
    private var masterTarget = 1f
    private var masterCur = 1f
    private var balL = 1f
    private var balR = 1f

    // ── TIME_ALIGNMENT ──
    private val taLo = Array(2) { Lr4() }
    private val taHi = Array(2) { Lr4() }
    private val taDlySub = Array(2) { Delay(TA_MAX) }
    private val taDlyMid = Array(2) { Delay(TA_MAX) }
    private val taDlyHigh = Array(2) { Delay(TA_MAX) }
    private var taOn = false
    private var dSub = 0
    private var dMid = 0
    private var dHigh = 0

    // ── AGC_BRICKWALL ──
    private var compOn = false
    private var compThr = -18f
    private var compRatio = 3f
    private var compMakeup = 0f
    private var compGr = 0f
    private var compAtk = 0.01f
    private var compRel = 0.0005f
    private var mbOn = false
    private val mbLp = Array(4) { Array(2) { Lr4() } }
    private val mbEnv = FloatArray(5)
    private val mbBandL = FloatArray(5)
    private val mbBandR = FloatArray(5)
    private var mbThr = -26f
    private var mbRatio = 2.5f
    private var mbAtk = 0.01f
    private var mbRel = 0.0005f
    private var limAOn = false
    private var aiLimOn = false
    private var mgOn = false
    private var limA = LookAheadLimiter(512)
    private var limB = LookAheadLimiter(512)
    private var limC = LookAheadLimiter(512)
    private val aiK = KMeter()
    private var aiLevDb = 0f
    private var aiLevLin = 1f
    private var aiLevAmount = 0.5f
    private var aiTargetLufs = -14f
    private var aiPeak = 0f
    private var aiRms = 0f
    private var aiPkRel = 0.0002f
    private var aiRmsCoef = 0.0001f
    private var aiCtr2 = 0
    private var aiSlew = 0.01f
    private val mgHp = Lr4()
    private var mgMs = 0f
    private var mgCoef = 0.00001f
    private var mgDb = 0f
    private var mgLin = 1f
    private var mgTarget = -14f
    private var mgCtr = 0
    private var mgSlew = 0.01f

    // ── global ──
    private var abMix = 0f
    private var abCoef = 0.002f
    private var wetAvg = 0f
    private var dryAvg = 0f
    private var matchCur = 1f
    private var hrCur = 1f
    private var hrTarget = 1f
    private var lipL = Delay(24100)
    private var lipR = Delay(24100)
    private var lipSamples = 0
    private var protGain = 1f
    private var protLeft = 0
    @Volatile
    private var protRequest = 0
    private val outK = KMeter()
    private val volLp = Biquad()
    private var volEnv = 0f
    private var corrSmooth = 1f
    private var clipHold = 0

    // forma de onda
    private val wfM = FloatArray(RackConstants.WAVE_POINTS)
    private val wfL = FloatArray(RackConstants.WAVE_POINTS)
    private val wfR = FloatArray(RackConstants.WAVE_POINTS)
    private var wfPos = 0
    private var wfCtr = 0
    private var wfStep = 22

    init {
        setSampleRate(initialSampleRate)
    }

    // ───────────────────────── API pública ─────────────────────────

    fun setSampleRate(rate: Int) {
        synchronized(lock) {
            sampleRate = rate.coerceIn(8000, 192000)
            sr = sampleRate.toDouble()
            val maxLook = (sr * 0.008).toInt() + 8
            limA = LookAheadLimiter(maxLook)
            limB = LookAheadLimiter(maxLook)
            limC = LookAheadLimiter(maxLook)
            lipL = Delay((sr * 0.25).toInt() + 16)
            lipR = Delay((sr * 0.25).toInt() + 16)
            rta.configure(sr)
            outK.configure(sr, 0.4)
            volLp.configure(Biquad.LP, 80.0, BUTTER_Q, 0.0, sr)
            wfStep = max(1, (sr * 0.032 / RackConstants.WAVE_POINTS).toInt())
            applied = null
            resetStates()
        }
    }

    /** Silencia la salida unos milisegundos con rampa suave (cambio de dispositivo de salida). */
    fun triggerTransientProtection(ms: Int) {
        protRequest = max(1, (sr * ms / 1000.0).toInt())
    }

    fun reset() {
        synchronized(lock) { resetStates() }
    }

    /** Procesa `n` muestras estéreo in situ. Seguro para llamarse desde varios hilos (no a la vez). */
    fun processBlock(l: FloatArray, r: FloatArray, n: Int) {
        synchronized(lock) {
            var off = 0
            while (off < n) {
                val c = min(CHUNK, n - off)
                processChunk(l, r, off, c)
                off += c
            }
        }
    }

    // ───────────────────────── Parámetros ─────────────────────────

    private fun applyParams(p: RackDspParams) {
        applied = p
        val s = sr
        val ms = 0.001 * s

        // orden de la cadena (válido solo si es una permutación de los 5 módulos)
        var seenMask = 0
        var valid = p.moduleOrder.size == 5
        if (valid) {
            for (i in 0 until 5) {
                seenMask = seenMask or (1 shl p.moduleOrder[i].ordinal)
            }
            valid = seenMask == 0b11111
        }
        for (i in 0 until 5) orderArr[i] = if (valid) p.moduleOrder[i].ordinal else i

        // global
        hrTarget = if (p.headroomTrim) 0.5f else 1f
        abCoef = (1.0 - exp(-1.0 / (0.010 * s))).toFloat()
        fadeCoef = abCoef
        lipSamples = (p.lipSyncMs.coerceIn(0f, RackConstants.MAX_LIPSYNC_MS) * ms).toInt()

        // SUB_RESTORER
        polSign = if (p.polarityInvert) -1f else 1f
        subsonicOn = p.subsonicOn
        for (c in 0..1) subHp[c].highpass(p.pfmCutoffHz.coerceIn(15f, 60f).toDouble(), s)
        epiOn = p.epiOn && p.epiEffect > 0.001f
        epiHp.configure(Biquad.HP, 25.0, BUTTER_Q, 0.0, s)
        epiLp1.configure(Biquad.LP, 40.0 + p.epiWide * 160.0, 0.7, 0.0, s)
        epiLp2.configure(Biquad.LP, 22.0 + p.epiSweep * 60.0, 0.9, 0.0, s)
        epiK = 1f + p.epiEffect * 4f
        epiKNorm = tanh(epiK)
        epiGain = p.epiEffect * 1.1f
        epiAtk = (1.0 - exp(-1.0 / (0.001 * s))).toFloat()
        epiRel = (1.0 - exp(-1.0 / (0.030 * s))).toFloat()
        phaseOn = p.phaseDeg > 0.5f
        if (phaseOn) {
            // 2 all-pass iguales: fase total = 4·atan(f0/fc) → fc = f0 / tan(φ/4)
            val phi = Math.toRadians(p.phaseDeg.coerceIn(0f, 180f).toDouble())
            val fc = p.allPassFreqHz.toDouble() / max(tan(phi / 4.0), 1e-3)
            for (i in 0 until 4) ap[i].configure(fc, s)
        }
        monoOn = p.subMonoSum
        for (c in 0..1) spLp[c].lowpass(p.subMonoHz.coerceIn(40f, 120f).toDouble(), s)

        // SONIC_MAXIMIZER (BBE 882i)
        bbeTarget = if (p.bbeOn) 1f else 0f
        for (c in 0..1) {
            bbeLp150[c].configure(Biquad.LP, 150.0, BUTTER_Q, 0.0, s)
            bbeLp1200[c].configure(Biquad.LP, 1200.0, BUTTER_Q, 0.0, s)
            bbeAp[c].configure(700.0, s)
        }
        bbeDLow = (s * 0.0005 * (0.4 + 0.6 * p.bbeProcess)).toInt().coerceIn(0, 1000)
        bbeDMid = bbeDLow / 3
        bbeGl = 1f + p.bbeLoContour * 1.2f
        bbeGm = 1f - 0.12f * p.bbeProcess
        bbeGh = 1f + p.bbeProcess * 1.5f
        ldOn = p.loudness > 0.01f
        for (c in 0..1) {
            ldLow[c].configure(Biquad.LS, 90.0, 0.7, 6.0 * p.loudness.toDouble(), s)
            ldHigh[c].configure(Biquad.HS, 9000.0, 0.7, 4.0 * p.loudness.toDouble(), s)
        }
        crysTarget = if (p.crysOn) 1f else 0f
        crysExc = p.crysExciter * 0.25f
        for (c in 0..1) {
            crC[c].configure(Biquad.PK, 280.0, 0.9, 6.0 * p.crysClarity.toDouble(), s)
            crP[c].configure(Biquad.PK, 3200.0, 1.0, 6.0 * p.crysPresence.toDouble(), s)
            crA[c].configure(Biquad.HS, 11500.0, 0.7, 7.0 * p.crysAir.toDouble(), s)
            crHp[c].configure(Biquad.HP, 3500.0, BUTTER_Q, 0.0, s)
        }

        // PARAMETRIC_AI_EQ
        aiOn = p.aiEqOn
        aiAmount = p.aiEqAmount
        aiLp[0].configure(Biquad.LP, 250.0, BUTTER_Q, 0.0, s)
        aiLp[1].configure(Biquad.LP, 2000.0, BUTTER_Q, 0.0, s)
        aiLp[2].configure(Biquad.LP, 6000.0, BUTTER_Q, 0.0, s)
        aiEnergyCoef = (1.0 - exp(-1.0 / (1.5 * s))).toFloat()
        configureAiBands()
        for (k in 0 until RackConstants.PEQ_NODES) {
            val g = if (p.peqOn) p.peqGainsDb.getOrElse(k) { 0f } else 0f
            val pf = p.peqFreqs.getOrElse(k) { 1000f }
            val pq = p.peqQs.getOrElse(k) { 1f }.coerceIn(0.2f, 20f)
            peqOnArr[k] = abs(g) > 0.05f
            for (c in 0..1) {
                peq[k][c].configure(Biquad.PK, pf.toDouble(), pq.toDouble(), g.toDouble(), s)
            }
        }
        geqCount = 0
        if (p.geqOn) {
            for (set in 0..1) {
                val list = if (set == 0) p.geqWideDb else p.geqFineDb
                val lim = if (set == 0) 12f else 6f
                for (b in 0 until RackConstants.GEQ_BANDS) {
                    val g = list.getOrElse(b) { 0f }.coerceIn(-lim, lim)
                    val f = RackConstants.ISO_BANDS[b].toDouble()
                    if (abs(g) > 0.05f && f < s * 0.45) {
                        geqAct[geqCount++] = set * RackConstants.GEQ_BANDS + b
                        for (c in 0..1) {
                            geq[(set * RackConstants.GEQ_BANDS + b) * 2 + c].configure(Biquad.PK, f, 4.318, g.toDouble(), s)
                        }
                    }
                }
            }
        }
        toneBassOn = abs(p.bassDb) > 0.05f
        toneMidOn = abs(p.midDb) > 0.05f
        toneTrebleOn = abs(p.trebleDb) > 0.05f
        for (c in 0..1) {
            toneBass[c].configure(Biquad.LS, 100.0, 0.7, p.bassDb.toDouble(), s)
            toneMid[c].configure(Biquad.PK, 1000.0, 0.7, p.midDb.toDouble(), s)
            toneTreble[c].configure(Biquad.HS, 6000.0, 0.7, p.trebleDb.toDouble(), s)
        }
        xoOn = p.xoverOn && (abs(p.lowTrimDb) > 0.05f || abs(p.highTrimDb) > 0.05f)
        xoLow = dbToLin(p.lowTrimDb)
        xoHigh = dbToLin(p.highTrimDb)
        for (c in 0..1) xoLp[c].lowpass(p.xoverHz.coerceIn(40f, 400f).toDouble(), s)
        masterTarget = dbToLin(p.masterGainDb)
        balL = if (p.balance > 0f) 1f - p.balance else 1f
        balR = if (p.balance < 0f) 1f + p.balance else 1f

        // TIME_ALIGNMENT
        taOn = p.taOn
        for (c in 0..1) {
            taLo[c].lowpass(120.0, s)
            taHi[c].lowpass(2800.0, s)
        }
        dSub = (p.taSubMs.coerceIn(0f, RackConstants.MAX_DELAY_MS) * ms).toInt().coerceIn(0, TA_MAX - 2)
        dMid = (p.taMidMs.coerceIn(0f, RackConstants.MAX_DELAY_MS) * ms).toInt().coerceIn(0, TA_MAX - 2)
        dHigh = (p.taHighMs.coerceIn(0f, RackConstants.MAX_DELAY_MS) * ms).toInt().coerceIn(0, TA_MAX - 2)

        // AGC_BRICKWALL
        compOn = p.compOn
        compThr = p.compThresholdDb
        compRatio = p.compRatio.coerceIn(1f, 20f)
        compMakeup = max(0f, -p.compThresholdDb * 0.18f * (1f - 1f / compRatio))
        compAtk = (1.0 - exp(-1.0 / (0.008 * s))).toFloat()
        compRel = (1.0 - exp(-1.0 / (0.150 * s))).toFloat()
        mbOn = p.multibandOn
        val fr = doubleArrayOf(120.0, 500.0, 2000.0, 8000.0)
        for (b in 0 until 4) for (c in 0..1) mbLp[b][c].lowpass(fr[b], s)
        mbThr = -14f - (1f - p.multibandAmount) * 16f
        mbRatio = 1.5f + p.multibandAmount * 3f
        mbAtk = (1.0 - exp(-1.0 / (0.010 * s))).toFloat()
        mbRel = (1.0 - exp(-1.0 / (0.120 * s))).toFloat()
        limAOn = p.limiterOn
        limA.truePeak = false
        limA.configure(s, 3.0, p.limiterCeilingDb.coerceIn(-12f, 0f), 80.0)
        aiLimOn = p.aiLimiterOn
        limB.truePeak = true
        limB.configure(s, 4.0, -1.0f, 120.0)
        aiLevAmount = p.aiLimiterAmount
        aiTargetLufs = p.aiTargetLufs
        aiK.configure(s, 0.4)
        aiPkRel = (1.0 - exp(-1.0 / (0.3 * s))).toFloat()
        aiRmsCoef = (1.0 - exp(-1.0 / (0.4 * s))).toFloat()
        aiSlew = (1.0 - exp(-64.0 / (1.5 * s))).toFloat()
        mgOn = p.megamixOn
        mgTarget = p.megamixTargetLufs
        mgHp.highpass(100.0, s)
        mgCoef = (1.0 - exp(-1.0 / (2.0 * s))).toFloat()
        mgSlew = (1.0 - exp(-64.0 / (3.0 * s))).toFloat()
        limC.truePeak = true
        limC.configure(s, 2.0, -0.3f, 60.0)
    }

    private fun configureAiBands() {
        val s = sr
        for (c in 0..1) {
            aiBq[0][c].configure(Biquad.LS, 180.0, 0.7, aiGain[0].toDouble(), s)
            aiBq[1][c].configure(Biquad.PK, 700.0, 0.6, aiGain[1].toDouble(), s)
            aiBq[2][c].configure(Biquad.PK, 3500.0, 0.8, aiGain[2].toDouble(), s)
            aiBq[3][c].configure(Biquad.HS, 9000.0, 0.7, aiGain[3].toDouble(), s)
        }
    }

    private fun resetStates() {
        for (c in 0..1) {
            subHp[c].reset(); spLp[c].reset()
            bbeLp150[c].reset(); bbeLp1200[c].reset(); bbeDlyLow[c].reset(); bbeDlyMid[c].reset(); bbeAp[c].reset()
            ldLow[c].reset(); ldHigh[c].reset()
            crC[c].reset(); crP[c].reset(); crA[c].reset(); crHp[c].reset()
            toneBass[c].reset(); toneMid[c].reset(); toneTreble[c].reset(); xoLp[c].reset()
            taLo[c].reset(); taHi[c].reset(); taDlySub[c].reset(); taDlyMid[c].reset(); taDlyHigh[c].reset()
            for (k in 0 until RackConstants.PEQ_NODES) peq[k][c].reset()
            for (k in 0 until 4) aiBq[k][c].reset()
            for (b in 0 until 4) mbLp[b][c].reset()
        }
        for (a in ap) a.reset()
        for (g in geq) g.reset()
        for (f in aiLp) f.reset()
        epiHp.reset(); epiLp1.reset(); epiLp2.reset()
        epiEnv = 0f; epiPrev = 0f; epiFlip = 1f; subLevelEnv = 0f
        java.util.Arrays.fill(aiE, 0f)
        java.util.Arrays.fill(aiGain, 0f)
        java.util.Arrays.fill(mbEnv, 0f)
        compGr = 0f
        limA.reset(); limB.reset(); limC.reset()
        aiK.reset(); outK.reset(); mgHp.reset()
        aiLevDb = 0f; aiLevLin = 1f; aiPeak = 0f; aiRms = 0f
        mgMs = 0f; mgDb = 0f; mgLin = 1f
        lipL.reset(); lipR.reset()
        bbeMix = bbeTarget; crysMix = crysTarget
        wetAvg = 0f; dryAvg = 0f; matchCur = 1f; abMix = 0f
        protGain = 1f; protLeft = 0
        hrCur = hrTarget
        volLp.reset(); volEnv = 0f; corrSmooth = 1f
        rta.reset()
        java.util.Arrays.fill(wfM, 0f); java.util.Arrays.fill(wfL, 0f); java.util.Arrays.fill(wfR, 0f)
    }

    // ───────────────────────── Bloque de audio ─────────────────────────

    private fun processChunk(l: FloatArray, r: FloatArray, o: Int, n: Int) {
        val p = params
        if (p !== applied) applyParams(p)

        val req = protRequest
        if (req > 0) {
            protLeft = req
            protRequest = 0
        }

        var pInL = 0f
        var pInR = 0f
        for (i in 0 until n) {
            val a = l[o + i]
            val b = r[o + i]
            dryL[i] = a
            dryR[i] = b
            val aa = abs(a)
            val bb = abs(b)
            if (aa > pInL) pInL = aa
            if (bb > pInR) pInR = bb
        }

        // margen de cabeza (con rampa para evitar clics)
        if (hrCur != hrTarget || hrTarget != 1f) {
            for (i in o until o + n) {
                hrCur += (hrTarget - hrCur) * 0.002f
                l[i] *= hrCur
                r[i] *= hrCur
            }
        }

        minGain = 1f
        for (k in 0 until 5) {
            when (orderArr[k]) {
                0 -> stageSub(l, r, o, n)
                1 -> stageSonic(l, r, o, n)
                2 -> stageEq(l, r, o, n)
                3 -> stageTime(l, r, o, n)
                else -> stageAgc(l, r, o, n)
            }
        }

        // A/B con igualación de sonoridad, retardo de sincronía labial y protección
        var wetSq = 0f
        var drySq = 0f
        for (i in 0 until n) {
            val wl = l[o + i]
            val wr = r[o + i]
            wetSq += wl * wl + wr * wr
            drySq += dryL[i] * dryL[i] + dryR[i] * dryR[i]
        }
        val k = (1.0 - exp(-n / sr)).toFloat()
        wetAvg += (wetSq / (2f * n) - wetAvg) * k
        dryAvg += (drySq / (2f * n) - dryAvg) * k
        val matchTarget = if (p.autoGainMatch && wetAvg > 1e-9f && dryAvg > 1e-9f)
            sqrt(wetAvg / dryAvg).coerceIn(0.25f, 4f) else 1f
        val abTarget = if (p.bypassAB) 1f else 0f
        val lip = lipSamples

        var pOutL = 0f
        var pOutR = 0f
        var sumLR = 0f
        var sumLL = 0f
        var sumRR = 0f
        var clipped = false
        for (i in 0 until n) {
            abMix += (abTarget - abMix) * abCoef
            matchCur += (matchTarget - matchCur) * 0.0004f
            val dg = if (abMix > 0.0001f) matchCur else 1f
            var x = l[o + i] * (1f - abMix) + dryL[i] * dg * abMix
            var y = r[o + i] * (1f - abMix) + dryR[i] * dg * abMix
            if (lip > 0) {
                x = lipL.process(x, lip)
                y = lipR.process(y, lip)
            }
            if (protLeft > 0) {
                protGain += (0f - protGain) * 0.02f
                protLeft--
            } else {
                protGain += (1f - protGain) * 0.003f
            }
            x *= protGain
            y *= protGain
            l[o + i] = x
            r[o + i] = y

            val ax = abs(x)
            val ay = abs(y)
            if (ax > pOutL) pOutL = ax
            if (ay > pOutR) pOutR = ay
            if (ax >= 0.995f || ay >= 0.995f) clipped = true
            sumLR += x * y
            sumLL += x * x
            sumRR += y * y

            outK.process(x, y)
            val mono = 0.5f * (x + y)
            rta.push(mono)
            val v = abs(volLp.process(mono))
            volEnv += (v - volEnv) * (if (v > volEnv) 0.01f else 0.0005f)
            if (++wfCtr >= wfStep) {
                wfCtr = 0
                wfM[wfPos] = mono
                wfL[wfPos] = x
                wfR[wfPos] = y
                wfPos++
                if (wfPos == RackConstants.WAVE_POINTS) wfPos = 0
            }
        }

        publishTelemetry(pInL, pInR, pOutL, pOutR, sumLR, sumLL, sumRR, clipped, n)
    }

    private var minGain = 1f

    private fun publishTelemetry(
        pInL: Float, pInR: Float, pOutL: Float, pOutR: Float,
        sumLR: Float, sumLL: Float, sumRR: Float, clipped: Boolean, n: Int
    ) {
        val t = telBack
        t.peakInL = pInL
        t.peakInR = pInR
        t.peakOutL = pOutL
        t.peakOutR = pOutR
        t.subLevel = subLevelEnv.coerceIn(0f, 1f)
        t.grDb = linToDb(minGain)
        t.lufs = outK.lufs()
        val c = if (sumLL > 1e-9f && sumRR > 1e-9f) sumLR / sqrt(sumLL * sumRR) else corrSmooth
        corrSmooth += (c.coerceIn(-1f, 1f) - corrSmooth) * 0.2f
        t.correlation = corrSmooth
        if (clipped) clipHold = (sr * 2.0).toInt()
        else if (clipHold > 0) clipHold = max(0, clipHold - n)
        t.clipping = clipHold > 0
        val sag = (volEnv * 1.6f + subLevelEnv * 0.8f).coerceIn(0f, 1f)
        t.voltage = 14.4f - 1.2f * sag
        t.frame++
        if (rta.due()) rta.compute(t.rtaBands) else System.arraycopy(telemetry.rtaBands, 0, t.rtaBands, 0, RackConstants.RTA_BANDS)
        val w = RackConstants.WAVE_POINTS
        for (i in 0 until w) {
            val idx = (wfPos + i) % w
            t.waveform[i] = wfM[idx]
            t.waveformL[i] = wfL[idx]
            t.waveformR[i] = wfR[idx]
        }
        telemetry = t
        telBack = if (t === telA) telB else telA
    }

    // ───────────────────────── Módulos ─────────────────────────

    private fun stageSub(l: FloatArray, r: FloatArray, o: Int, n: Int) {
        val needSplit = phaseOn || monoOn
        for (i in o until o + n) {
            var x = l[i] * polSign
            var y = r[i] * polSign

            if (epiOn) {
                val m = 0.5f * (x + y)
                val lo = epiLp1.process(epiHp.process(m))
                val a = abs(lo)
                epiEnv += (a - epiEnv) * (if (a > epiEnv) epiAtk else epiRel)
                if (epiPrev <= 0f && lo > 0f) epiFlip = -epiFlip
                epiPrev = lo
                val raw = epiFlip * min(1f, epiEnv * 3.2f)
                val sub = epiLp2.process(raw)
                val s = (tanh(epiK * sub) / epiKNorm) * epiGain
                subLevelEnv += (abs(s) - subLevelEnv) * 0.002f
                x += s
                y += s
            } else {
                subLevelEnv *= 0.9995f
            }

            if (subsonicOn) {
                x = subHp[0].process(x)
                y = subHp[1].process(y)
            }

            if (needSplit) {
                var lowX = spLp[0].process(x)
                var lowY = spLp[1].process(y)
                val hiX = x - lowX
                val hiY = y - lowY
                if (phaseOn) {
                    lowX = ap[1].process(ap[0].process(lowX))
                    lowY = ap[3].process(ap[2].process(lowY))
                }
                if (monoOn) {
                    val m = 0.5f * (lowX + lowY)
                    lowX = m
                    lowY = m
                }
                x = lowX + hiX
                y = lowY + hiY
            }
            l[i] = x
            r[i] = y
        }
    }

    private fun stageSonic(l: FloatArray, r: FloatArray, o: Int, n: Int) {
        val bbeActive = bbeMix > 0.0005f || bbeTarget > 0f
        val crysActive = crysMix > 0.0005f || crysTarget > 0f
        if (!bbeActive && !crysActive && !ldOn) return
        for (i in o until o + n) {
            var x = l[i]
            var y = r[i]

            if (bbeActive) {
                bbeMix += (bbeTarget - bbeMix) * fadeCoef
                val lowX = bbeLp150[0].process(x)
                val lowY = bbeLp150[1].process(y)
                val lmX = bbeLp1200[0].process(x)
                val lmY = bbeLp1200[1].process(y)
                val midX = lmX - lowX
                val midY = lmY - lowY
                val hiX = x - lmX
                val hiY = y - lmY
                val wetX = bbeDlyLow[0].process(lowX, bbeDLow) * bbeGl +
                    bbeAp[0].process(bbeDlyMid[0].process(midX, bbeDMid)) * bbeGm + hiX * bbeGh
                val wetY = bbeDlyLow[1].process(lowY, bbeDLow) * bbeGl +
                    bbeAp[1].process(bbeDlyMid[1].process(midY, bbeDMid)) * bbeGm + hiY * bbeGh
                x += bbeMix * (wetX - x)
                y += bbeMix * (wetY - y)
            }

            if (ldOn) {
                x = ldHigh[0].process(ldLow[0].process(x))
                y = ldHigh[1].process(ldLow[1].process(y))
            }

            if (crysActive) {
                crysMix += (crysTarget - crysMix) * fadeCoef
                val ex = crHp[0].process(x)
                val ey = crHp[1].process(y)
                val wx = crA[0].process(crP[0].process(crC[0].process(x))) + tanh(ex * 4f) * 0.25f * crysExc * 4f
                val wy = crA[1].process(crP[1].process(crC[1].process(y))) + tanh(ey * 4f) * 0.25f * crysExc * 4f
                x += crysMix * (wx - x)
                y += crysMix * (wy - y)
            }
            l[i] = x
            r[i] = y
        }
    }

    private fun stageEq(l: FloatArray, r: FloatArray, o: Int, n: Int) {
        val geqN = geqCount
        for (i in o until o + n) {
            var x = l[i]
            var y = r[i]

            if (aiOn) {
                val m = 0.5f * (x + y)
                val a250 = aiLp[0].process(m)
                val a2k = aiLp[1].process(m)
                val a6k = aiLp[2].process(m)
                val b0 = a250
                val b1 = a2k - a250
                val b2 = a6k - a2k
                val b3 = m - a6k
                aiE[0] += (b0 * b0 - aiE[0]) * aiEnergyCoef
                aiE[1] += (b1 * b1 - aiE[1]) * aiEnergyCoef
                aiE[2] += (b2 * b2 - aiE[2]) * aiEnergyCoef
                aiE[3] += (b3 * b3 - aiE[3]) * aiEnergyCoef
                if (++aiCtr >= 1024) {
                    aiCtr = 0
                    updateAiEq()
                }
                for (k in 0 until 4) {
                    x = aiBq[k][0].process(x)
                    y = aiBq[k][1].process(y)
                }
            }

            for (k in 0 until RackConstants.PEQ_NODES) {
                if (peqOnArr[k]) {
                    x = peq[k][0].process(x)
                    y = peq[k][1].process(y)
                }
            }

            for (j in 0 until geqN) {
                val id = geqAct[j]
                x = geq[id * 2].process(x)
                y = geq[id * 2 + 1].process(y)
            }

            if (toneBassOn) { x = toneBass[0].process(x); y = toneBass[1].process(y) }
            if (toneMidOn) { x = toneMid[0].process(x); y = toneMid[1].process(y) }
            if (toneTrebleOn) { x = toneTreble[0].process(x); y = toneTreble[1].process(y) }

            if (xoOn) {
                val loX = xoLp[0].process(x)
                val loY = xoLp[1].process(y)
                x = loX * xoLow + (x - loX) * xoHigh
                y = loY * xoLow + (y - loY) * xoHigh
            }

            masterCur += (masterTarget - masterCur) * 0.002f
            l[i] = x * masterCur * balL
            r[i] = y * masterCur * balR
        }
    }

    /** Auto-EQ: acerca el balance de 4 bandas a una curva objetivo ligeramente cálida. */
    private fun updateAiEq() {
        val offs0 = 2.5f
        val offs1 = 1.0f
        val offs2 = -2.0f
        val offs3 = -4.5f
        val d0 = 10f * log10(aiE[0] * 2f + 1e-12f)
        val d1 = 10f * log10(aiE[1] * 2f + 1e-12f)
        val d2 = 10f * log10(aiE[2] * 2f + 1e-12f)
        val d3 = 10f * log10(aiE[3] * 2f + 1e-12f)
        val mean = (d0 + d1 + d2 + d3) * 0.25f
        if (mean < -70f) return
        aiGoal[0] = ((mean + offs0 - d0) * 0.5f * aiAmount).coerceIn(-4.5f, 4.5f)
        aiGoal[1] = ((mean + offs1 - d1) * 0.5f * aiAmount).coerceIn(-4.5f, 4.5f)
        aiGoal[2] = ((mean + offs2 - d2) * 0.5f * aiAmount).coerceIn(-4.5f, 4.5f)
        aiGoal[3] = ((mean + offs3 - d3) * 0.5f * aiAmount).coerceIn(-4.5f, 4.5f)
        for (k in 0 until 4) aiGain[k] += (aiGoal[k] - aiGain[k]) * 0.1f
        configureAiBands()
    }

    private fun stageTime(l: FloatArray, r: FloatArray, o: Int, n: Int) {
        if (!taOn) return
        for (i in o until o + n) {
            val x = l[i]
            val y = r[i]
            val loX = taLo[0].process(x)
            val loY = taLo[1].process(y)
            val lpX = taHi[0].process(x)
            val lpY = taHi[1].process(y)
            val midX = lpX - loX
            val midY = lpY - loY
            val hiX = x - lpX
            val hiY = y - lpY
            l[i] = taDlySub[0].process(loX, dSub) + taDlyMid[0].process(midX, dMid) + taDlyHigh[0].process(hiX, dHigh)
            r[i] = taDlySub[1].process(loY, dSub) + taDlyMid[1].process(midY, dMid) + taDlyHigh[1].process(hiY, dHigh)
        }
    }

    private fun stageAgc(l: FloatArray, r: FloatArray, o: Int, n: Int) {
        for (i in o until o + n) {
            var x = l[i]
            var y = r[i]
            var g = 1f

            // Compresor DriveRack
            if (compOn) {
                val lvl = linToDb(max(abs(x), abs(y)))
                val over = lvl - compThr
                val tgt = if (over > 0f) over * (1f - 1f / compRatio) else 0f
                compGr += (tgt - compGr) * (if (tgt > compGr) compAtk else compRel)
                val gc = dbToLin(-compGr + compMakeup)
                x *= gc
                y *= gc
                g *= dbToLin(-compGr)
            }

            // Dinámica multibanda Breakaway de 5 bandas
            if (mbOn) {
                val a0x = mbLp[0][0].process(x); val a0y = mbLp[0][1].process(y)
                val a1x = mbLp[1][0].process(x); val a1y = mbLp[1][1].process(y)
                val a2x = mbLp[2][0].process(x); val a2y = mbLp[2][1].process(y)
                val a3x = mbLp[3][0].process(x); val a3y = mbLp[3][1].process(y)
                mbBandL[0] = a0x; mbBandR[0] = a0y
                mbBandL[1] = a1x - a0x; mbBandR[1] = a1y - a0y
                mbBandL[2] = a2x - a1x; mbBandR[2] = a2y - a1y
                mbBandL[3] = a3x - a2x; mbBandR[3] = a3y - a2y
                mbBandL[4] = x - a3x; mbBandR[4] = y - a3y
                var sx = 0f
                var sy = 0f
                var worst = 1f
                for (b in 0 until 5) {
                    val pk = max(abs(mbBandL[b]), abs(mbBandR[b]))
                    mbEnv[b] += (pk - mbEnv[b]) * (if (pk > mbEnv[b]) mbAtk else mbRel)
                    val over = linToDb(mbEnv[b]) - mbThr
                    val gb = if (over > 0f) dbToLin(-over * (1f - 1f / mbRatio)) else 1f
                    if (gb < worst) worst = gb
                    sx += mbBandL[b] * gb
                    sy += mbBandR[b] * gb
                }
                x = sx
                y = sy
                g *= worst
            }

            // Limitador look-ahead
            if (limAOn) {
                limA.process(x, y)
                x = limA.outL
                y = limA.outR
                g *= limA.gain
            }

            // AI Smart Limiter y Auto-Leveler (K-weighting + cresta adaptativa + True-Peak)
            if (aiLimOn) {
                aiK.process(x, y)
                val pk = max(abs(x), abs(y))
                aiPeak += (pk - aiPeak) * (if (pk > aiPeak) 0.2f else aiPkRel)
                val mono = 0.5f * (x + y)
                aiRms += (mono * mono - aiRms) * aiRmsCoef
                if (++aiCtr2 >= 64) {
                    aiCtr2 = 0
                    val loud = aiK.lufs()
                    val tgt = if (loud > -55f) ((aiTargetLufs - loud) * aiLevAmount).coerceIn(-6f, 6f) else aiLevDb
                    aiLevDb += (tgt - aiLevDb) * aiSlew
                    aiLevLin = dbToLin(aiLevDb)
                    val crest = linToDb(aiPeak) - linToDb(sqrt(aiRms + 1e-12f))
                    val relMs = 250.0 - ((crest - 6f) / 12f).coerceIn(0f, 1f) * 190.0
                    limB.setRelease(sr, relMs)
                }
                x *= aiLevLin
                y *= aiLevLin
                limB.process(x, y)
                x = limB.outL
                y = limB.outR
                g *= limB.gain
            }

            // Megamix Auto-Leveler y AGC (sidechain HPF 100 Hz LR24, LUFS 2 s, anti-clip -0.3 dBFS)
            if (mgOn) {
                val m = mgHp.process(0.5f * (x + y))
                mgMs += (m * m - mgMs) * mgCoef
                if (++mgCtr >= 64) {
                    mgCtr = 0
                    val loud = -0.691f + 10f * log10(mgMs * 2f + 1e-10f)
                    val tgt = if (loud > -55f) (mgTarget - loud).coerceIn(-12f, 9f) else mgDb
                    mgDb += (tgt - mgDb) * mgSlew
                    mgLin = dbToLin(mgDb)
                }
                x *= mgLin
                y *= mgLin
                limC.process(x, y)
                x = limC.outL
                y = limC.outR
                g *= limC.gain
            }

            if (g < minGain) minGain = g
            l[i] = x.coerceIn(-1f, 1f)
            r[i] = y.coerceIn(-1f, 1f)
        }
    }

    init {
        limA.reset()
        limB.reset()
        limC.reset()
    }

    companion object {
        const val CHUNK = 512
        private const val TA_MAX = 2048
    }
}
