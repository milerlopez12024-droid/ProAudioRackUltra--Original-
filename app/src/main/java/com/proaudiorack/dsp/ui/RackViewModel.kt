package com.proaudiorack.dsp.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.proaudiorack.dsp.RackApp
import com.proaudiorack.dsp.capture.PlaybackCaptureFallbackService
import com.proaudiorack.dsp.capture.ShizukuAudioCaptureManager
import com.proaudiorack.dsp.engine.CalibrationSignal
import com.proaudiorack.dsp.engine.DspTelemetry
import com.proaudiorack.dsp.engine.OfflineDspExporter
import com.proaudiorack.dsp.engine.OutputRoute
import com.proaudiorack.dsp.engine.RackDspParams
import com.proaudiorack.dsp.engine.RackProfile
import com.proaudiorack.dsp.engine.RackSide
import com.proaudiorack.dsp.engine.withProfile
import com.proaudiorack.dsp.player.PlayerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

data class RackUiState(
    val params: RackDspParams = RackDspParams(),
    val side: RackSide = RackSide.LADO_1,
    val skin: RackSkin = RackSkin.ARCTIC_SILVER_STUDIO,
    val locked: Boolean = false,
    val fine: Boolean = false,
    val alwaysOn: Boolean = false,
    val savingVisuals: Boolean = false,
    val route: OutputRoute = OutputRoute.SPEAKER,
    val profile: RackProfile? = null,
    val showCalibration: Boolean = false,
    val showGallery: Boolean = false,
    val calibration: CalibrationSignal = CalibrationSignal.STOP,
    val exportRunning: Boolean = false,
    val exportProgress: Float = 0f,
    val exportMessage: String = ""
)

class RackViewModel(application: Application) : AndroidViewModel(application) {

    private val app: RackApp = application as RackApp
    private val prefs = application.getSharedPreferences("proaudiorack", Context.MODE_PRIVATE)
    private val cancelFlag = AtomicBoolean(false)

    private val _state = MutableStateFlow(
        RackUiState(skin = loadSkin())
    )
    val state: StateFlow<RackUiState> = _state.asStateFlow()

    val playerState: StateFlow<PlayerState> = app.player.state
    val shizukuStatus: StateFlow<ShizukuAudioCaptureManager.Status> = app.shizuku.status
    val projectionRunning: StateFlow<Boolean> = PlaybackCaptureFallbackService.running
    val projectionError: StateFlow<String> = PlaybackCaptureFallbackService.error

    /** Lambda diferida: la UI la invoca solo al dibujar, nunca en composición. */
    val telemetry: () -> DspTelemetry = { app.engine.telemetry }

    init {
        app.engine.params = _state.value.params
    }

    private fun loadSkin(): RackSkin {
        val name = prefs.getString("skin", null)
        return RackSkin.values().firstOrNull { it.name == name } ?: RackSkin.ARCTIC_SILVER_STUDIO
    }

    // ── Parámetros DSP ──────────────────────────────────────────────────────

    fun updateParams(p: RackDspParams) {
        app.engine.params = p
        _state.update { it.copy(params = p) }
    }

    private fun edit(block: (RackDspParams) -> RackDspParams) {
        updateParams(block(_state.value.params))
    }

    fun toggleAB() = edit { it.copy(bypassAB = !it.bypassAB) }
    fun toggleMatch() = edit { it.copy(autoGainMatch = !it.autoGainMatch) }
    fun toggleHeadroom() = edit { it.copy(headroomTrim = !it.headroomTrim) }
    fun toggleTvMode() = edit { it.copy(tvMode = !it.tvMode) }
    fun setLipSync(ms: Float) = edit { it.copy(lipSyncMs = ms) }

    fun applyProfile(profile: RackProfile) {
        app.engine.triggerTransientProtection(200)
        val p = _state.value.params.withProfile(profile)
        app.engine.params = p
        _state.update { it.copy(params = p, profile = profile) }
    }

    /** Llamado por el callback de dispositivos de audio de la actividad. */
    fun onRouteChanged(route: OutputRoute) {
        val prev = _state.value.route
        if (prev == route && _state.value.profile != null) return
        app.engine.triggerTransientProtection(200)
        val profile = when (route) {
            OutputRoute.SPEAKER -> RackProfile.SPEAKER
            else -> RackProfile.HEADPHONES
        }
        val p = _state.value.params.withProfile(profile)
        app.engine.params = p
        _state.update { it.copy(route = route, profile = profile, params = p) }
    }

    // ── Interfaz ────────────────────────────────────────────────────────────

    fun setSide(side: RackSide) = _state.update { it.copy(side = side) }
    fun toggleLock() = _state.update { it.copy(locked = !it.locked) }
    fun toggleFine() = _state.update { it.copy(fine = !it.fine) }
    fun toggleAlwaysOn() = _state.update { it.copy(alwaysOn = !it.alwaysOn) }
    fun toggleSavingVisuals() = _state.update { it.copy(savingVisuals = !it.savingVisuals) }
    fun toggleCalibrationPanel() = _state.update { it.copy(showCalibration = !it.showCalibration) }
    fun toggleGallery() = _state.update { it.copy(showGallery = !it.showGallery) }

    fun setSkin(skin: RackSkin) {
        prefs.edit().putString("skin", skin.name).apply()
        _state.update { it.copy(skin = skin) }
    }

    // ── Calibración ─────────────────────────────────────────────────────────

    fun setCalibration(sig: CalibrationSignal) {
        if (sig != CalibrationSignal.STOP) {
            app.player.pause()
        }
        app.calibration.play(sig)
        _state.update { it.copy(calibration = sig) }
    }

    // ── Reproductor ─────────────────────────────────────────────────────────

    fun rescanMusic() = app.player.scan()
    fun togglePlay() {
        stopCalibrationIfActive()
        app.player.togglePlay()
    }
    fun nextTrack() = app.player.next()
    fun previousTrack() = app.player.previous()
    fun seekTo(f: Float) = app.player.seekTo(f)
    fun selectFolder(folder: String?) = app.player.selectFolder(folder)
    fun playFolder(folder: String?) {
        stopCalibrationIfActive()
        app.player.playFolder(folder)
    }
    fun playTrack(t: com.proaudiorack.dsp.player.Track) {
        stopCalibrationIfActive()
        app.player.playTrack(t)
    }

    private fun stopCalibrationIfActive() {
        if (_state.value.calibration != CalibrationSignal.STOP) {
            app.calibration.stop()
            _state.update { it.copy(calibration = CalibrationSignal.STOP) }
        }
    }

    // ── Captura global ──────────────────────────────────────────────────────

    fun requestShizukuPermission() = app.shizuku.requestPermission()
    fun refreshShizuku() = app.shizuku.refresh()

    fun startShizukuCapture() {
        app.player.pause()
        stopCalibrationIfActive()
        app.shizuku.start(_state.value.params.ultraLowLatency)
    }

    fun stopAllCapture() {
        app.shizuku.stop()
        PlaybackCaptureFallbackService.stop(app)
    }

    fun onProjectionResult(resultCode: Int, data: Intent) {
        app.player.pause()
        stopCalibrationIfActive()
        PlaybackCaptureFallbackService.start(app, resultCode, data, _state.value.params.ultraLowLatency)
    }

    fun createProjectionIntent(): Intent = PlaybackCaptureFallbackService.createProjectionIntent(app)

    // ── Exportación offline (archivo original solo lectura) ─────────────────

    fun startExport() {
        if (_state.value.exportRunning) return
        val ps = app.player.state.value
        val track = ps.current ?: ps.visibleTracks.firstOrNull()
        if (track == null) {
            _state.update { it.copy(exportMessage = "Elige una canción primero") }
            return
        }
        cancelFlag.set(false)
        val params = _state.value.params
        _state.update { it.copy(exportRunning = true, exportProgress = 0f, exportMessage = "Procesando: ${track.title}") }
        viewModelScope.launch(Dispatchers.IO) {
            val result = OfflineDspExporter.export(
                app.contentResolver, track.uri, track.title, params, cancelFlag
            ) { prog -> _state.update { it.copy(exportProgress = prog) } }
            _state.update {
                if (result.isSuccess) {
                    it.copy(exportRunning = false, exportProgress = 1f, exportMessage = "Listo: Music/ProAudioRack_Processed")
                } else {
                    val e = result.exceptionOrNull()
                    val msg = if (e is OfflineDspExporter.Cancelled) "Exportación cancelada" else "Error: ${e?.message ?: "desconocido"}"
                    it.copy(exportRunning = false, exportProgress = 0f, exportMessage = msg)
                }
            }
        }
    }

    fun cancelExport() {
        cancelFlag.set(true)
    }

    override fun onCleared() {
        cancelFlag.set(true)
        app.calibration.stop()
        super.onCleared()
    }
}
