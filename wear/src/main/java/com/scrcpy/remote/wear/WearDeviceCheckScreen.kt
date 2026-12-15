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
import androidx.compose.foundation.verticalScroll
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

@Composable
internal fun WearDeviceCheckScreen(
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
    viewModel: WearMainViewModel? = null,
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
            var showDetails by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .padding(16.dp)
                    .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = if (showDetails && !probeState.details.isNullOrBlank()) {
                        "${probeState.message}\n\n${probeState.details}"
                    } else {
                        probeState.message
                    },
                    style = MaterialTheme.typography.caption2,
                    color = Color(0xFFE57373),
                    textAlign = if (showDetails) TextAlign.Start else TextAlign.Center,
                    maxLines = if (showDetails) Int.MAX_VALUE else 4,
                    overflow = if (showDetails) TextOverflow.Clip else TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactChip(onClick = onRetry, label = { Text(stringResource(R.string.retry_action)) })
                    if (!probeState.details.isNullOrBlank()) {
                        CompactChip(
                            onClick = { showDetails = !showDetails },
                            label = { Text(if (showDetails) "Less" else "Details") },
                        )
                    }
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
                viewModel = viewModel,
            )
        }
    }
}

