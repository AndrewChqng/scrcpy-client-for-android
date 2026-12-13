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

@Composable
internal fun LongPressWearChip(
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
internal fun WearStepSliderOverlay(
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

