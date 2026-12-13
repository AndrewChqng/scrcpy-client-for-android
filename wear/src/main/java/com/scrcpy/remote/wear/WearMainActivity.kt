package com.scrcpy.remote.wear

import com.scrcpy.remote.adb.AdbPairingState
import com.scrcpy.remote.scrcpy.ScrcpyCodecs
import com.scrcpy.remote.scrcpy.ScrcpyDeepLinks
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhotoSizeSelectLarge
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoSettings
import androidx.compose.material.icons.filled.Wifi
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

private sealed interface WearScreen {
    data object Home : WearScreen
    data object AddDevice : WearScreen
    data class PairDevice(val initialHost: String = "", val initialPort: String = "") : WearScreen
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

    private fun handleIntent(intent: Intent?) {
        val target = ScrcpyDeepLinks.parse(intent?.data?.toString()) ?: return
        launchMirror(
            host = target.host,
            port = target.port,
            deviceId = null,
            deviceName = target.host,
            streamConfig = viewModel.streamConfig.value,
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
    ) {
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
            ),
        )
    }
}

@Composable
private fun WearHomeScreen(
    pairedPhone: PairedPhoneNode?,
    savedDevices: List<SavedDevice>,
    discovered: List<LanAdbService>,
    streamConfig: WearStreamConfig,
    onConnectPairedPhone: (PairedPhoneNode) -> Unit,
    onConnectSaved: (SavedDevice) -> Unit,
    onDeleteSaved: (SavedDevice) -> Unit,
    onConnectDiscovered: (LanAdbService) -> Unit,
    onPairDiscovered: (LanAdbService) -> Unit,
    onOpenAdd: () -> Unit,
    onOpenPair: () -> Unit,
    onOpenStreamSettings: () -> Unit,
    onCycleDisplayMode: () -> Unit,
) {
    val listState = rememberScalingLazyListState()
    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize().background(Color.Black),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (pairedPhone != null) {
                item {
                    ListHeader { Text("Paired Phone") }
                }
                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onConnectPairedPhone(pairedPhone) },
                        label = { Text(pairedPhone.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = { Text("Data Layer (Wi-Fi / BT)", maxLines = 1) },
                        icon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null) },
                        colors = ChipDefaults.primaryChipColors(),
                    )
                }
            }
            item {
                ListHeader { Text(stringResource(R.string.saved_devices)) }
            }
            if (savedDevices.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.no_devices),
                        style = MaterialTheme.typography.caption2,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            } else {
                items(savedDevices, key = { it.id }) { device ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Chip(
                            modifier = Modifier.weight(1f),
                            onClick = { onConnectSaved(device) },
                            label = { Text(device.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            secondaryLabel = { Text(device.address, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            icon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null) },
                            colors = ChipDefaults.primaryChipColors(),
                        )
                        Button(
                            onClick = { onDeleteSaved(device) },
                            modifier = Modifier.size(36.dp),
                            colors = ButtonDefaults.secondaryButtonColors(),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            item {
                ListHeader { Text(stringResource(R.string.nearby_devices)) }
            }
            if (discovered.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.scanning_lan),
                        style = MaterialTheme.typography.caption2,
                        color = MaterialTheme.colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            } else {
                items(discovered, key = { "${it.kind.name}:${it.host}:${it.port}" }) { svc ->
                    val isPair = svc.kind == AdbServiceKind.PAIRING
                    val isCompanion = svc.kind == AdbServiceKind.COMPANION
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { if (isPair) onPairDiscovered(svc) else onConnectDiscovered(svc) },
                        label = {
                            Text(
                                text = when {
                                    isCompanion -> "Host: ${svc.serviceName}"
                                    isPair -> "Pair: ${svc.serviceName}"
                                    else -> svc.serviceName
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        secondaryLabel = {
                            Text(
                                text = if (isCompanion) "${svc.host}:${svc.port} (No pairing)" else "${svc.host}:${svc.port}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        icon = {
                            Icon(
                                when {
                                    isCompanion -> Icons.Default.PhoneAndroid
                                    isPair -> Icons.Default.Link
                                    else -> Icons.Default.Wifi
                                },
                                contentDescription = null,
                            )
                        },
                        colors = if (isCompanion) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                    )
                }
            }

            item {
                ListHeader { Text(stringResource(R.string.actions_header)) }
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenAdd,
                    label = { Text(stringResource(R.string.add_device)) },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenPair,
                    label = { Text(stringResource(R.string.pair_device)) },
                    icon = { Icon(Icons.Default.Link, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onCycleDisplayMode,
                    label = { Text("Screen Ratio") },
                    secondaryLabel = { Text(streamConfig.displayMode.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = { Icon(Icons.Default.AspectRatio, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenStreamSettings,
                    label = { Text("Stream Settings") },
                    secondaryLabel = { Text(streamConfig.summary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
    }
}

private enum class SliderTarget { RESOLUTION, BITRATE, FPS }

@Composable
private fun WearDeviceCheckScreen(
    request: WearConnectRequest,
    probeState: WearProbeState,
    config: WearStreamConfig,
    onRetry: () -> Unit,
    onCycleResolution: () -> Unit,
    onSetResolution: (Int) -> Unit,
    onCycleBitrate: () -> Unit,
    onSetBitrateKbps: (Int) -> Unit,
    onCycleFps: () -> Unit,
    onSetFps: (Int) -> Unit,
    onCycleCodec: () -> Unit,
    onSetCodec: (com.scrcpy.remote.scrcpy.VideoCodec) -> Unit,
    onCycleDisplayMode: () -> Unit,
    onApplyBluetoothPreset: (DeviceProbeResult) -> Unit,
    onToggleLowBandwidthMode: () -> Unit,
    onResetDefaults: () -> Unit,
    onConfirmConnect: (DeviceProbeResult) -> Unit,
    onBack: () -> Unit,
) {
    when (probeState) {
        WearProbeState.Idle, is WearProbeState.Probing -> {
            val status = (probeState as? WearProbeState.Probing)?.status ?: "Checking ${request.deviceName}…"
            Column(
                modifier = Modifier.fillMaxSize().background(Color.Black).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(10.dp))
                Text(
                    text = status,
                    style = MaterialTheme.typography.caption1,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                CompactChip(
                    onClick = onBack,
                    label = { Text(stringResource(R.string.back_action)) },
                )
            }
        }

        is WearProbeState.Failed -> {
            Column(
                modifier = Modifier.fillMaxSize().background(Color.Black).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = probeState.message,
                    style = MaterialTheme.typography.caption2,
                    color = Color(0xFFE57373),
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactChip(onClick = onRetry, label = { Text(stringResource(R.string.retry_action)) })
                    CompactChip(onClick = onBack, label = { Text(stringResource(R.string.back_action)) })
                }
            }
        }

        is WearProbeState.Ready -> {
            WearStreamSettingsScreen(
                config = config,
                probeResult = probeState.result,
                onCycleResolution = onCycleResolution,
                onSetResolution = onSetResolution,
                onCycleBitrate = onCycleBitrate,
                onSetBitrateKbps = onSetBitrateKbps,
                onCycleFps = onCycleFps,
                onSetFps = onSetFps,
                onCycleCodec = onCycleCodec,
                onSetCodec = onSetCodec,
                onCycleDisplayMode = onCycleDisplayMode,
                onApplyBluetoothPreset = { onApplyBluetoothPreset(probeState.result) },
                onToggleLowBandwidthMode = onToggleLowBandwidthMode,
                onResetDefaults = onResetDefaults,
                onConfirmConnect = { onConfirmConnect(probeState.result) },
                onBack = onBack,
            )
        }
    }
}

@Composable
private fun WearStreamSettingsScreen(
    config: WearStreamConfig,
    probeResult: DeviceProbeResult? = null,
    onCycleResolution: () -> Unit,
    onSetResolution: (Int) -> Unit,
    onCycleBitrate: () -> Unit,
    onSetBitrateKbps: (Int) -> Unit,
    onCycleFps: () -> Unit,
    onSetFps: (Int) -> Unit,
    onCycleCodec: () -> Unit,
    onSetCodec: (com.scrcpy.remote.scrcpy.VideoCodec) -> Unit,
    onCycleDisplayMode: () -> Unit,
    onApplyBluetoothPreset: () -> Unit,
    onToggleLowBandwidthMode: () -> Unit,
    onResetDefaults: () -> Unit,
    onConfirmConnect: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    val listState = rememberScalingLazyListState()
    var sliderTarget by remember { mutableStateOf<SliderTarget?>(null) }
    val maxPhoneDim = probeResult?.let { maxOf(it.phoneWidth, it.phoneHeight) }?.takeIf { it >= 640 }
    val resOptions = remember(maxPhoneDim) {
        if (maxPhoneDim == null) WearStreamConfig.RESOLUTION_OPTIONS
        else WearStreamConfig.RESOLUTION_OPTIONS.filter { it <= maxPhoneDim }.ifEmpty { listOf(640) }
    }
    val resSliderSteps = remember(maxPhoneDim) {
        if (maxPhoneDim == null) WearStreamConfig.RESOLUTION_SLIDER_STEPS
        else WearStreamConfig.RESOLUTION_SLIDER_STEPS.filter { it <= maxPhoneDim }.ifEmpty { listOf(640) }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Scaffold(
            timeText = { TimeText() },
            positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
        ) {
            ScalingLazyColumn(
                modifier = Modifier.fillMaxSize().background(Color.Black),
                state = listState,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item {
                    ListHeader {
                        Text(
                            text = if (probeResult != null) {
                                "${probeResult.deviceName} · ${probeResult.transportLabel}"
                            } else {
                                "Stream Settings"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (probeResult != null && probeResult.phoneWidth > 0 && probeResult.phoneHeight > 0) {
                    item {
                        Text(
                            text = "Phone ${probeResult.phoneWidth}×${probeResult.phoneHeight} · Hold & drag to adjust",
                            style = MaterialTheme.typography.caption3,
                            color = MaterialTheme.colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                } else {
                    item {
                        Text(
                            text = "Tap to cycle · Hold & drag to adjust",
                            style = MaterialTheme.typography.caption3,
                            color = MaterialTheme.colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                if (onConfirmConnect != null) {
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = onConfirmConnect,
                            label = { Text(stringResource(R.string.connect_action)) },
                            secondaryLabel = { Text(config.summary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            icon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null) },
                            colors = ChipDefaults.primaryChipColors(),
                        )
                    }
                }
                item {
                    LongPressWearChip(
                        label = "Sent Resolution",
                        secondaryLabel = "${config.maxSize}p (no audio)",
                        icon = Icons.Default.PhotoSizeSelectLarge,
                        steps = resSliderSteps,
                        currentValue = config.maxSize,
                        onClick = {
                            if (maxPhoneDim == null) {
                                onCycleResolution()
                            } else {
                                val idx = resOptions.indexOfFirst { it > config.maxSize }
                                onSetResolution(if (idx >= 0) resOptions[idx] else resOptions.first())
                            }
                        },
                        onValueChange = onSetResolution,
                        onDragStart = { sliderTarget = SliderTarget.RESOLUTION },
                        onDragEnd = { didDrag -> if (didDrag) sliderTarget = null },
                    )
                }
                item {
                    LongPressWearChip(
                        label = "Bitrate",
                        secondaryLabel = WearStreamConfig.formatBitrateKbps(config.bitRateKbps),
                        icon = Icons.Default.Speed,
                        steps = WearStreamConfig.BITRATE_SLIDER_STEPS,
                        currentValue = config.bitRateKbps,
                        onClick = onCycleBitrate,
                        onValueChange = onSetBitrateKbps,
                        onDragStart = { sliderTarget = SliderTarget.BITRATE },
                        onDragEnd = { didDrag -> if (didDrag) sliderTarget = null },
                    )
                }
                item {
                    LongPressWearChip(
                        label = "Max FPS",
                        secondaryLabel = "${config.maxFps} fps",
                        icon = Icons.Default.VideoSettings,
                        steps = WearStreamConfig.FPS_SLIDER_STEPS,
                        currentValue = config.maxFps,
                        onClick = onCycleFps,
                        onValueChange = onSetFps,
                        onDragStart = { sliderTarget = SliderTarget.FPS },
                        onDragEnd = { didDrag -> if (didDrag) sliderTarget = null },
                    )
                }
                item {
                    val probedCodec = probeResult?.codecs?.firstOrNull { it.codec == config.videoCodec }
                    val watchHw = probedCodec?.watchHwDecoder ?: remember(config.videoCodec) {
                        ScrcpyCodecs.hasHardwareDecoder(config.videoCodec)
                    }
                    val codecDetail = if (probedCodec != null) {
                        "${config.videoCodec.label} · P:${if (probedCodec.phoneHwEncoder) "HW" else "SW"} W:${if (watchHw) "HW" else "SW"}"
                    } else {
                        "${config.videoCodec.label} · ${if (watchHw) "HW decode" else "SW decode"}"
                    }
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val available = probeResult?.codecs?.map { it.codec }
                            if (available.isNullOrEmpty()) {
                                onCycleCodec()
                            } else {
                                val idx = available.indexOf(config.videoCodec)
                                onSetCodec(available[(idx + 1) % available.size])
                            }
                        },
                        label = { Text("Video Codec") },
                        secondaryLabel = { Text(codecDetail, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                        colors = ChipDefaults.secondaryChipColors(),
                    )
                }
                item {
                    val ratioDetail = formatDisplayModeDetail(config.displayMode, probeResult)
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onCycleDisplayMode,
                        label = { Text("Screen Ratio") },
                        secondaryLabel = { Text(ratioDetail, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        icon = { Icon(Icons.Default.AspectRatio, contentDescription = null) },
                        colors = ChipDefaults.secondaryChipColors(),
                    )
                }
                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onApplyBluetoothPreset,
                        label = { Text("Bluetooth Preset") },
                        secondaryLabel = {
                            Text(
                                text = if (config.lowBandwidthMode) {
                                    "Active · 640p · 600k · 20fps"
                                } else {
                                    "640p · 600k · 20fps · CBR"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        icon = { Icon(Icons.Default.Speed, contentDescription = null) },
                        colors = if (config.lowBandwidthMode) {
                            ChipDefaults.primaryChipColors()
                        } else {
                            ChipDefaults.secondaryChipColors()
                        },
                    )
                }
                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onToggleLowBandwidthMode,
                        label = { Text("BT Encoder Tuning") },
                        secondaryLabel = {
                            Text(
                                text = if (config.lowBandwidthMode) "On (CBR · low-latency)" else "Off (default)",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        icon = { Icon(Icons.Default.Tune, contentDescription = null) },
                        colors = ChipDefaults.secondaryChipColors(),
                    )
                }
                item {
                    CompactChip(
                        onClick = onResetDefaults,
                        label = { Text("Reset Defaults") },
                        colors = ChipDefaults.secondaryChipColors(),
                    )
                }
                item {
                    CompactChip(
                        onClick = onBack,
                        label = { Text(stringResource(R.string.back_action)) },
                        colors = if (onConfirmConnect == null) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                    )
                }
            }
        }

        val activeTarget = sliderTarget
        if (activeTarget != null) {
            when (activeTarget) {
                SliderTarget.RESOLUTION -> WearStepSliderOverlay(
                    title = "Sent Resolution",
                    steps = resSliderSteps,
                    currentValue = config.maxSize,
                    formatValue = { "${it}p" },
                    onValueChange = onSetResolution,
                    onDismiss = { sliderTarget = null },
                )

                SliderTarget.BITRATE -> WearStepSliderOverlay(
                    title = "Bitrate",
                    steps = WearStreamConfig.BITRATE_SLIDER_STEPS,
                    currentValue = config.bitRateKbps,
                    formatValue = WearStreamConfig::formatBitrateKbps,
                    onValueChange = onSetBitrateKbps,
                    onDismiss = { sliderTarget = null },
                )

                SliderTarget.FPS -> WearStepSliderOverlay(
                    title = "Max FPS",
                    steps = WearStreamConfig.FPS_SLIDER_STEPS,
                    currentValue = config.maxFps,
                    formatValue = { "$it fps" },
                    onValueChange = onSetFps,
                    onDismiss = { sliderTarget = null },
                )
            }
        }
    }
}

private fun formatDisplayModeDetail(mode: WearDisplayMode, probeResult: DeviceProbeResult?): String {
    if (probeResult == null || probeResult.phoneWidth <= 0 || probeResult.phoneHeight <= 0) {
        return mode.label
    }
    val w = minOf(probeResult.phoneWidth, probeResult.phoneHeight)
    val h = maxOf(probeResult.phoneWidth, probeResult.phoneHeight)
    return when (mode) {
        WearDisplayMode.NATIVE -> "${mode.label} (${w}×${h})"
        WearDisplayMode.SQUARE -> "${mode.label} (${w}×${w})"
        WearDisplayMode.COMPACT -> "${mode.label} (${w}×${(w * 4 / 3).coerceAtMost(h)})"
    }
}

@Composable
private fun LongPressWearChip(
    label: String,
    secondaryLabel: String,
    icon: ImageVector,
    steps: List<Int>,
    currentValue: Int,
    onClick: () -> Unit,
    onValueChange: (Int) -> Unit,
    onDragStart: () -> Unit,
    onDragEnd: (didDrag: Boolean) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val viewConfig = LocalViewConfiguration.current
    val latestSteps by rememberUpdatedState(steps)
    val latestValue by rememberUpdatedState(currentValue)
    val latestOnClick by rememberUpdatedState(onClick)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(Color(0xFF202124))
            .pointerInput(Unit) {
                val touchSlop = viewConfig.touchSlop
                val longPressTimeoutMs = viewConfig.longPressTimeoutMillis
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var lastPos = down.position
                    var movedBeforeLongPress = false
                    var liftedBeforeLongPress = false

                    val timedOut = withTimeoutOrNull(longPressTimeoutMs) {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                liftedBeforeLongPress = true
                                break
                            }
                            lastPos = change.position
                            if ((lastPos - down.position).getDistance() > touchSlop) {
                                movedBeforeLongPress = true
                                break
                            }
                        }
                    } == null

                    if (liftedBeforeLongPress && !movedBeforeLongPress) {
                        latestOnClick()
                        return@awaitEachGesture
                    }
                    if (!timedOut || movedBeforeLongPress) {
                        return@awaitEachGesture
                    }

                    val activeSteps = latestSteps
                    if (activeSteps.isEmpty()) return@awaitEachGesture
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val startIndex = activeSteps.indices.minByOrNull {
                        kotlin.math.abs(activeSteps[it] - latestValue)
                    } ?: 0
                    var lastIdx = startIndex
                    var didDrag = false
                    val anchorX = lastPos.x
                    val insetPx = 20.dp.toPx()
                    val usableWidth = (size.width - 2f * insetPx).coerceAtLeast(1f)

                    latestOnDragStart()
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            change.consume()
                            if (!didDrag && kotlin.math.abs(change.position.x - anchorX) > touchSlop) {
                                didDrag = true
                            }
                            if (didDrag) {
                                val fraction = ((change.position.x - insetPx) / usableWidth).coerceIn(0f, 1f)
                                val targetIdx = kotlin.math.round(fraction * activeSteps.lastIndex).toInt()
                                    .coerceIn(0, activeSteps.lastIndex)
                                if (targetIdx != lastIdx) {
                                    lastIdx = targetIdx
                                    latestOnValueChange(activeSteps[targetIdx])
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                        }
                    } finally {
                        latestOnDragEnd(didDrag)
                    }
                }
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.button,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = secondaryLabel,
                style = MaterialTheme.typography.caption2,
                color = MaterialTheme.colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WearStepSliderOverlay(
    title: String,
    steps: List<Int>,
    currentValue: Int,
    formatValue: (Int) -> String,
    onValueChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val nearestIndex = remember(steps, currentValue) {
        steps.indices.minByOrNull { kotlin.math.abs(steps[it] - currentValue) } ?: 0
    }
    val latestSteps by rememberUpdatedState(steps)
    val latestNearestIndex by rememberUpdatedState(nearestIndex)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val haptic = LocalHapticFeedback.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.94f))
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .focusRequester(focusRequester)
            .focusable()
            .pointerInput(Unit) {
                val insetPx = 24.dp.toPx()
                val usableWidth = (size.width - 2f * insetPx).coerceAtLeast(1f)
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val curSteps = latestSteps
                        if (curSteps.isEmpty()) return@detectHorizontalDragGestures
                        val fraction = ((change.position.x - insetPx) / usableWidth).coerceIn(0f, 1f)
                        val nextIdx = kotlin.math.round(fraction * curSteps.lastIndex).toInt()
                            .coerceIn(0, curSteps.lastIndex)
                        if (nextIdx != latestNearestIndex) {
                            latestOnValueChange(curSteps[nextIdx])
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                )
            }
            .onRotaryScrollEvent { event ->
                val delta = if (event.verticalScrollPixels > 0f) -1 else 1
                val nextIdx = (nearestIndex + delta).coerceIn(0, steps.lastIndex)
                if (nextIdx != nearestIndex) onValueChange(steps[nextIdx])
                true
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.caption1,
            color = MaterialTheme.colors.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = formatValue(steps[nearestIndex]),
            style = MaterialTheme.typography.title2,
            color = Color.White,
        )
        Spacer(Modifier.height(10.dp))
        InlineSlider(
            value = nearestIndex,
            onValueChange = { idx -> onValueChange(steps[idx.coerceIn(0, steps.lastIndex)]) },
            valueProgression = 0..steps.lastIndex,
            increaseIcon = { Icon(Icons.Default.Add, contentDescription = "Increase") },
            decreaseIcon = { Icon(Icons.Default.Remove, contentDescription = "Decrease") },
            colors = InlineSliderDefaults.colors(),
        )
        Spacer(Modifier.height(10.dp))
        CompactChip(
            onClick = onDismiss,
            label = { Text("Done") },
            colors = ChipDefaults.primaryChipColors(),
        )
    }
}

@Composable
private fun WearAddDeviceScreen(
    onConnect: (name: String, host: String, port: Int) -> Unit,
    onBack: () -> Unit,
) {
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(WearMirrorDefaults.DEFAULT_ADB_PORT.toString()) }
    var name by remember { mutableStateOf("") }
    val listState = rememberScalingLazyListState()

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize().background(Color.Black),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item { ListHeader { Text(stringResource(R.string.add_device)) } }
            item { WearField("Host (IP)", host, { host = it }, KeyboardType.Uri) }
            item { WearField("Port", port, { port = it.filter(Char::isDigit) }, KeyboardType.Number) }
            item { WearField("Name (optional)", name, { name = it }, KeyboardType.Text) }
            item {
                val parsedPort = port.toIntOrNull()?.takeIf { it in 1..65535 }
                val valid = host.trim().isNotEmpty() && parsedPort != null
                CompactChip(
                    onClick = { if (valid) onConnect(name, host.trim(), parsedPort!!) },
                    enabled = valid,
                    label = { Text(stringResource(R.string.connect_action)) },
                    colors = ChipDefaults.primaryChipColors(),
                )
            }
            item {
                CompactChip(
                    onClick = onBack,
                    label = { Text(stringResource(R.string.back_action)) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
    }
}

@Composable
private fun WearPairDeviceScreen(
    initialHost: String,
    initialPort: String,
    pairingState: AdbPairingState,
    onPair: (host: String, port: Int, code: String) -> Unit,
    onBack: () -> Unit,
) {
    var host by remember(initialHost) { mutableStateOf(initialHost) }
    var port by remember(initialPort) { mutableStateOf(initialPort) }
    var code by remember { mutableStateOf("") }
    val listState = rememberScalingLazyListState()

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize().background(Color.Black),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item { ListHeader { Text(stringResource(R.string.pair_device)) } }
            item { WearField("Host (IP)", host, { host = it }, KeyboardType.Uri) }
            item { WearField("Pairing Port", port, { port = it.filter(Char::isDigit) }, KeyboardType.Number) }
            item { WearField("6-digit Code", code, { code = it.filter(Char::isDigit).take(6) }, KeyboardType.Number) }

            when (pairingState) {
                AdbPairingState.Idle -> Unit
                AdbPairingState.Pairing -> item {
                    Text(stringResource(R.string.pairing_in_progress), style = MaterialTheme.typography.caption2)
                }
                is AdbPairingState.Success -> item {
                    Text(
                        pairingState.message,
                        style = MaterialTheme.typography.caption2,
                        color = Color(0xFF81C784),
                        textAlign = TextAlign.Center,
                    )
                }
                is AdbPairingState.Failure -> item {
                    Text(
                        pairingState.message,
                        style = MaterialTheme.typography.caption2,
                        color = Color(0xFFE57373),
                        textAlign = TextAlign.Center,
                    )
                }
            }

            item {
                val parsedPort = port.toIntOrNull()?.takeIf { it in 1..65535 }
                val busy = pairingState is AdbPairingState.Pairing
                val valid = !busy && host.trim().isNotEmpty() && parsedPort != null && code.length == 6
                CompactChip(
                    onClick = { if (valid) onPair(host.trim(), parsedPort!!, code) },
                    enabled = valid,
                    label = { Text(stringResource(R.string.pair_action)) },
                    colors = ChipDefaults.primaryChipColors(),
                )
            }
            item {
                CompactChip(
                    onClick = onBack,
                    label = { Text(stringResource(R.string.back_action)) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
    }
}

@Composable
private fun WearField(
    hint: String,
    value: String,
    onValueChange: (String) -> Unit,
    keyboardType: KeyboardType,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(hint, style = MaterialTheme.typography.caption3, color = MaterialTheme.colors.onSurfaceVariant)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF202124), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
