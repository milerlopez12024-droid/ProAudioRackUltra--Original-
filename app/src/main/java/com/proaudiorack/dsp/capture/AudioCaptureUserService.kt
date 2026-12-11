package com.proaudiorack.dsp.capture

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.ParcelFileDescriptor
import android.os.Process
import com.proaudiorack.dsp.IRackAudioService
import java.io.IOException
import kotlin.math.max

/**
 * UserService de Shizuku. Corre en un proceso aparte con UID 2000 (shell) o 0 (root) y captura la
 * mezcla del sistema (REMOTE_SUBMIX), que una app normal no puede abrir.
 *
 * El audio PCM 16 bits estéreo viaja a la app por una tubería (ParcelFileDescriptor), de modo que
 * no hay una llamada Binder por búfer. framesPerBuffer = 512 (normal) o 192 (ultra baja latencia).
 */
class AudioCaptureUserService : IRackAudioService.Stub {

    @Volatile private var running = false
    @Volatile private var lastError = ""
    private var record: AudioRecord? = null
    private var worker: Thread? = null

    constructor() : super()

    @Suppress("UNUSED_PARAMETER")
    constructor(context: Context) : super()

    override fun destroy() {
        stopInternal()
        System.exit(0)
    }

    override fun startCapture(sampleRate: Int, framesPerBuffer: Int): ParcelFileDescriptor? {
        stopInternal()
        lastError = ""
        return try {
            ShellIdentity.install()

            val frames = framesPerBuffer.coerceIn(64, 4096)
            val bytesPerBuffer = frames * 4
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT
            )
            val bufSize = max(minBuf, bytesPerBuffer * 4)

            val rec = AudioRecord.Builder()
                .setAudioSource(SOURCE_REMOTE_SUBMIX)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(bufSize)
                .build()
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                lastError = "AudioRecord no se inicializó (REMOTE_SUBMIX no disponible en este equipo)"
                return null
            }

            val pipe = ParcelFileDescriptor.createPipe()
            val readEnd = pipe[0]
            val writeEnd = pipe[1]
            rec.startRecording()
            record = rec
            running = true

            worker = Thread({
                val out = ParcelFileDescriptor.AutoCloseOutputStream(writeEnd)
                val buf = ByteArray(bytesPerBuffer)
                try {
                    while (running) {
                        var off = 0
                        while (off < bytesPerBuffer && running) {
                            val n = rec.read(buf, off, bytesPerBuffer - off)
                            if (n < 0) throw IOException("AudioRecord.read devolvió $n")
                            off += n
                        }
                        if (!running) break
                        out.write(buf, 0, bytesPerBuffer)
                    }
                } catch (t: Throwable) {
                    // el lector cerró la tubería o falló la captura
                    if (running) lastError = t.message ?: t.javaClass.simpleName
                } finally {
                    running = false
                    runCatching { out.close() }
                    runCatching { rec.stop() }
                    runCatching { rec.release() }
                }
            }, "rack-submix-capture").also {
                it.priority = Thread.MAX_PRIORITY
                it.start()
            }
            readEnd
        } catch (t: Throwable) {
            lastError = (t.message ?: t.javaClass.simpleName)
            stopInternal()
            null
        }
    }

    override fun stopCapture() = stopInternal()

    override fun isCapturing(): Boolean = running

    override fun getLastError(): String = lastError

    override fun getUid(): Int = Process.myUid()

    private fun stopInternal() {
        running = false
        val w = worker
        worker = null
        if (w != null && w !== Thread.currentThread()) {
            runCatching { w.join(500) }
        }
        record = null
    }

    private companion object {
        /** MediaRecorder.AudioSource.REMOTE_SUBMIX es @hide; el valor es estable. */
        const val SOURCE_REMOTE_SUBMIX = 8
    }
}

/**
 * Un proceso lanzado por Shizuku no tiene una Application. AudioRecord (Android 12+) exige un
 * paquete que pertenezca al UID del proceso, así que se declara "com.android.shell" mediante
 * reflexión sobre ActivityThread y el contexto del sistema. Es un recurso de mejor esfuerzo.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
private object ShellIdentity {
    private const val SHELL_PACKAGE = "com.android.shell"
    private var installed = false

    @Synchronized
    fun install() {
        if (installed) return
        val atClass = Class.forName("android.app.ActivityThread")
        val ctor = atClass.getDeclaredConstructor()
        ctor.isAccessible = true
        val at = ctor.newInstance()

        atClass.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, at)
        atClass.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(at, true)

        val sysCtx = atClass.getDeclaredMethod("getSystemContext").invoke(at) as Context

        // Identidad de paquete del contexto del sistema
        setFieldQuietly(sysCtx, "mOpPackageName", SHELL_PACKAGE)
        setFieldQuietly(sysCtx, "mBasePackageName", SHELL_PACKAGE)
        runCatching {
            val builderClass = Class.forName("android.content.AttributionSource\$Builder")
            val builder = builderClass.getConstructor(Int::class.javaPrimitiveType).newInstance(Process.myUid())
            builderClass.getMethod("setPackageName", String::class.java).invoke(builder, SHELL_PACKAGE)
            val source = builderClass.getMethod("build").invoke(builder)
            setFieldQuietly(sysCtx, "mAttributionSource", source)
        }

        // mBoundApplication.appInfo.packageName = com.android.shell
        runCatching {
            val bindClass = Class.forName("android.app.ActivityThread\$AppBindData")
            val bindCtor = bindClass.getDeclaredConstructor()
            bindCtor.isAccessible = true
            val bind = bindCtor.newInstance()
            val appInfo = ApplicationInfo()
            appInfo.packageName = SHELL_PACKAGE
            bindClass.getDeclaredField("appInfo").apply { isAccessible = true }.set(bind, appInfo)
            atClass.getDeclaredField("mBoundApplication").apply { isAccessible = true }.set(at, bind)
        }

        // mInitialApplication con el contexto del sistema como base
        runCatching {
            val app = Application::class.java.getDeclaredConstructor().newInstance()
            ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }.set(app, sysCtx)
            atClass.getDeclaredField("mInitialApplication").apply { isAccessible = true }.set(at, app)
        }
        installed = true
    }

    private fun setFieldQuietly(target: Any, name: String, value: Any?) {
        runCatching {
            var c: Class<*>? = target.javaClass
            while (c != null) {
                val f = runCatching { c!!.getDeclaredField(name) }.getOrNull()
                if (f != null) {
                    f.isAccessible = true
                    f.set(target, value)
                    return
                }
                c = c.superclass
            }
        }
    }
}
