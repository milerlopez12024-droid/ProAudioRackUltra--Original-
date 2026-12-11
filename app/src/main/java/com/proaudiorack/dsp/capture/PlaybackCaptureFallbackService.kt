package com.proaudiorack.dsp.capture

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.proaudiorack.dsp.MainActivity
import com.proaudiorack.dsp.RackApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max

/**
 * Alternativa sin Shizuku: MediaProjection + AudioPlaybackCaptureConfiguration. Captura el audio de
 * otras apps (excluye el UID propio para no realimentarse) y lo reproduce procesado.
 * Las apps que prohíben la captura (DRM, allowAudioPlaybackCapture=false) no se pueden capturar.
 */
class PlaybackCaptureFallbackService : Service() {

    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private var pump: PcmPump? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            return START_NOT_STICKY
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
        val lowLatency = intent?.getBooleanExtra(EXTRA_LOW_LATENCY, false) ?: false
        if (data == null || resultCode == 0) {
            fail("Falta el permiso de captura de pantalla/audio")
            return START_NOT_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            fail("Falta el permiso de micrófono (RECORD_AUDIO)")
            return START_NOT_STICKY
        }

        // En Android 14 el servicio debe estar en primer plano ANTES de obtener la proyección
        startForegroundCompat()
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = mpm.getMediaProjection(resultCode, data)
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    shutdown()
                }
            }, Handler(Looper.getMainLooper()))
            projection = mp
            startCapture(mp, lowLatency)
        } catch (t: Throwable) {
            fail("No se pudo iniciar la captura: ${t.message}")
        }
        return START_NOT_STICKY
    }

    private fun startCapture(mp: MediaProjection, lowLatency: Boolean) {
        val rate = SAMPLE_RATE
        val frames = if (lowLatency) 192 else 512
        val cfg = AudioPlaybackCaptureConfiguration.Builder(mp)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .excludeUid(Process.myUid())
            .build()
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(cfg)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(max(minBuf, frames * 4 * 4))
            .build()
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            fail("AudioRecord no se inicializó")
            return
        }
        val engine = (application as RackApp).engine
        val p = PcmPump(engine)
        p.open(rate, lowLatency)
        pump = p
        record = rec

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ProAudioRack:capture").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }

        running = true
        isRunning.value = true
        rec.startRecording()
        worker = Thread({
            val shorts = ShortArray(frames * 2)
            try {
                while (running) {
                    val n = rec.read(shorts, 0, shorts.size)
                    if (n < 0) break
                    if (n > 0) p.submitInterleaved(shorts, n / 2)
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { rec.stop() }
                runCatching { rec.release() }
                p.close()
            }
        }, "rack-projection-capture").also {
            it.priority = Thread.MAX_PRIORITY
            it.start()
        }
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Captura global", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, PlaybackCaptureFallbackService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("ProAudioRack DSP")
            .setContentText("Procesando el audio del sistema")
            .setContentIntent(open)
            .addAction(0, "Detener", stop)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun fail(msg: String) {
        lastError.value = msg
        shutdown()
    }

    private fun shutdown() {
        running = false
        isRunning.value = false
        worker?.let { runCatching { it.join(400) } }
        worker = null
        runCatching { projection?.stop() }
        projection = null
        runCatching { wakeLock?.let { if (it.isHeld) it.release() } }
        wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        isRunning.value = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "rack_capture"
        private const val NOTIF_ID = 77
        private const val SAMPLE_RATE = 48000
        const val ACTION_STOP = "com.proaudiorack.dsp.STOP_CAPTURE"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_DATA = "data"
        private const val EXTRA_LOW_LATENCY = "low_latency"

        private val isRunning = MutableStateFlow(false)
        private val lastError = MutableStateFlow("")
        val running: StateFlow<Boolean> = isRunning.asStateFlow()
        val error: StateFlow<String> = lastError.asStateFlow()

        fun createProjectionIntent(context: Context): Intent {
            val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            return mpm.createScreenCaptureIntent()
        }

        fun start(context: Context, resultCode: Int, data: Intent, lowLatency: Boolean) {
            lastError.value = ""
            val i = Intent(context, PlaybackCaptureFallbackService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_DATA, data)
                .putExtra(EXTRA_LOW_LATENCY, lowLatency)
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, PlaybackCaptureFallbackService::class.java).setAction(ACTION_STOP))
        }
    }
}
