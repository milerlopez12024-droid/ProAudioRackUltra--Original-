package com.proaudiorack.dsp.capture

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.proaudiorack.dsp.IRackAudioService
import com.proaudiorack.dsp.engine.RackDspEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import java.io.IOException
import java.io.InputStream
import kotlin.math.max

/**
 * Lleva el audio capturado (o generado) por el motor DSP y lo escribe en un AudioTrack de 16 bits
 * (salida segura para el hardware del Helio G99).
 */
class PcmPump(private val engine: RackDspEngine) {
    private var track: AudioTrack? = null
    private val l = FloatArray(RackDspEngine.CHUNK)
    private val r = FloatArray(RackDspEngine.CHUNK)
    private val out = ShortArray(RackDspEngine.CHUNK * 2)

    @Synchronized
    fun open(sampleRate: Int, lowLatency: Boolean) {
        close()
        engine.setSampleRate(sampleRate)
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val frames = if (lowLatency) 192 else 512
        val bufSize = max(minBuf, frames * 4 * (if (lowLatency) 2 else 4))
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(bufSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(if (lowLatency) AudioTrack.PERFORMANCE_MODE_LOW_LATENCY else AudioTrack.PERFORMANCE_MODE_NONE)
            .build()
        t.play()
        track = t
    }

    /** Muestras de 16 bits intercaladas L/R. */
    fun submitInterleaved(src: ShortArray, frames: Int) {
        var done = 0
        while (done < frames) {
            val c = minOf(RackDspEngine.CHUNK, frames - done)
            for (i in 0 until c) {
                l[i] = src[(done + i) * 2] / 32768f
                r[i] = src[(done + i) * 2 + 1] / 32768f
            }
            submitFloat(l, r, c)
            done += c
        }
    }

    /** Procesa con el DSP y escribe. l y r se modifican in situ. */
    fun submitFloat(inL: FloatArray, inR: FloatArray, n: Int) {
        engine.processBlock(inL, inR, n)
        for (i in 0 until n) {
            out[i * 2] = (inL[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            out[i * 2 + 1] = (inR[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
        track?.write(out, 0, n * 2)
    }

    @Synchronized
    fun close() {
        track?.let {
            runCatching { it.pause() }
            runCatching { it.flush() }
            runCatching { it.release() }
        }
        track = null
    }
}

/**
 * Captura global con Shizuku: enlaza AudioCaptureUserService (UID shell/root), recibe PCM por una
 * tubería y lo procesa con el motor DSP. Modo normal = 512 frames, ultra baja latencia = 192.
 */
class ShizukuAudioCaptureManager(
    private val context: Context,
    private val engine: RackDspEngine
) {
    enum class State { UNAVAILABLE, NEEDS_PERMISSION, READY, CONNECTING, CAPTURING, ERROR }

    data class Status(val state: State, val message: String)

    private val _status = MutableStateFlow(Status(State.UNAVAILABLE, "Shizuku no está activo"))
    val status: StateFlow<Status> = _status.asStateFlow()

    private var service: IRackAudioService? = null
    private var pendingStart: Boolean = false
    private var pendingLowLatency: Boolean = false
    private val pump = PcmPump(engine)
    @Volatile private var reader: Thread? = null
    @Volatile private var capturing = false
    private var registered = false

    private val binderReceived = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDead = Shizuku.OnBinderDeadListener {
        service = null
        stopLocal()
        refresh()
    }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ ->
        refresh()
        if (pendingStart && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) start(pendingLowLatency)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) {
                _status.value = Status(State.ERROR, "El servicio de captura no respondió")
                return
            }
            service = IRackAudioService.Stub.asInterface(binder)
            if (pendingStart) startCaptureNow(pendingLowLatency)
            else _status.value = Status(State.READY, "Servicio de captura enlazado")
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            stopLocal()
            _status.value = Status(State.READY, "Servicio de captura desconectado")
        }
    }

    fun register() {
        if (registered) return
        registered = true
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        refresh()
    }

    fun unregister() {
        if (!registered) return
        registered = false
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        Shizuku.removeRequestPermissionResultListener(permissionResult)
        stop()
    }

    fun refresh() {
        if (capturing) return
        _status.value = when {
            !Shizuku.pingBinder() -> Status(State.UNAVAILABLE, "Shizuku no está activo. Ábrelo e inícialo (ADB o root).")
            Shizuku.isPreV11() -> Status(State.UNAVAILABLE, "Versión de Shizuku demasiado antigua")
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED ->
                Status(State.NEEDS_PERMISSION, "Falta conceder el permiso de Shizuku")
            service != null -> Status(State.READY, "Listo para capturar")
            else -> Status(State.READY, "Shizuku listo")
        }
    }

    fun requestPermission() {
        if (!Shizuku.pingBinder()) {
            refresh()
            return
        }
        if (Shizuku.shouldShowRequestPermissionRationale()) {
            _status.value = Status(State.NEEDS_PERMISSION, "Permiso denegado: concédelo desde la app de Shizuku")
            return
        }
        Shizuku.requestPermission(REQUEST_CODE)
    }

    fun start(lowLatency: Boolean) {
        pendingStart = true
        pendingLowLatency = lowLatency
        if (!Shizuku.pingBinder()) {
            refresh()
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            requestPermission()
            return
        }
        val svc = service
        if (svc != null && svc.asBinder().pingBinder()) {
            startCaptureNow(lowLatency)
        } else {
            _status.value = Status(State.CONNECTING, "Enlazando servicio de captura…")
            try {
                Shizuku.bindUserService(userServiceArgs(), connection)
            } catch (t: Throwable) {
                _status.value = Status(State.ERROR, "No se pudo enlazar: ${t.message}")
            }
        }
    }

    fun stop() {
        pendingStart = false
        stopLocal()
        runCatching { service?.stopCapture() }
        refresh()
    }

    private fun userServiceArgs() = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, AudioCaptureUserService::class.java.name)
    ).processNameSuffix("audio").daemon(false).debuggable(false).version(1)

    private fun startCaptureNow(lowLatency: Boolean) {
        val svc = service ?: return
        try {
            val frames = if (lowLatency) 192 else 512
            val pfd = svc.startCapture(SAMPLE_RATE, frames)
            if (pfd == null) {
                val err = runCatching { svc.lastError }.getOrDefault("")
                _status.value = Status(State.ERROR, if (err.isNullOrBlank()) "La captura no pudo iniciarse" else err)
                return
            }
            pump.open(SAMPLE_RATE, lowLatency)
            capturing = true
            val ins: InputStream = ParcelFileDescriptor.AutoCloseInputStream(pfd)
            reader = Thread({ readLoop(ins, frames) }, "rack-shizuku-reader").also {
                it.priority = Thread.MAX_PRIORITY
                it.start()
            }
            _status.value = Status(
                State.CAPTURING,
                if (lowLatency) "Capturando (ultra baja latencia, 192 frames)" else "Capturando (512 frames)"
            )
        } catch (t: Throwable) {
            capturing = false
            _status.value = Status(State.ERROR, "Error: ${t.message}")
        }
    }

    private fun readLoop(ins: InputStream, frames: Int) {
        val bytes = ByteArray(frames * 4)
        val shorts = ShortArray(frames * 2)
        try {
            while (capturing) {
                var off = 0
                while (off < bytes.size) {
                    val n = ins.read(bytes, off, bytes.size - off)
                    if (n < 0) throw IOException("La captura terminó")
                    off += n
                }
                for (i in shorts.indices) {
                    shorts[i] = ((bytes[i * 2].toInt() and 0xFF) or (bytes[i * 2 + 1].toInt() shl 8)).toShort()
                }
                pump.submitInterleaved(shorts, frames)
            }
        } catch (t: Throwable) {
            if (capturing) _status.value = Status(State.ERROR, "Captura interrumpida: ${t.message}")
        } finally {
            capturing = false
            runCatching { ins.close() }
            pump.close()
        }
    }

    private fun stopLocal() {
        capturing = false
        reader?.let { runCatching { it.join(400) } }
        reader = null
        pump.close()
    }

    companion object {
        private const val REQUEST_CODE = 4242
        private const val SAMPLE_RATE = 48000
    }
}
