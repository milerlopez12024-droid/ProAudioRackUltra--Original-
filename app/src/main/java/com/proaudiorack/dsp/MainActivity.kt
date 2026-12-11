package com.proaudiorack.dsp

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.proaudiorack.dsp.capture.ShizukuAudioCaptureManager
import com.proaudiorack.dsp.engine.OutputRoute
import com.proaudiorack.dsp.engine.RackDspEngine
import com.proaudiorack.dsp.player.CalibrationGenerator
import com.proaudiorack.dsp.player.LocalMusicPlayer
import com.proaudiorack.dsp.ui.AudioRackScreen
import com.proaudiorack.dsp.ui.ProAudioRackTheme
import com.proaudiorack.dsp.ui.RackViewModel

/** Aplicación: un único motor DSP compartido por reproductor, captura y generador. */
class RackApp : Application() {
    lateinit var engine: RackDspEngine
        private set
    lateinit var player: LocalMusicPlayer
        private set
    lateinit var shizuku: ShizukuAudioCaptureManager
        private set
    lateinit var calibration: CalibrationGenerator
        private set

    override fun onCreate() {
        super.onCreate()
        engine = RackDspEngine(48000)
        player = LocalMusicPlayer(this, engine)
        shizuku = ShizukuAudioCaptureManager(this, engine)
        calibration = CalibrationGenerator(engine)
        shizuku.register()
    }
}

class MainActivity : ComponentActivity() {

    private val vm: RackViewModel by viewModels()
    private lateinit var audioManager: AudioManager

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshRoute()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.rescanMusic()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        requestRuntimePermissions()

        setContent {
            val ui by vm.state.collectAsStateWithLifecycle()
            LaunchedEffect(ui.alwaysOn) {
                if (ui.alwaysOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            ProAudioRackTheme(skin = ui.skin) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ui.skin.palette.bg)
                        .systemBarsPadding()
                ) {
                    AudioRackScreen(vm = vm)
                }
            }
        }

        audioManager.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        refreshRoute()
    }

    private fun requestRuntimePermissions() {
        val wanted = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33) {
            wanted.add(Manifest.permission.READ_MEDIA_AUDIO)
            wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            wanted.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        wanted.add(Manifest.permission.RECORD_AUDIO)
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            vm.rescanMusic()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun refreshRoute() {
        val outs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        var route = OutputRoute.SPEAKER
        var rank = 0
        for (d in outs) {
            val r: Pair<OutputRoute, Int>? = when (d.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> OutputRoute.BLUETOOTH_A2DP to 4
                AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> OutputRoute.USB_DAC to 3
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> OutputRoute.WIRED_JACK to 2
                else -> null
            }
            if (r != null && r.second > rank) {
                route = r.first
                rank = r.second
            }
        }
        vm.onRouteChanged(route)
    }

    override fun onDestroy() {
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        super.onDestroy()
    }
}
