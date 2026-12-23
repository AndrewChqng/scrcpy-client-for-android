package com.scrcpy.remote.wear

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.wear.tiles.TileService
import com.scrcpy.remote.adb.AdbPairingController
import com.scrcpy.remote.adb.AdbPairingState
import com.scrcpy.remote.adb.AdbQrPairing
import com.scrcpy.remote.adb.LanAdbService
import com.scrcpy.remote.adb.NsdAdbBrowser
import com.scrcpy.remote.data.DeviceIcon
import com.scrcpy.remote.data.DeviceRepository
import com.scrcpy.remote.data.SavedDevice
import com.scrcpy.remote.data.sameEndpoint
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.ScrcpyCodecs
import com.scrcpy.remote.scrcpy.VideoCodec
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface WearProbeState {
    data object Idle : WearProbeState
    data class Probing(val status: String) : WearProbeState
    data class Ready(val request: WearConnectRequest, val result: DeviceProbeResult) : WearProbeState
    data class Failed(
        val request: WearConnectRequest,
        val message: String,
        val details: String? = null,
    ) : WearProbeState
}

class WearMainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = DeviceRepository.get(application)
    private val browser = NsdAdbBrowser(application)
    private val pairingController = AdbPairingController(application, browser, viewModelScope)
    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val savedDevices: StateFlow<List<SavedDevice>> = repository.devices
    val discoveredServices: StateFlow<List<LanAdbService>> = browser.services

    private val _pairedPhone = MutableStateFlow<PairedPhoneNode?>(null)
    val pairedPhone: StateFlow<PairedPhoneNode?> = _pairedPhone.asStateFlow()

    private val _streamConfig = MutableStateFlow(loadStreamConfig())
    val streamConfig: StateFlow<WearStreamConfig> = _streamConfig.asStateFlow()

    val pairingState: StateFlow<AdbPairingState> = pairingController.state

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
        it.copy(maxSize = if (maxSize == 0) 0 else maxSize.coerceIn(240, 2560))
    }

    fun cycleBitrate() = updateStreamConfig { it.nextBitrate() }

    fun setBitrateKbps(kbps: Int) = updateStreamConfig {
        it.copy(bitRateKbps = kbps.coerceIn(50, 30_000))
    }

    fun cycleFps() = updateStreamConfig { it.nextFps() }

    fun setFps(fps: Int) = updateStreamConfig {
        it.copy(maxFps = fps.coerceIn(5, 120))
    }

    fun cycleCodec() = updateStreamConfig { it.nextCodec() }

    fun setCodec(codec: VideoCodec) = updateStreamConfig { it.copy(videoCodec = codec) }

    fun cycleDisplayMode() = updateStreamConfig { it.nextDisplayMode() }

    fun toggleLowBandwidthMode() = updateStreamConfig { it.toggleLowBandwidthMode() }

    fun toggleTurnScreenOff() = updateStreamConfig { it.copy(turnScreenOff = !it.turnScreenOff) }

    fun togglePowerOffOnClose() = updateStreamConfig { it.copy(powerOffOnClose = !it.powerOffOnClose) }

    fun toggleStayAwake() = updateStreamConfig { it.copy(stayAwake = !it.stayAwake) }
    fun toggleKeepActive() = updateStreamConfig { it.copy(keepActive = !it.keepActive) }

    fun toggleShowTouches() = updateStreamConfig { it.copy(showTouches = !it.showTouches) }

    fun toggleAudioEnabled() = updateStreamConfig { it.copy(audioEnabled = !it.audioEnabled) }

    fun toggleViewOnly() = updateStreamConfig { it.copy(viewOnly = !it.viewOnly) }

    fun toggleClipboardAutosync() = updateStreamConfig { it.copy(clipboardAutosync = !it.clipboardAutosync) }

    fun cycleOrientationLock() = updateStreamConfig { it.nextOrientationLock() }

    fun cycleCropMode() = updateStreamConfig { it.nextCropMode() }

    fun cycleCameraMode() = updateStreamConfig { it.nextCameraMode() }

    fun cycleTransportMode() = updateStreamConfig { it.nextTransportMode() }

    fun cycleIFrameInterval() = updateStreamConfig { it.nextIFrameInterval() }

    fun toggleCbrMode() = updateStreamConfig { it.copy(cbrMode = !it.cbrMode, lowBandwidthMode = !it.cbrMode) }

    fun toggleAdaptiveBitrate() = updateStreamConfig { it.copy(adaptiveBitrate = !it.adaptiveBitrate) }

    fun applyBluetoothPreset(probeResult: DeviceProbeResult? = null) {
        val useH265 = if (probeResult != null) {
            probeResult.codecs.any { it.codec == VideoCodec.H265 && it.phoneHwEncoder && it.watchHwDecoder }
        } else {
            ScrcpyCodecs.hasHardwareDecoder(VideoCodec.H265)
        }
        val preferred = if (useH265) VideoCodec.H265 else VideoCodec.H264
        updateStreamConfig { it.withBluetoothPreset(preferred) }
    }

    fun resetStreamConfig() = updateStreamConfig { WearStreamConfig() }

    private fun updateStreamConfig(transform: (WearStreamConfig) -> WearStreamConfig) {
        val next = transform(_streamConfig.value)
        _streamConfig.value = next
        prefs.edit().putString(KEY_CONFIG_JSON, next.toJson()).apply()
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
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            repository.saveDevice(device)
        }
        return device
    }

    fun deleteDevice(id: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            repository.deleteDevice(id)
        }
    }

    fun pairDevice(host: String, port: Int, code: String) {
        pairingController.pair(host.trim(), port, code.trim())
    }

    fun resetPairingState() = pairingController.reset()

    fun pairWithQr(qr: AdbQrPairing) = pairingController.pairWithQr(qr)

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
                        err.stackTraceToString().take(2000),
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
        prefs.getString(KEY_CONFIG_JSON, null)?.let(::parseWearStreamConfig)?.let { return it }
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

    fun saveLastDevice(
        host: String,
        port: Int,
        deviceId: String?,
        deviceName: String,
        directCompanion: Boolean,
        wearNodeId: String?,
    ) {
        prefs.edit()
            .putString(KEY_LAST_HOST, host)
            .putInt(KEY_LAST_PORT, port)
            .putString(KEY_LAST_DEVICE_ID, deviceId)
            .putString(KEY_LAST_DEVICE_NAME, deviceName)
            .putBoolean(KEY_LAST_DIRECT, directCompanion)
            .putString(KEY_LAST_WEAR_NODE, wearNodeId)
            .apply()
        runCatching {
            TileService.getUpdater(getApplication()).requestUpdate(LastDeviceTileService::class.java)
        }
    }

    fun loadLastDevice(): WearConnectRequest? {
        val host = prefs.getString(KEY_LAST_HOST, null)?.takeIf { it.isNotBlank() } ?: return null
        val port = prefs.getInt(KEY_LAST_PORT, DirectBridgeProtocol.DEFAULT_PORT)
        val deviceId = prefs.getString(KEY_LAST_DEVICE_ID, null)
        val deviceName = prefs.getString(KEY_LAST_DEVICE_NAME, null)?.takeIf { it.isNotBlank() } ?: host
        val directCompanion = prefs.getBoolean(KEY_LAST_DIRECT, false)
        val wearNodeId = prefs.getString(KEY_LAST_WEAR_NODE, null)?.takeIf { it.isNotBlank() }
        return WearConnectRequest(
            host = host,
            port = port,
            deviceId = deviceId,
            deviceName = deviceName,
            directCompanion = directCompanion,
            wearNodeId = wearNodeId,
        )
    }

    internal companion object {
        const val PREFS_NAME = "wear_mirror_prefs"
        const val KEY_CONFIG_JSON = "stream_config_json"
        const val KEY_LAST_HOST = "last_device_host"
        const val KEY_LAST_PORT = "last_device_port"
        const val KEY_LAST_DEVICE_ID = "last_device_id"
        const val KEY_LAST_DEVICE_NAME = "last_device_name"
        const val KEY_LAST_DIRECT = "last_device_direct"
        const val KEY_LAST_WEAR_NODE = "last_device_wear_node"
        const val KEY_MAX_SIZE = "max_size"
        const val KEY_BITRATE_KBPS = "bitrate_kbps"
        const val KEY_BITRATE_MBPS_LEGACY = "bitrate_mbps"
        const val KEY_MAX_FPS = "max_fps"
        const val KEY_VIDEO_CODEC = "video_codec"
        const val KEY_DISPLAY_MODE = "display_mode"
        const val KEY_LOW_BANDWIDTH = "low_bandwidth_mode"
    }
}
