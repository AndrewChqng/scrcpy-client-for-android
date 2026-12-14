package com.scrcpy.remote.wear

import com.scrcpy.remote.adb.AdbPairingState
import com.scrcpy.remote.scrcpy.ScrcpyCodecs
import com.scrcpy.remote.scrcpy.ScrcpyDeepLinks
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.InlineSlider
import androidx.wear.compose.material.InlineSliderDefaults
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.scrcpy.remote.adb.AdbServiceKind
import com.scrcpy.remote.adb.LanAdbService
import com.scrcpy.remote.data.SavedDevice

internal sealed interface WearScreen {
    data object Home : WearScreen
    data object AddDevice : WearScreen
    data class PairDevice(val initialHost: String = "", val initialPort: String = "") : WearScreen
    data object QrPair : WearScreen
    data object StreamSettings : WearScreen
    data class DeviceCheck(val request: WearConnectRequest) : WearScreen
}

class WearMainActivity : ComponentActivity() {
    private val viewModel: WearMainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)

        setContent {
            MaterialTheme {
                var screen by remember { mutableStateOf<WearScreen>(WearScreen.Home) }
                LaunchedEffect(pendingDeepLink) {
                    val req = pendingDeepLink ?: return@LaunchedEffect
                    pendingDeepLink = null
                    viewModel.startProbe(req)
                    screen = WearScreen.DeviceCheck(req)
                }
                BackHandler(enabled = screen != WearScreen.Home) {
                    when (screen) {
                        is WearScreen.DeviceCheck -> viewModel.clearProbe()
                        is WearScreen.PairDevice, WearScreen.QrPair -> viewModel.resetPairingState()
                        else -> Unit
                    }
                    screen = WearScreen.Home
                }
                val savedDevices by viewModel.savedDevices.collectAsState()
                val discovered by viewModel.discoveredServices.collectAsState()
                val pairedPhone by viewModel.pairedPhone.collectAsState()
                val streamConfig by viewModel.streamConfig.collectAsState()
                val pairingState by viewModel.pairingState.collectAsState()
                val probeState by viewModel.probeState.collectAsState()

                fun beginProbe(req: WearConnectRequest) {
                    viewModel.startProbe(req)
                    screen = WearScreen.DeviceCheck(req)
                }

                LaunchedEffect(Unit) {
                    if (intent?.getBooleanExtra(EXTRA_AUTO_CONNECT_LAST, false) == true) {
                        intent.removeExtra(EXTRA_AUTO_CONNECT_LAST)
                        viewModel.loadLastDevice()?.let { last ->
                            launchMirror(
                                host = last.host,
                                port = last.port,
                                deviceId = last.deviceId,
                                deviceName = last.deviceName,
                                streamConfig = streamConfig,
                                directCompanion = last.directCompanion,
                                wearNodeId = last.wearNodeId,
                            )
                        }
                    }
                }

                when (val current = screen) {
                    WearScreen.Home -> WearHomeScreen(
                        pairedPhone = pairedPhone,
                        savedDevices = savedDevices,
                        discovered = discovered,
                        streamConfig = streamConfig,
                        onConnectPairedPhone = { phone ->
                            beginProbe(
                                WearConnectRequest(
                                    host = "wear-datalayer",
                                    port = 0,
                                    deviceId = null,
                                    deviceName = phone.displayName,
                                    directCompanion = true,
                                    wearNodeId = phone.id,
                                ),
                            )
                        },
                        onConnectSaved = { device ->
                            beginProbe(
                                WearConnectRequest(
                                    host = device.host,
                                    port = device.port,
                                    deviceId = device.id,
                                    deviceName = device.name,
                                    directCompanion = false,
                                ),
                            )
                        },
                        onDeleteSaved = { device -> viewModel.deleteDevice(device.id) },
                        onConnectDiscovered = { service ->
                            if (service.kind == AdbServiceKind.COMPANION) {
                                beginProbe(
                                    WearConnectRequest(
                                        host = service.host,
                                        port = service.port,
                                        deviceId = null,
                                        deviceName = service.serviceName,
                                        directCompanion = true,
                                    ),
                                )
                            } else {
                                val saved = viewModel.saveOrFindDevice(service.serviceName, service.host, service.port)
                                beginProbe(
                                    WearConnectRequest(
                                        host = saved.host,
                                        port = saved.port,
                                        deviceId = saved.id,
                                        deviceName = saved.name,
                                        directCompanion = false,
                                    ),
                                )
                            }
                        },
                        onPairDiscovered = { service ->
                            viewModel.resetPairingState()
                            screen = WearScreen.PairDevice(service.host, service.port.toString())
                        },
                        onOpenAdd = { screen = WearScreen.AddDevice },
                        onOpenPair = {
                            viewModel.resetPairingState()
                            screen = WearScreen.PairDevice()
                        },
                        onOpenQrPair = {
                            viewModel.resetPairingState()
                            screen = WearScreen.QrPair
                        },
                        onOpenStreamSettings = { screen = WearScreen.StreamSettings },
                        onCycleDisplayMode = { viewModel.cycleDisplayMode() },
                    )

                    WearScreen.AddDevice -> WearAddDeviceScreen(
                        onConnect = { name, host, port ->
                            val saved = viewModel.saveOrFindDevice(name, host, port)
                            beginProbe(
                                WearConnectRequest(
                                    host = saved.host,
                                    port = saved.port,
                                    deviceId = saved.id,
                                    deviceName = saved.name,
                                    directCompanion = false,
                                ),
                            )
                        },
                        onBack = { screen = WearScreen.Home },
                    )

                    is WearScreen.PairDevice -> WearPairDeviceScreen(
                        initialHost = current.initialHost,
                        initialPort = current.initialPort,
                        pairingState = pairingState,
                        onPair = { host, port, code -> viewModel.pairDevice(host, port, code) },
                        onBack = {
                            viewModel.resetPairingState()
                            screen = WearScreen.Home
                        },
                    )

                    WearScreen.QrPair -> WearQrPairingScreen(
                        pairingState = pairingState,
                        onStartQrPairing = { viewModel.pairWithQr(it) },
                        onBack = {
                            viewModel.resetPairingState()
                            screen = WearScreen.Home
                        },
                    )

                    WearScreen.StreamSettings -> WearStreamSettingsScreen(
                        config = streamConfig,
                        onCycleResolution = { viewModel.cycleResolution() },
                        onSetResolution = { viewModel.setResolution(it) },
                        onCycleBitrate = { viewModel.cycleBitrate() },
                        onSetBitrateKbps = { viewModel.setBitrateKbps(it) },
                        onCycleFps = { viewModel.cycleFps() },
                        onSetFps = { viewModel.setFps(it) },
                        onCycleCodec = { viewModel.cycleCodec() },
                        onSetCodec = { viewModel.setCodec(it) },
                        onCycleDisplayMode = { viewModel.cycleDisplayMode() },
                        onApplyBluetoothPreset = { viewModel.applyBluetoothPreset() },
                        onToggleLowBandwidthMode = { viewModel.toggleLowBandwidthMode() },
                        onResetDefaults = { viewModel.resetStreamConfig() },
                        onBack = { screen = WearScreen.Home },
                        viewModel = viewModel,
                    )

                    is WearScreen.DeviceCheck -> WearDeviceCheckScreen(
                        request = current.request,
                        probeState = probeState,
                        config = streamConfig,
                        onRetry = { viewModel.startProbe(current.request) },
                        onCycleResolution = { viewModel.cycleResolution() },
                        onSetResolution = { viewModel.setResolution(it) },
                        onCycleBitrate = { viewModel.cycleBitrate() },
                        onSetBitrateKbps = { viewModel.setBitrateKbps(it) },
                        onCycleFps = { viewModel.cycleFps() },
                        onSetFps = { viewModel.setFps(it) },
                        onCycleCodec = { viewModel.cycleCodec() },
                        onSetCodec = { viewModel.setCodec(it) },
                        onCycleDisplayMode = { viewModel.cycleDisplayMode() },
                        onApplyBluetoothPreset = { viewModel.applyBluetoothPreset(it) },
                        onToggleLowBandwidthMode = { viewModel.toggleLowBandwidthMode() },
                        onResetDefaults = { viewModel.resetStreamConfig() },
                        viewModel = viewModel,
                        onConfirmConnect = { result ->
                            viewModel.clearProbe()
                            screen = WearScreen.Home
                            launchMirror(
                                host = current.request.host,
                                port = current.request.port,
                                deviceId = current.request.deviceId,
                                deviceName = result.deviceName,
                                streamConfig = streamConfig,
                                directCompanion = current.request.directCompanion,
                                wearNodeId = current.request.wearNodeId,
                                phoneWidth = result.phoneWidth,
                                phoneHeight = result.phoneHeight,
                            )
                        },
                        onBack = {
                            viewModel.clearProbe()
                            screen = WearScreen.Home
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        viewModel.startDiscovery()
    }

    override fun onStop() {
        viewModel.stopDiscovery()
        super.onStop()
    }

    private var pendingDeepLink by mutableStateOf<WearConnectRequest?>(null)

    private fun handleIntent(intent: Intent?) {
        val target = ScrcpyDeepLinks.parse(intent?.data?.toString()) ?: return
        pendingDeepLink = WearConnectRequest(
            host = target.host,
            port = target.port,
            deviceId = null,
            deviceName = target.host,
            directCompanion = target.direct,
        )
    }

    private fun launchMirror(
        host: String,
        port: Int,
        deviceId: String?,
        deviceName: String,
        streamConfig: WearStreamConfig,
        directCompanion: Boolean,
        wearNodeId: String? = null,
        phoneWidth: Int = 0,
        phoneHeight: Int = 0,
    ) {
        viewModel.saveLastDevice(host, port, deviceId, deviceName, directCompanion, wearNodeId)
        startActivity(
            WearMirrorActivity.createIntent(
                context = this,
                host = host,
                port = port,
                deviceId = deviceId,
                deviceName = deviceName,
                streamConfig = streamConfig,
                directCompanion = directCompanion,
                wearNodeId = wearNodeId,
                phoneWidth = phoneWidth,
                phoneHeight = phoneHeight,
            ),
        )
    }

    companion object {
        const val EXTRA_AUTO_CONNECT_LAST = "auto_connect_last"
    }
}

