package com.proaudiorack.dsp.engine

import android.content.ContentResolver
import android.content.ContentValues
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.min

/**
 * Exporta una pista a AAC 320 kbps (.m4a) en Music/ProAudioRack_Processed/ aplicando la cadena DSP
 * actual con una instancia de RackDspEngine dedicada. El original solo se abre en modo "r".
 */
object OfflineDspExporter {

    class Cancelled : RuntimeException("Exportación cancelada")

    const val OUTPUT_DIR = "ProAudioRack_Processed"
    private const val BITRATE = 320_000
    private const val TIMEOUT_US = 10_000L

    /** FIFO de muestras de 16 bits (estéreo o mono intercaladas). */
    private class ShortFifo(val capacity: Int) {
        private val data = ShortArray(capacity)
        private var head = 0
        private var count = 0
        val size: Int get() = count
        val free: Int get() = capacity - count
        fun push(src: ShortArray, len: Int) {
            for (i in 0 until len) {
                data[(head + count) % capacity] = src[i]
                count++
            }
        }
        fun pop(dst: ByteBuffer, maxShorts: Int): Int {
            val n = min(maxShorts, count)
            for (i in 0 until n) {
                dst.putShort(data[head])
                head++
                if (head == capacity) head = 0
            }
            count -= n
            return n
        }
    }

    fun export(
        resolver: ContentResolver,
        source: Uri,
        displayName: String,
        params: RackDspParams,
        cancel: AtomicBoolean,
        onProgress: (Float) -> Unit
    ): Result<Uri> {
        var outUri: Uri? = null
        return try {
            outUri = run(resolver, source, displayName, params, cancel, onProgress)
            Result.success(outUri)
        } catch (t: Throwable) {
            // si falla o se cancela se borra el archivo incompleto
            outUri?.let { runCatching { resolver.delete(it, null, null) } }
            Result.failure(t)
        }
    }

    private fun safeName(name: String): String {
        val base = name.substringBeforeLast('.').ifBlank { "pista" }
        val clean = base.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().take(80)
        return "$clean (DSP).m4a"
    }

    private fun run(
        resolver: ContentResolver,
        source: Uri,
        displayName: String,
        params: RackDspParams,
        cancel: AtomicBoolean,
        onProgress: (Float) -> Unit
    ): Uri {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var pfd: android.os.ParcelFileDescriptor? = null
        var outputUri: Uri? = null
        var muxerStarted = false

        try {
            // Lectura estricta en modo "r": el archivo original nunca se modifica
            resolver.openFileDescriptor(source, "r").use { inPfd ->
                requireNotNull(inPfd) { "No se pudo abrir el archivo de entrada" }
                extractor.setDataSource(inPfd.fileDescriptor)
            }

            var trackIndex = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) { trackIndex = i; break }
            }
            require(trackIndex >= 0) { "El archivo no contiene audio" }
            extractor.selectTrack(trackIndex)
            val inFormat = extractor.getTrackFormat(trackIndex)
            val mime = inFormat.getString(MediaFormat.KEY_MIME)!!
            val durationUs = if (inFormat.containsKey(MediaFormat.KEY_DURATION)) inFormat.getLong(MediaFormat.KEY_DURATION) else 0L

            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(inFormat, null, null, 0)
            decoder.start()

            // Salida en MediaStore (Music/ProAudioRack_Processed/), sin permisos de almacenamiento
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, safeName(displayName))
                put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + File.separator + OUTPUT_DIR)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            outputUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("No se pudo crear el archivo de salida")
            pfd = resolver.openFileDescriptor(outputUri, "rw")
            requireNotNull(pfd) { "No se pudo abrir el archivo de salida" }
            muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            var engine: RackDspEngine? = null
            var channels = 2
            var rate = 44100
            var muxTrack = -1
            val fifo = ShortFifo(1 shl 18)
            val bufL = FloatArray(RackDspEngine.CHUNK)
            val bufR = FloatArray(RackDspEngine.CHUNK)
            val tmp = ShortArray(RackDspEngine.CHUNK * 2)
            val info = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()

            var extractorDone = false
            var decoderDone = false
            var encoderInputEos = false
            var encoderDone = false
            var framesFed = 0L
            var lastActivity = System.nanoTime()
            var decoderPcmFloat = false

            while (!encoderDone) {
                if (cancel.get()) throw Cancelled()
                var progressed = false

                // 1) extractor → decoder
                if (!extractorDone) {
                    val idx = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (idx >= 0) {
                        val buf = decoder.getInputBuffer(idx)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            extractorDone = true
                        } else {
                            decoder.queueInputBuffer(idx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        progressed = true
                    }
                }

                // 2) decoder → motor DSP → FIFO
                if (!decoderDone && fifo.free > RackDspEngine.CHUNK * 8 + 65536) {
                    val oi = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                    when {
                        oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = decoder.outputFormat
                            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            require(channels in 1..2) { "Solo se admite audio mono o estéreo (tiene $channels canales)" }
                            decoderPcmFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                            val e = RackDspEngine(rate)
                            e.params = params
                            engine = e

                            val outFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
                                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 65536)
                            }
                            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                                it.configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                                it.start()
                            }
                            progressed = true
                        }
                        oi >= 0 -> {
                            val e = engine
                            if (info.size > 0 && e != null) {
                                val ob = decoder.getOutputBuffer(oi)!!
                                ob.position(info.offset)
                                ob.limit(info.offset + info.size)
                                ob.order(ByteOrder.nativeOrder())
                                val bytesPerSample = if (decoderPcmFloat) 4 else 2
                                val frames = info.size / (bytesPerSample * channels)
                                var done = 0
                                while (done < frames) {
                                    val c = min(RackDspEngine.CHUNK, frames - done)
                                    for (i in 0 until c) {
                                        if (decoderPcmFloat) {
                                            val a = ob.getFloat()
                                            bufL[i] = a
                                            bufR[i] = if (channels == 2) ob.getFloat() else a
                                        } else {
                                            val a = ob.getShort() / 32768f
                                            bufL[i] = a
                                            bufR[i] = if (channels == 2) ob.getShort() / 32768f else a
                                        }
                                    }
                                    e.processBlock(bufL, bufR, c)
                                    var w = 0
                                    for (i in 0 until c) {
                                        tmp[w++] = (bufL[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                                        if (channels == 2) tmp[w++] = (bufR[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                                    }
                                    fifo.push(tmp, w)
                                    done += c
                                }
                                if (durationUs > 0) onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                            }
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            decoder.releaseOutputBuffer(oi, false)
                            if (eos) decoderDone = true
                            progressed = true
                        }
                    }
                }

                // 3) FIFO → encoder
                val enc = encoder
                if (enc != null && !encoderInputEos) {
                    if (fifo.size > 0 || decoderDone) {
                        val ei = enc.dequeueInputBuffer(TIMEOUT_US)
                        if (ei >= 0) {
                            val eb = enc.getInputBuffer(ei)!!
                            eb.clear()
                            eb.order(ByteOrder.nativeOrder())
                            val maxShorts = eb.capacity() / 2
                            val got = fifo.pop(eb, maxShorts)
                            if (got == 0 && decoderDone) {
                                enc.queueInputBuffer(ei, 0, 0, framesFed * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                encoderInputEos = true
                            } else {
                                val pts = framesFed * 1_000_000L / rate
                                enc.queueInputBuffer(ei, 0, got * 2, pts, 0)
                                framesFed += got / channels
                            }
                            progressed = true
                        }
                    }
                }

                // 4) encoder → muxer
                if (enc != null) {
                    while (true) {
                        val oi = enc.dequeueOutputBuffer(encInfo, 0)
                        if (oi == MediaCodec.INFO_TRY_AGAIN_LATER) break
                        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            muxTrack = muxer.addTrack(enc.outputFormat)
                            muxer.start()
                            muxerStarted = true
                            progressed = true
                            continue
                        }
                        if (oi < 0) break
                        val ob = enc.getOutputBuffer(oi)!!
                        if (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) encInfo.size = 0
                        if (encInfo.size > 0 && muxerStarted) {
                            ob.position(encInfo.offset)
                            ob.limit(encInfo.offset + encInfo.size)
                            muxer.writeSampleData(muxTrack, ob, encInfo)
                        }
                        val eos = encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        enc.releaseOutputBuffer(oi, false)
                        progressed = true
                        if (eos) { encoderDone = true; break }
                    }
                }

                val now = System.nanoTime()
                if (progressed) lastActivity = now
                else if (now - lastActivity > 8_000_000_000L) error("La conversión se quedó sin respuesta del códec")
            }

            onProgress(1f)
            if (muxerStarted) muxer.stop()
            muxerStarted = false

            val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
            resolver.update(outputUri, done, null, null)
            return outputUri
        } catch (t: Throwable) {
            outputUri?.let { runCatching { resolver.delete(it, null, null) } }
            throw t
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { pfd?.close() }
            runCatching { extractor.release() }
        }
    }
}
