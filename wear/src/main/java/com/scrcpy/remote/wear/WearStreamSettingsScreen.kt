package com.scrcpy.remote.wear

import com.scrcpy.remote.adb.AdbPairingState
import com.scrcpy.remote.scrcpy.ScrcpyCodecs
import com.scrcpy.remote.scrcpy.ScrcpyDeepLinks
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.compose.BackHandler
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
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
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

internal enum class SliderTarget { RESOLUTION, BITRATE, FPS }

@Composable
internal fun WearStreamSettingsScreen(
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
    viewModel: WearMainViewModel? = null,
) {
    val listState = rememberScalingLazyListState()
    var sliderTarget by remember { mutableStateOf<SliderTarget?>(null) }
    BackHandler(enabled = sliderTarget != null) { sliderTarget = null }
    val maxPhoneDim = probeResult?.let { maxOf(it.phoneWidth, it.phoneHeight) }?.takeIf { it >= 640 }
    val resOptions = remember(maxPhoneDim) {
        if (maxPhoneDim == null) WearStreamConfig.RESOLUTION_OPTIONS
        else WearStreamConfig.RESOLUTION_OPTIONS.filter { it <= maxPhoneDim }.ifEmpty { listOf(640) }
    }
    val resSliderSteps = remember(maxPhoneDim) {
        if (maxPhoneDim == null) WearStreamConfig.RESOLUTION_SLIDER_STEPS
        else WearStreamConfig.RESOLUTION_SLIDER_STEPS.filter { it <= maxPhoneDim }.ifEmpty { listOf(640) }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(sliderTarget) {
        if (sliderTarget == null) focusRequester.requestFocus()
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Scaffold(
            timeText = { TimeText() },
            positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
        ) {
            ScalingLazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .rotaryScrollable(
                        behavior = RotaryScrollableDefaults.behavior(scrollableState = listState),
                        focusRequester = focusRequester,
                    ),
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
                            icon = { Icon(WearIcons.PhoneAndroid, contentDescription = null) },
                            colors = ChipDefaults.primaryChipColors(),
                        )
                    }
                }
                item {
                    LongPressWearChip(
                        label = "Sent Resolution",
                        secondaryLabel = "${WearStreamConfig.formatResolution(config.maxSize)} (${if (config.audioEnabled) "audio" else "no audio"})",
                        icon = WearIcons.PhotoSizeSelectLarge,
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
                        icon = WearIcons.Speed,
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
                        icon = WearIcons.VideoSettings,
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
                        icon = { Icon(WearIcons.Tune, contentDescription = null) },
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
                        icon = { Icon(WearIcons.AspectRatio, contentDescription = null) },
                        colors = ChipDefaults.secondaryChipColors(),
                    )
                }
                if (viewModel != null) {
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.cycleTransportMode() },
                            label = { Text("Transport") },
                            secondaryLabel = {
                                Text(
                                    text = config.transportMode.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            icon = { Icon(WearIcons.Wifi, contentDescription = null) },
                            colors = if (config.transportMode != WearTransportMode.AUTO) {
                                ChipDefaults.primaryChipColors()
                            } else {
                                ChipDefaults.secondaryChipColors()
                            },
                        )
                    }
                }
                item {
                    Chip(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onApplyBluetoothPreset,
                        label = { Text("Bluetooth Preset") },
                        secondaryLabel = {
                            Text(
                                text = if (config.lowBandwidthMode) {
                                    "Active · 480p · 600k · 20fps"
                                } else {
                                    "480p · 600k · 20fps · CBR"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        icon = { Icon(WearIcons.Speed, contentDescription = null) },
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
                                text = if (config.lowBandwidthMode) "On (CBR · low-latency · adaptive)" else "Off (default)",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        icon = { Icon(WearIcons.Tune, contentDescription = null) },
                        colors = ChipDefaults.secondaryChipColors(),
                    )
                }
                if (viewModel != null) {
                    item { ListHeader { Text("Display & Input") } }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.cycleOrientationLock() },
                            label = { Text("Orientation") },
                            secondaryLabel = { Text(config.orientationLock.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            icon = { Icon(WearIcons.AspectRatio, contentDescription = null) },
                            colors = ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.cycleCropMode() },
                            label = { Text("Crop") },
                            secondaryLabel = { Text(config.cropMode.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            icon = { Icon(WearIcons.PhotoSizeSelectLarge, contentDescription = null) },
                            colors = ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.toggleTurnScreenOff() },
                            label = { Text("Phone Screen Off") },
                            secondaryLabel = { Text(if (config.turnScreenOff) "On (keep phone dark)" else "Off") },
                            icon = { Icon(WearIcons.PhoneAndroid, contentDescription = null) },
                            colors = if (config.turnScreenOff) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.togglePowerOffOnClose() },
                            label = { Text("Lock on Close") },
                            secondaryLabel = { Text(if (config.powerOffOnClose) "On" else "Off") },
                            icon = { Icon(WearIcons.PowerSettingsNew, contentDescription = null) },
                            colors = if (config.powerOffOnClose) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.toggleStayAwake() },
                            label = { Text("Stay Awake") },
                            secondaryLabel = { Text(if (config.stayAwake) "On" else "Off") },
                            icon = { Icon(WearIcons.PhoneAndroid, contentDescription = null) },
                            colors = if (config.stayAwake) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.toggleKeepActive() },
                            label = { Text("Keep Active") },
                            secondaryLabel = { Text(if (config.keepActive) "On" else "Off") },
                            icon = { Icon(WearIcons.PhoneAndroid, contentDescription = null) },
                            colors = if (config.keepActive) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.toggleShowTouches() },
                            label = { Text("Show Touches") },
                            secondaryLabel = { Text(if (config.showTouches) "On" else "Off") },
                            icon = { Icon(WearIcons.Mouse, contentDescription = null) },
                            colors = if (config.showTouches) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.toggleViewOnly() },
                            label = { Text("View Only") },
                            secondaryLabel = { Text(if (config.viewOnly) "On (no touch)" else "Off (touch enabled)") },
                            icon = { Icon(WearIcons.ZoomIn, contentDescription = null) },
                            colors = if (config.viewOnly) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.toggleClipboardAutosync() },
                            label = { Text("Clipboard Sync") },
                            secondaryLabel = { Text(if (config.clipboardAutosync) "On" else "Off") },
                            icon = { Icon(WearIcons.Link, contentDescription = null) },
                            colors = if (config.clipboardAutosync) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item { ListHeader { Text("Media & Source") } }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.cycleCameraMode() },
                            label = { Text("Video Source") },
                            secondaryLabel = { Text(config.cameraMode.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            icon = { Icon(WearIcons.VideoSettings, contentDescription = null) },
                            colors = if (config.cameraMode != WearCameraMode.SCREEN) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.toggleAudioEnabled() },
                            label = { Text("Audio (ADB)") },
                            secondaryLabel = { Text(if (config.audioEnabled) "On" else "Off") },
                            icon = { Icon(WearIcons.Tune, contentDescription = null) },
                            colors = if (config.audioEnabled) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item { ListHeader { Text("Encoder Tuning") } }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.toggleCbrMode() },
                            label = { Text("CBR Low-Latency") },
                            secondaryLabel = { Text(if (config.cbrMode) "On" else "Off") },
                            icon = { Icon(WearIcons.Speed, contentDescription = null) },
                            colors = if (config.cbrMode) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.cycleIFrameInterval() },
                            label = { Text("I-Frame Interval") },
                            secondaryLabel = { Text("${config.iFrameIntervalSec}s") },
                            icon = { Icon(WearIcons.Tune, contentDescription = null) },
                            colors = ChipDefaults.secondaryChipColors(),
                        )
                    }
                    item {
                        Chip(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { viewModel.toggleAdaptiveBitrate() },
                            label = { Text("Adaptive Bitrate") },
                            secondaryLabel = { Text(if (config.adaptiveBitrate) "On (auto step-down)" else "Off") },
                            icon = { Icon(WearIcons.Speed, contentDescription = null) },
                            colors = if (config.adaptiveBitrate) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                        )
                    }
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
                    formatValue = WearStreamConfig::formatResolution,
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

internal fun formatDisplayModeDetail(mode: WearDisplayMode, probeResult: DeviceProbeResult?): String {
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

