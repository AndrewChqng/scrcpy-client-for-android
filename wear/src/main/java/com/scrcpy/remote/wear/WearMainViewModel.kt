package com.scrcpy.remote.wear

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scrcpy.remote.adb.AdbDeviceConnection
import com.scrcpy.remote.adb.LanAdbService
import com.scrcpy.remote.adb.NsdAdbBrowser
import com.scrcpy.remote.data.DeviceIcon
import com.scrcpy.remote.data.DeviceRepository
import com.scrcpy.remote.data.SavedDevice
import com.scrcpy.remote.data.sameEndpoint
import com.scrcpy.remote.scrcpy.VideoCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface WearPairingState {
    data object Idle : WearPairingState
    data object Pairing : WearPairingState
    data object Success : WearPairingState
    data class Failure(val message: String) : WearPairingState
}

sealed interface WearProbeState {
    data object Idle : WearProbeState
    data class Probing(val status: String) : WearProbeState
    data class Ready(val request: WearConnectRequest, val result: DeviceProbeResult) : WearProbeState
    data class Failed(val request: WearConnectRequest, val message: String) : WearProbeState
}

class WearMainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = DeviceRepository.get(application)
    private val browser = NsdAdbBrowser(application)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val savedDevices: StateFlow<List<SavedDevice>> = repository.devices
    val discoveredServices: StateFlow<List<LanAdbService>> = browser.services

    private val _pairedPhone = MutableStateFlow<PairedPhoneNode?>(null)
    val pairedPhone: StateFlow<PairedPhoneNode?> = _pairedPhone.asStateFlow()

    private val _streamConfig = MutableStateFlow(loadStreamConfig())
    val streamConfig: StateFlow<WearStreamConfig> = _streamConfig.asStateFlow()

    private val _pairingState = MutableStateFlow<WearPairingState>(WearPairingState.Idle)
    val pairingState: StateFlow<WearPairingState> = _pairingState.asStateFlow()
    private var pairingJob: Job? = null

    private val _probeState = MutableStateFlow<WearProbeState>(WearProbeState.Idle)
    val probeState: StateFlow<WearProbeState> = _probeState.asStateFlow()
    private var probeJob: Job? = null

    fun startDiscovery() {
        browser.start()
        refreshPairedPhone()
    }

    fun refreshPairedPhone() {
        viewModelScope.launch {
            _pairedPhone.value = WearDataLayerTransport.findPairedPhone(getApplication())
        }
    }

    fun stopDiscovery() = browser.stop()

    fun cycleResolution() = updateStreamConfig { it.nextResolution() }

    fun setResolution(maxSize: Int) = updateStreamConfig {
        it.copy(maxSize = maxSize.coerceIn(640, 1600))
    }

    fun cycleBitrate() = updateStreamConfig { it.nextBitrate() }

    fun setBitrateKbps(kbps: Int) = updateStreamConfig {
        it.copy(bitRateKbps = kbps.coerceIn(100, 16_000))
    }

    fun cycleFps() = updateStreamConfig { it.nextFps() }

    fun setFps(fps: Int) = updateStreamConfig {
        it.copy(maxFps = fps.coerceIn(15, 60))
    }

    fun cycleCodec() = updateStreamConfig { it.nextCodec() }

    fun setCodec(codec: VideoCodec) = updateStreamConfig { it.copy(videoCodec = codec) }

    fun cycleDisplayMode() = updateStreamConfig { it.nextDisplayMode() }

    fun toggleLowBandwidthMode() = updateStreamConfig { it.toggleLowBandwidthMode() }

    fun applyBluetoothPreset(probeResult: DeviceProbeResult? = null) {
        val useH265 = if (probeResult != null) {
            probeResult.codecs.any { it.codec == VideoCodec.H265 && it.phoneHwEncoder && it.watchHwDecoder }
        } else {
            WearMirrorDefaults.hasHardwareDecoder(VideoCodec.H265)
        }
        val preferred = if (useH265) VideoCodec.H265 else VideoCodec.H264
        updateStreamConfig { it.withBluetoothPreset(preferred) }
    }

    fun resetStreamConfig() = updateStreamConfig { WearStreamConfig() }

    private fun updateStreamConfig(transform: (WearStreamConfig) -> WearStreamConfig) {
        val next = transform(_streamConfig.value)
        _streamConfig.value = next
        prefs.edit()
            .putInt(KEY_MAX_SIZE, next.maxSize)
            .putInt(KEY_BITRATE_KBPS, next.bitRateKbps)
            .putInt(KEY_MAX_FPS, next.maxFps)
            .putString(KEY_VIDEO_CODEC, next.videoCodec.name)
            .putString(KEY_DISPLAY_MODE, next.displayMode.name)
            .putBoolean(KEY_LOW_BANDWIDTH, next.lowBandwidthMode)
            .apply()
    }

    fun saveOrFindDevice(name: String, host: String, port: Int): SavedDevice {
        val cleanHost = host.trim()
        val existing = savedDevices.value.firstOrNull { sameEndpoint(it.host, it.port, cleanHost, port) }
        if (existing != null) return existing
        val cleanName = name.trim().ifEmpty { cleanHost }
        val device = SavedDevice(
            name = cleanName,
            host = cleanHost,
            port = port,
            avatarIcon = DeviceIcon.PHONE,
        )
        repository.saveDevice(device)
        return device
    }

    fun deleteDevice(id: String) {
        repository.deleteDevice(id)
    }

    fun pairDevice(host: String, port: Int, code: String) {
        val cleanHost = host.trim()
        val cleanCode = code.trim()
        if (cleanHost.isEmpty() || port !in 1..65535 || cleanCode.isEmpty()) {
            _pairingState.value = WearPairingState.Failure("Enter host, port, and pairing code.")
            return
        }
        pairingJob?.cancel()
        _pairingState.value = WearPairingState.Pairing
        pairingJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = AdbDeviceConnection.create(getApplication())
                    conn.use { it.pair(cleanHost, port, cleanCode) }
                }
            }
            _pairingState.value = result.fold(
                onSuccess = { ok ->
                    if (ok) WearPairingState.Success
                    else WearPairingState.Failure("Pairing was rejected.")
                },
                onFailure = { err ->
                    WearPairingState.Failure(err.message ?: "Pairing failed.")
                },
            )
        }
    }

    fun resetPairingState() {
        pairingJob?.cancel()
        _pairingState.value = WearPairingState.Idle
    }

    fun startProbe(request: WearConnectRequest) {
        probeJob?.cancel()
        _probeState.value = WearProbeState.Probing("Connecting…")
        probeJob = viewModelScope.launch {
            val outcome = runCatching {
                WearDeviceProber.probe(getApplication(), request) { status ->
                    _probeState.value = WearProbeState.Probing(status)
                }
            }
            outcome.fold(
                onSuccess = { result ->
                    val availableCodecs = result.codecs.map { it.codec }
                    val current = _streamConfig.value
                    var updated = current
                    if (current.videoCodec !in availableCodecs && availableCodecs.isNotEmpty()) {
                        val preferred = result.codecs.firstOrNull { it.phoneHwEncoder && it.watchHwDecoder }?.codec
                            ?: availableCodecs.first()
                        updated = updated.copy(videoCodec = preferred)
                    }
                    val maxDim = maxOf(result.phoneWidth, result.phoneHeight)
                    if (maxDim >= 640 && updated.maxSize > maxDim) {
                        val capped = WearStreamConfig.RESOLUTION_SLIDER_STEPS.lastOrNull { it <= maxDim } ?: 640
                        updated = updated.copy(maxSize = capped)
                    }
                    if (updated != current) {
                        updateStreamConfig { updated }
                    }
                    _probeState.value = WearProbeState.Ready(request, result)
                },
                onFailure = { err ->
                    _probeState.value = WearProbeState.Failed(
                        request,
                        err.message?.takeIf { it.isNotBlank() } ?: "Could not reach device",
                    )
                },
            )
        }
    }

    fun clearProbe() {
        probeJob?.cancel()
        _probeState.value = WearProbeState.Idle
    }

    override fun onCleared() {
        browser.stop()
        super.onCleared()
    }

    private fun loadStreamConfig(): WearStreamConfig {
        val maxSize = prefs.getInt(KEY_MAX_SIZE, WearStreamConfig.DEFAULT_MAX_SIZE)
            .takeIf { it in 640..1600 } ?: WearStreamConfig.DEFAULT_MAX_SIZE
        val bitRateKbps = if (prefs.contains(KEY_BITRATE_KBPS)) {
            prefs.getInt(KEY_BITRATE_KBPS, WearStreamConfig.DEFAULT_BITRATE_KBPS)
                .takeIf { it in 100..16_000 } ?: WearStreamConfig.DEFAULT_BITRATE_KBPS
        } else {
            val legacyMbps = prefs.getInt(KEY_BITRATE_MBPS_LEGACY, 2)
            (legacyMbps * 1000).coerceIn(100, 16_000)
        }
        val maxFps = prefs.getInt(KEY_MAX_FPS, WearStreamConfig.DEFAULT_MAX_FPS)
            .takeIf { it in 15..60 } ?: WearStreamConfig.DEFAULT_MAX_FPS
        val codecName = prefs.getString(KEY_VIDEO_CODEC, null)
        val codec = WearStreamConfig.CODEC_OPTIONS.firstOrNull { it.name == codecName }
            ?: WearStreamConfig.DEFAULT_VIDEO_CODEC
        val modeName = prefs.getString(KEY_DISPLAY_MODE, null)
        val displayMode = WearDisplayMode.entries.firstOrNull { it.name == modeName }
            ?: WearDisplayMode.NATIVE
        val lowBandwidthMode = prefs.getBoolean(KEY_LOW_BANDWIDTH, false)
        return WearStreamConfig(maxSize, bitRateKbps, maxFps, codec, displayMode, lowBandwidthMode)
    }

    private companion object {
        const val PREFS_NAME = "wear_mirror_prefs"
        const val KEY_MAX_SIZE = "max_size"
        const val KEY_BITRATE_KBPS = "bitrate_kbps"
        const val KEY_BITRATE_MBPS_LEGACY = "bitrate_mbps"
        const val KEY_MAX_FPS = "max_fps"
        const val KEY_VIDEO_CODEC = "video_codec"
        const val KEY_DISPLAY_MODE = "display_mode"
        const val KEY_LOW_BANDWIDTH = "low_bandwidth_mode"
    }
}
