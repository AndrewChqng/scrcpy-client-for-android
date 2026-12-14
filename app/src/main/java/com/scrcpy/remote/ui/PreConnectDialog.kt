package com.scrcpy.remote.ui

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.scrcpy.remote.data.MirrorSettings
import com.scrcpy.remote.data.SavedDevice
import com.scrcpy.remote.scrcpy.AdbDeviceProbeResult
import com.scrcpy.remote.scrcpy.VideoCodec
import com.scrcpy.remote.scrcpy.isHardware
import com.scrcpy.remote.scrcpy.probeAdbDevice
import com.scrcpy.remote.scrcpy.toVideoCodec
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PreConnectDialog(
    device: SavedDevice,
    initialSettings: MirrorSettings,
    onDismiss: () -> Unit,
    onConnect: (MirrorSettings) -> Unit,
) {
    val context = LocalContext.current
    var retryCount by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Connecting…") }
    var probeError by remember { mutableStateOf<String?>(null) }
    var probeResult by remember { mutableStateOf<AdbDeviceProbeResult?>(null) }
    var edited by remember(device.id, initialSettings) { mutableStateOf(initialSettings) }

    LaunchedEffect(device.id, retryCount) {
        probeResult = null
        probeError = null
        statusText = "Connecting to ${device.host}:${device.port}…"
        try {
            probeResult = probeAdbDevice(
                context = context,
                host = device.host,
                port = device.port,
                fallbackName = device.name,
                onStatus = { statusText = it },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            probeError = e.message ?: "Failed to query device capabilities"
        }
    }

    val result = probeResult
    when {
        probeError != null -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Device check failed") },
                text = { Text(probeError.orEmpty()) },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { retryCount++ }) { Text("Retry") }
                        Button(onClick = { onConnect(edited) }) { Text("Connect anyway") }
                    }
                },
            )
        }

        result == null -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Checking ${device.name}") },
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(statusText, style = MaterialTheme.typography.bodyMedium)
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                },
                confirmButton = {
                    TextButton(onClick = { onConnect(edited) }) { Text("Skip & Connect") }
                },
            )
        }

        else -> {
            val maxDim = maxOf(result.width, result.height).takeIf { it >= 240 } ?: 2560
            val hwCodecs = remember(result.encoders) {
                result.encoders.filter { it.isHardware() }.mapNotNull { it.toVideoCodec() }.toSet()
            }
            val localSupported = remember { VideoCodec.supported().toSet() }
            val codecOptions = remember(localSupported, hwCodecs, edited.videoCodec) {
                VideoCodec.entries.filter { it in localSupported || it in hwCodecs || it == edited.videoCodec }
            }
            val matchingEncoders = remember(result.encoders, edited.videoCodec) {
                result.encoders.filter { it.toVideoCodec() == edited.videoCodec }
            }

            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Connect to ${result.deviceModel}") },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 460.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                val sizeText = if (result.width > 0 && result.height > 0) "${result.width}×${result.height}" else "Unknown size"
                                val hwText = if (hwCodecs.isEmpty()) "Default encoders" else "HW: ${hwCodecs.joinToString { it.label }}"
                                Text("$sizeText · $hwText", style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        ResolutionSliderRow(
                            maxSize = edited.maxSize,
                            maxDim = maxDim,
                            enabled = true,
                            onChange = { edited = edited.copy(maxSize = it) },
                        )

                        BitrateSliderRow(
                            currentKbps = edited.effectiveVideoBitRateKbps,
                            enabled = true,
                            onChange = { kbps ->
                                edited = edited.copy(videoBitRateKbps = kbps, videoBitRateMbps = (kbps / 1000).coerceIn(1, 30))
                            },
                        )

                        FpsSliderRow(
                            maxFps = edited.maxFps,
                            enabled = true,
                            onChange = { edited = edited.copy(maxFps = it) },
                        )

                        Text("Video codec", style = MaterialTheme.typography.titleSmall)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (codec in codecOptions) {
                                val label = if (codec in hwCodecs) "${codec.label} HW" else codec.label
                                FilterChip(
                                    selected = edited.videoCodec == codec,
                                    onClick = {
                                        if (codec != edited.videoCodec) {
                                            edited = edited.copy(videoCodec = codec, videoEncoder = null)
                                        }
                                    },
                                    label = { Text(label) },
                                )
                            }
                        }

                        if (matchingEncoders.isNotEmpty()) {
                            Text("Video encoder", style = MaterialTheme.typography.titleSmall)
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilterChip(
                                    selected = edited.videoEncoder == null,
                                    onClick = { edited = edited.copy(videoEncoder = null) },
                                    label = { Text("Auto") },
                                )
                                for (enc in matchingEncoders) {
                                    val tag = if (enc.isHardware()) "HW" else "SW"
                                    FilterChip(
                                        selected = edited.videoEncoder == enc.name,
                                        onClick = { edited = edited.copy(videoEncoder = enc.name) },
                                        label = { Text("${enc.name} ($tag)") },
                                    )
                                }
                            }
                        }

                        SwitchRow("Forward audio", edited.audioEnabled, true) {
                            edited = edited.copy(audioEnabled = it)
                        }
                        SwitchRow("CBR low-latency mode", edited.cbrMode, true) {
                            edited = edited.copy(cbrMode = it)
                        }
                        SwitchRow("Turn screen off", edited.turnScreenOff, true) {
                            edited = edited.copy(turnScreenOff = it)
                        }
                        SwitchRow("View-only mode", edited.viewOnly, true) {
                            edited = edited.copy(viewOnly = it)
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                },
                confirmButton = {
                    Button(onClick = { onConnect(edited) }) { Text("Connect") }
                },
            )
        }
    }
}
