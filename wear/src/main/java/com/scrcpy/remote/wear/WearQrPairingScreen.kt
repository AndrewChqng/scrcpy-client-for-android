package com.scrcpy.remote.wear

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.FocusRequester
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.scrcpy.remote.adb.AdbPairingState
import com.scrcpy.remote.adb.AdbQrCode
import com.scrcpy.remote.adb.AdbQrPairing

@Composable
internal fun WearQrPairingScreen(
    pairingState: AdbPairingState,
    onStartQrPairing: (AdbQrPairing) -> Unit,
    onBack: () -> Unit,
) {
    val listState = rememberScalingLazyListState()
    var pairing by remember { mutableStateOf(AdbQrCode.generate()) }
    val matrix = remember(pairing) {
        QRCodeWriter().encode(AdbQrCode.format(pairing), BarcodeFormat.QR_CODE, 0, 0)
    }

    LaunchedEffect(pairing) {
        onStartQrPairing(pairing)
    }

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
            item {
                ListHeader { Text("Pair via QR") }
            }
            item {
                Box(
                    modifier = Modifier
                        .size(136.dp)
                        .background(Color.White, RoundedCornerShape(10.dp))
                        .padding(8.dp),
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val cols = matrix.width
                        val rows = matrix.height
                        if (cols > 0 && rows > 0) {
                            val cellW = size.width / cols
                            val cellH = size.height / rows
                            for (y in 0 until rows) {
                                for (x in 0 until cols) {
                                    if (matrix[x, y]) {
                                        drawRect(
                                            color = Color.Black,
                                            topLeft = Offset(x * cellW, y * cellH),
                                            size = Size(cellW + 0.5f, cellH + 0.5f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                val (statusText, statusColor) = when (pairingState) {
                    AdbPairingState.Idle, AdbPairingState.Pairing ->
                        "Scan from Wireless Debugging" to MaterialTheme.colors.onSurfaceVariant
                    is AdbPairingState.Success ->
                        pairingState.message to MaterialTheme.colors.primary
                    is AdbPairingState.Failure ->
                        pairingState.message to MaterialTheme.colors.error
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.caption2,
                    color = statusColor,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            item {
                CompactChip(
                    onClick = { pairing = AdbQrCode.generate() },
                    label = { Text("New QR") },
                    colors = ChipDefaults.secondaryChipColors(),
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
