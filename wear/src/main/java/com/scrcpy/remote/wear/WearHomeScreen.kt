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
internal fun WearHomeScreen(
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
    onOpenQrPair: () -> Unit,
    onOpenStreamSettings: () -> Unit,
    onCycleDisplayMode: () -> Unit,
) {
    val listState = rememberScalingLazyListState()
    var pendingDelete by remember { mutableStateOf<SavedDevice?>(null) }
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
                        icon = { Icon(WearIcons.PhoneAndroid, contentDescription = null) },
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
                            icon = { Icon(WearIcons.PhoneAndroid, contentDescription = null) },
                            colors = ChipDefaults.primaryChipColors(),
                        )
                        Button(
                            onClick = { pendingDelete = device },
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
                                    isCompanion -> WearIcons.PhoneAndroid
                                    isPair -> WearIcons.Link
                                    else -> WearIcons.Wifi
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
                    icon = { Icon(WearIcons.Link, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenQrPair,
                    label = { Text("Pair via QR") },
                    icon = { Icon(WearIcons.Apps, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onCycleDisplayMode,
                    label = { Text("Screen Ratio") },
                    secondaryLabel = { Text(streamConfig.displayMode.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = { Icon(WearIcons.AspectRatio, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
            item {
                Chip(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenStreamSettings,
                    label = { Text("Stream Settings") },
                    secondaryLabel = { Text(streamConfig.summary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    icon = { Icon(WearIcons.Tune, contentDescription = null) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
        pendingDelete?.let { target ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.92f))
                    .padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "Remove ${target.name}?",
                    style = MaterialTheme.typography.title3,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactChip(
                        onClick = { pendingDelete = null },
                        label = { Text("Cancel") },
                        colors = ChipDefaults.secondaryChipColors(),
                    )
                    CompactChip(
                        onClick = {
                            onDeleteSaved(target)
                            pendingDelete = null
                        },
                        label = { Text("Delete") },
                        colors = ChipDefaults.primaryChipColors(),
                    )
                }
            }
        }
    }
}

