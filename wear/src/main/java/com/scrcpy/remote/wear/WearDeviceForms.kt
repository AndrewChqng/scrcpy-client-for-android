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

@Composable
internal fun WearAddDeviceScreen(
    onConnect: (name: String, host: String, port: Int) -> Unit,
    onBack: () -> Unit,
) {
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(WearMirrorDefaults.DEFAULT_ADB_PORT.toString()) }
    var name by remember { mutableStateOf("") }
    val listState = rememberScalingLazyListState()
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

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
            item { ListHeader { Text(stringResource(R.string.add_device)) } }
            item { WearField("Host (IP)", host, { host = it }, KeyboardType.Uri) }
            item { WearField("Port", port, { port = it.filter(Char::isDigit) }, KeyboardType.Number) }
            item { WearField("Name (optional)", name, { name = it }, KeyboardType.Text) }
            item {
                val parsedPort = port.toIntOrNull()?.takeIf { it in 1..65535 }
                val valid = host.trim().isNotEmpty() && parsedPort != null
                CompactChip(
                    onClick = { if (valid && parsedPort != null) onConnect(name, host.trim(), parsedPort) },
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
internal fun WearPairDeviceScreen(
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
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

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
                    onClick = { if (valid && parsedPort != null) onPair(host.trim(), parsedPort, code) },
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
internal fun WearField(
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

