package com.proaudiorack.dsp;

import android.os.ParcelFileDescriptor;

interface IRackAudioService {
    /** Método reservado por Shizuku: destruye el UserService. */
    void destroy() = 16777114;

    /**
     * Empieza a capturar REMOTE_SUBMIX (PCM 16 bits estéreo intercalado) y devuelve
     * el extremo de lectura de una tubería con el audio.
     * framesPerBuffer: 512 modo normal, 192 ultra baja latencia.
     * Devuelve null si la captura no pudo iniciarse.
     */
    ParcelFileDescriptor startCapture(int sampleRate, int framesPerBuffer) = 1;

    void stopCapture() = 2;

    boolean isCapturing() = 3;

    /** Último mensaje de error del servicio (vacío si no hubo). */
    String getLastError() = 4;

    int getUid() = 5;
}
