package com.proaudiorack.dsp.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.MediaStore
import android.util.Size
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.C
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.proaudiorack.dsp.R
import com.proaudiorack.dsp.capture.PcmPump
import com.proaudiorack.dsp.engine.CalibrationSignal
import com.proaudiorack.dsp.engine.RackDspEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val folder: String,
    val durationMs: Long,
    val uri: Uri
)

data class PlayerState(
    val tracks: List<Track> = emptyList(),
    val folders: List<String> = emptyList(),
    val currentFolder: String? = null,
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val art: Bitmap? = null,
    val scanning: Boolean = false,
    val message: String = ""
) {
    val current: Track? get() = tracks.getOrNull(index)
    val visibleTracks: List<Track>
        get() = if (currentFolder == null) tracks else tracks.filter { it.folder == currentFolder }
}

/**
 * Procesador de audio de Media3: pasa cada bloque PCM por el motor DSP y devuelve PCM de 16 bits
 * estéreo. Los buffers de trabajo se reservan una sola vez (cero asignaciones por bloque).
 */
class RackExoAudioProcessor(private val engine: RackDspEngine) : BaseAudioProcessor() {
    private val bufL = FloatArray(RackDspEngine.CHUNK)
    private val bufR = FloatArray(RackDspEngine.CHUNK)
    private var encoding = C.ENCODING_PCM_16BIT
    private var channels = 2

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val enc = inputAudioFormat.encoding
        val ok = enc == C.ENCODING_PCM_16BIT || enc == C.ENCODING_PCM_24BIT ||
            enc == C.ENCODING_PCM_32BIT || enc == C.ENCODING_PCM_FLOAT
        if (!ok || inputAudioFormat.channelCount !in 1..2 ||
            inputAudioFormat.sampleRate < 22050 || inputAudioFormat.sampleRate > 96000
        ) {
            return AudioFormat.NOT_SET
        }
        encoding = enc
        channels = inputAudioFormat.channelCount
        engine.setSampleRate(inputAudioFormat.sampleRate)
        return AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            else -> 4
        }
        val frameBytes = bytesPerSample * channels
        val frames = inputBuffer.remaining() / frameBytes
        if (frames <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }
        val out = replaceOutputBuffer(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        val inp = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        var done = 0
        while (done < frames) {
            val n = minOf(RackDspEngine.CHUNK, frames - done)
            for (i in 0 until n) {
                var a: Float
                var b: Float
                when (encoding) {
                    C.ENCODING_PCM_16BIT -> {
                        a = inp.getShort().toFloat() * (1f / 32768f)
                        b = if (channels == 2) inp.getShort().toFloat() * (1f / 32768f) else a
                    }
                    C.ENCODING_PCM_24BIT -> {
                        a = read24(inp) * (1f / 8388608f)
                        b = if (channels == 2) read24(inp) * (1f / 8388608f) else a
                    }
                    C.ENCODING_PCM_32BIT -> {
                        a = (inp.getInt().toDouble() / 2147483648.0).toFloat()
                        b = if (channels == 2) (inp.getInt().toDouble() / 2147483648.0).toFloat() else a
                    }
                    else -> {
                        a = inp.getFloat()
                        b = if (channels == 2) inp.getFloat() else a
                    }
                }
                bufL[i] = a
                bufR[i] = b
            }
            engine.processBlock(bufL, bufR, n)
            for (i in 0 until n) {
                out.putShort(toPcm16(bufL[i]))
                out.putShort(toPcm16(bufR[i]))
            }
            done += n
        }
        out.flip()
    }

    private fun read24(b: ByteBuffer): Float {
        val b0 = b.get().toInt() and 0xFF
        val b1 = b.get().toInt() and 0xFF
        val b2 = b.get().toInt()
        return ((b2 shl 16) or (b1 shl 8) or b0).toFloat()
    }

    private fun toPcm16(v: Float): Short {
        val s = (v * 32767f).toInt()
        return (if (s > 32767) 32767 else if (s < -32768) -32768 else s).toShort()
    }
}

/** Reproductor local: ExoPlayer con el motor DSP insertado en la salida de audio. */
class LocalMusicPlayer(private val context: Context, private val engine: RackDspEngine) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val processor = RackExoAudioProcessor(engine)
    private var ticker: Job? = null

    private val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(
            context: Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean
        ): AudioSink? {
            return DefaultAudioSink.Builder(context)
                .setAudioProcessors(arrayOf<AudioProcessor>(processor))
                .setEnableFloatOutput(false)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()
        }
    }

    private val player: ExoPlayer = ExoPlayer.Builder(context, renderers).build()

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private var queue: List<Track> = emptyList()

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.value = _state.value.copy(isPlaying = isPlaying)
                if (isPlaying) {
                    PlaybackKeepAliveService.start(context)
                    startTicker()
                } else {
                    PlaybackKeepAliveService.stop(context)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId?.toLongOrNull()
                val idx = _state.value.tracks.indexOfFirst { it.id == id }
                _state.value = _state.value.copy(index = idx, positionMs = 0L)
                loadArt(_state.value.current)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    _state.value = _state.value.copy(durationMs = player.duration.coerceAtLeast(0L))
                }
            }
        })
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (true) {
                _state.value = _state.value.copy(
                    positionMs = player.currentPosition,
                    durationMs = player.duration.coerceAtLeast(0L)
                )
                delay(500)
            }
        }
    }

    fun scan() {
        scope.launch {
            _state.value = _state.value.copy(scanning = true, message = "")
            val list = try {
                withContext(Dispatchers.IO) { queryTracks() }
            } catch (e: Exception) {
                _state.value = _state.value.copy(scanning = false, message = "No se pudo leer la música: ${e.message}")
                return@launch
            }
            val folders = list.map { it.folder }.distinct().sorted()
            _state.value = _state.value.copy(
                tracks = list,
                folders = folders,
                scanning = false,
                message = if (list.isEmpty()) "No se encontró música" else ""
            )
        }
    }

    private fun queryTracks(): List<Track> {
        val out = ArrayList<Track>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.RELATIVE_PATH
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 5000"
        val sort = "${MediaStore.Audio.Media.RELATIVE_PATH} ASC, ${MediaStore.Audio.Media.TITLE} ASC"
        context.contentResolver.query(collection, projection, selection, null, sort)?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val iPath = c.getColumnIndexOrThrow(MediaStore.Audio.Media.RELATIVE_PATH)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                out.add(
                    Track(
                        id = id,
                        title = c.getString(iTitle) ?: "Sin título",
                        artist = c.getString(iArtist) ?: "Desconocido",
                        album = c.getString(iAlbum) ?: "",
                        folder = (c.getString(iPath) ?: "").trimEnd('/').ifEmpty { "(raíz)" },
                        durationMs = c.getLong(iDur),
                        uri = ContentUris.withAppendedId(collection, id)
                    )
                )
            }
        }
        return out
    }

    fun selectFolder(folder: String?) {
        _state.value = _state.value.copy(currentFolder = folder)
    }

    /** Reproduce la pista indicada dentro de la lista visible (carpeta actual). */
    fun playTrack(track: Track) {
        val visible = _state.value.visibleTracks
        queue = visible
        val items = visible.map {
            MediaItem.Builder().setUri(it.uri).setMediaId(it.id.toString()).build()
        }
        val start = visible.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        player.setMediaItems(items, start, 0L)
        player.prepare()
        player.play()
        val idx = _state.value.tracks.indexOfFirst { it.id == track.id }
        _state.value = _state.value.copy(index = idx, positionMs = 0L)
        loadArt(track)
    }

    fun playFolder(folder: String?) {
        selectFolder(folder)
        val first = _state.value.visibleTracks.firstOrNull() ?: return
        playTrack(first)
    }

    fun togglePlay() {
        if (player.mediaItemCount == 0) {
            val first = _state.value.visibleTracks.firstOrNull() ?: return
            playTrack(first)
            return
        }
        if (player.isPlaying) player.pause() else player.play()
    }

    fun pause() {
        if (player.isPlaying) player.pause()
    }

    fun next() {
        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
    }

    fun previous() {
        if (player.currentPosition > 3000L || !player.hasPreviousMediaItem()) player.seekTo(0L)
        else player.seekToPreviousMediaItem()
    }

    fun seekTo(fraction: Float) {
        val d = player.duration
        if (d > 0L) {
            val pos = (d * fraction.coerceIn(0f, 1f)).toLong()
            player.seekTo(pos)
            _state.value = _state.value.copy(positionMs = pos)
        }
    }

    private fun loadArt(track: Track?) {
        if (track == null) {
            _state.value = _state.value.copy(art = null)
            return
        }
        scope.launch {
            val bmp = withContext(Dispatchers.IO) {
                try {
                    // Solo lectura: se pide una miniatura, el archivo no se modifica
                    context.contentResolver.loadThumbnail(track.uri, Size(512, 512), null)
                } catch (e: Exception) {
                    null
                }
            }
            if (_state.value.current?.id == track.id) {
                _state.value = _state.value.copy(art = bmp)
            }
        }
    }

    fun release() {
        ticker?.cancel()
        player.release()
        PlaybackKeepAliveService.stop(context)
    }
}

/** Servicio en primer plano para que la música siga sonando con la pantalla apagada. */
class PlaybackKeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notif_channel_playback), NotificationManager.IMPORTANCE_LOW)
        )
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("ProAudioRack Ultra")
            .setContentText("Reproduciendo con DSP")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, n)
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "rack_playback"
        private const val NOTIF_ID = 78
        private const val ACTION_STOP = "com.proaudiorack.dsp.STOP_PLAYBACK_FGS"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, PlaybackKeepAliveService::class.java))
            } catch (e: Exception) {
                // Si el sistema lo impide (app en segundo plano), la música sigue sin servicio
            }
        }

        fun stop(context: Context) {
            try {
                context.startService(Intent(context, PlaybackKeepAliveService::class.java).setAction(ACTION_STOP))
            } catch (e: Exception) {
                // El servicio no estaba activo
            }
        }
    }
}

/** Generador de señales de calibración. Sin asignaciones dentro del bucle de audio. */
class CalibrationGenerator(private val engine: RackDspEngine) {
    private val pump = PcmPump(engine)
    @Volatile private var signal: CalibrationSignal = CalibrationSignal.STOP
    @Volatile private var thread: Thread? = null
    @Volatile private var running = false

    val active: CalibrationSignal get() = signal

    @Synchronized
    fun play(sig: CalibrationSignal) {
        if (sig == CalibrationSignal.STOP) {
            stop()
            return
        }
        signal = sig
        if (running) return
        running = true
        val t = Thread({ loop() }, "rack-calibration")
        t.priority = Thread.MAX_PRIORITY
        thread = t
        t.start()
    }

    @Synchronized
    fun stop() {
        signal = CalibrationSignal.STOP
        running = false
        try {
            thread?.join(500)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        thread = null
    }

    private fun loop() {
        val sr = 48000
        pump.open(sr, false)
        val l = FloatArray(RackDspEngine.CHUNK)
        val r = FloatArray(RackDspEngine.CHUNK)
        var phase = 0.0
        var t = 0.0
        val dt = 1.0 / sr
        var b0 = 0.0
        var b1 = 0.0
        var b2 = 0.0
        var seed = 22222L
        val amp = 0.25f
        val lnRatio = ln(20000.0 / 20.0)
        try {
            while (running) {
                val sig = signal
                for (i in 0 until RackDspEngine.CHUNK) {
                    var v = 0f
                    when (sig) {
                        CalibrationSignal.SINE, CalibrationSignal.SWEEP -> {
                            val period = if (sig == CalibrationSignal.SINE) 40.0 else 8.0
                            val x = (t % period) / period
                            val f = 20.0 * exp(lnRatio * x)
                            phase += 2.0 * PI * f * dt
                            if (phase > 2.0 * PI) phase -= 2.0 * PI
                            v = (sin(phase) * amp).toFloat()
                        }
                        CalibrationSignal.PINK_NOISE -> {
                            seed = seed * 6364136223846793005L + 1442695040888963407L
                            val white = ((seed ushr 33).toDouble() / 4294967296.0 * 2.0 - 1.0)
                            b0 = 0.99765 * b0 + white * 0.0990460
                            b1 = 0.96300 * b1 + white * 0.2965164
                            b2 = 0.57000 * b2 + white * 1.0526913
                            val pink = b0 + b1 + b2 + white * 0.1848
                            v = (pink * 0.08 * amp / 0.25).toFloat()
                        }
                        CalibrationSignal.SUB_GROOVE -> {
                            phase += 2.0 * PI * 45.0 * dt
                            if (phase > 2.0 * PI) phase -= 2.0 * PI
                            val env = 0.5 + 0.5 * sin(2.0 * PI * 0.5 * t)
                            v = (sin(phase) * env * amp * 1.4).toFloat()
                        }
                        CalibrationSignal.STOP -> v = 0f
                    }
                    l[i] = v
                    r[i] = v
                    t += dt
                }
                pump.submitFloat(l, r, RackDspEngine.CHUNK)
            }
        } finally {
            pump.close()
        }
    }
}
