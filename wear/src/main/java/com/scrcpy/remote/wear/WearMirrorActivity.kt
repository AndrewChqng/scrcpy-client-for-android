package com.scrcpy.remote.wear

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.scrcpy.remote.scrcpy.VideoCodec
import com.scrcpy.remote.session.LatencyStats
import com.scrcpy.remote.session.MirrorUiState
import com.scrcpy.remote.session.MirrorViewModel
import com.scrcpy.remote.session.VideoFrameStats
import com.scrcpy.remote.ui.ScrcpyMirrorView

class WearMirrorActivity : ComponentActivity() {
    private val viewModel: MirrorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val host = intent.getStringExtra(EXTRA_HOST)?.takeIf { it.isNotBlank() }
        val port = intent.getIntExtra(EXTRA_PORT, WearMirrorDefaults.DEFAULT_ADB_PORT)
        val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID)
        val directCompanion = intent.getBooleanExtra(EXTRA_DIRECT_COMPANION, false)
        val wearNodeId = intent.getStringExtra(EXTRA_WEAR_NODE_ID)?.takeIf { it.isNotBlank() }
        val maxSize = intent.getIntExtra(EXTRA_MAX_SIZE, WearStreamConfig.DEFAULT_MAX_SIZE)
        val bitRateKbps = intent.getIntExtra(EXTRA_BITRATE_KBPS, WearStreamConfig.DEFAULT_BITRATE_KBPS)
        val maxFps = intent.getIntExtra(EXTRA_MAX_FPS, WearStreamConfig.DEFAULT_MAX_FPS)
        val codecName = intent.getStringExtra(EXTRA_VIDEO_CODEC)
        val videoCodec = WearStreamConfig.CODEC_OPTIONS.firstOrNull { it.name == codecName }
            ?: WearStreamConfig.DEFAULT_VIDEO_CODEC
        val displayModeName = intent.getStringExtra(EXTRA_DISPLAY_MODE)
        val displayMode = WearDisplayMode.entries.firstOrNull { it.name == displayModeName } ?: WearDisplayMode.NATIVE
        val lowBandwidthMode = intent.getBooleanExtra(EXTRA_LOW_BANDWIDTH, false)
        val streamConfig = WearStreamConfig(maxSize, bitRateKbps, maxFps, videoCodec, displayMode, lowBandwidthMode)

        if (host == null && wearNodeId == null) {
            finish()
            return
        }

        val settings = WearMirrorDefaults.toMirrorSettings(streamConfig)
        val options = WearMirrorDefaults.toScrcpyOptions(streamConfig)
        val wmSize = displayMode.physicalResize
        var transportLabel by mutableStateOf(
            when {
                wearNodeId != null -> "Data Layer"
                directCompanion -> "LAN"
                else -> "ADB"
            },
        )
        val customTransport = wearNodeId?.let { node ->
            WearDataLayerTransport.createHybridTransport(
                applicationContext,
                node,
                options,
                wmSize = wmSize,
                onTransportSelected = { transportLabel = it },
            )
        }
        viewModel.connect(
            host = host ?: "wear-datalayer",
            port = port,
            settings = settings,
            allowPortDiscovery = !directCompanion && wearNodeId == null,
            historyDeviceId = deviceId,
            directCompanion = directCompanion,
            wmSize = wmSize,
            videoBitRateKbps = streamConfig.bitRateKbps,
            videoCodecOptions = streamConfig.videoCodecOptions,
            customTransport = customTransport,
        )

        setContent {
            MaterialTheme {
                val state by viewModel.state.collectAsState()
                val inputState by viewModel.inputState.collectAsState()
                var showControls by remember { mutableStateOf(false) }
                var zoomLevel by remember { mutableFloatStateOf(1f) }
                var precisionCursor by remember { mutableStateOf(false) }
                var mirrorViewRef by remember { mutableStateOf<ScrcpyMirrorView?>(null) }
                val focusRequester = remember { FocusRequester() }

                val adaptive = streamConfig.lowBandwidthMode
                LaunchedEffect(showControls, adaptive) {
                    viewModel.setStatsWatched(showControls || adaptive)
                }
                DisposableEffect(Unit) {
                    onDispose { viewModel.setStatsWatched(false) }
                }
                if (adaptive) {
                    // Bluetooth / low-bandwidth tuning: step quality down while latency stays high.
                    LaunchedEffect(Unit) {
                        var highSince = 0L
                        viewModel.videoLatency.collect { latency ->
                            if (!latency.hasSamples || latency.p95Millis <= ADAPT_LATENCY_MS) {
                                highSince = 0L
                                return@collect
                            }
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (highSince == 0L) highSince = now
                            if (now - highSince >= ADAPT_SUSTAIN_MS && streamConfig.bitRateKbps > ADAPT_MIN_KBPS) {
                                relaunchWithLowerQuality(streamConfig, host, port, deviceId, wearNodeId, directCompanion)
                            }
                        }
                    }
                }

                LaunchedEffect(state) {
                    when (state) {
                        is MirrorUiState.Connected -> focusRequester.requestFocus()
                        MirrorUiState.Disconnected -> finish()
                        else -> Unit
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .focusRequester(focusRequester)
                        .focusable()
                        .onRotaryScrollEvent { event ->
                            val connected = state as? MirrorUiState.Connected ?: return@onRotaryScrollEvent false
                            if (zoomLevel > 1f) {
                                mirrorViewRef?.panBy(0f, -event.verticalScrollPixels)
                            } else {
                                val scrollV = (-event.verticalScrollPixels / 120f).coerceIn(-4f, 4f)
                                viewModel.sendScroll(
                                    x = connected.videoWidth / 2,
                                    y = connected.videoHeight / 2,
                                    horizontal = 0f,
                                    vertical = scrollV,
                                    screenWidth = connected.videoWidth,
                                    screenHeight = connected.videoHeight,
                                )
                            }
                            true
                        },
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            ScrcpyMirrorView(ctx).apply {
                                pinchToZoom = true
                                onZoomChanged = { zoomLevel = it }
                                surfaceHolder.addCallback(
                                    object : SurfaceHolder.Callback {
                                        override fun surfaceCreated(holder: SurfaceHolder) {
                                            viewModel.setSurface(holder.surface)
                                        }

                                        override fun surfaceChanged(
                                            holder: SurfaceHolder,
                                            format: Int,
                                            width: Int,
                                            height: Int,
                                        ) {
                                            viewModel.setSurface(holder.surface)
                                        }

                                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                                            viewModel.releaseSurface()
                                        }
                                    },
                                )
                                onTouch = { action, pointerId, x, y, pressure, w, h, rawX, rawY ->
                                    viewModel.sendTouch(action, pointerId, x, y, pressure, w, h, rawX, rawY)
                                }
                                onScroll = { x, y, hScroll, vScroll, w, h ->
                                    viewModel.sendScroll(x, y, hScroll, vScroll, w, h)
                                }
                                mirrorViewRef = this
                            }
                        },
                        update = { view ->
                            mirrorViewRef = view
                            view.setInputState(inputState)
                            view.precisionPad = precisionCursor
                            if (kotlin.math.abs(view.zoom - zoomLevel) > 0.001f) {
                                view.setZoom(zoomLevel)
                            }
                            val connected = state as? MirrorUiState.Connected
                            if (connected != null) {
                                view.setVideoSize(
                                    connected.videoWidth,
                                    connected.videoHeight,
                                    connected.captureGeneration,
                                )
                            }
                        },
                    )

                    when (val ui = state) {
                        is MirrorUiState.Connecting -> {
                            Column(
                                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f)).padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp))
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = ui.status,
                                    style = MaterialTheme.typography.caption1,
                                    textAlign = TextAlign.Center,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(10.dp))
                                CompactChip(
                                    onClick = {
                                        viewModel.disconnect()
                                        finish()
                                    },
                                    label = { Text(stringResource(R.string.close_action)) },
                                )
                            }
                        }

                        is MirrorUiState.Failed -> {
                            Column(
                                modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.9f)).padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = ui.message,
                                    style = MaterialTheme.typography.caption2,
                                    color = Color(0xFFE57373),
                                    textAlign = TextAlign.Center,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    CompactChip(
                                        onClick = { viewModel.reconnect() },
                                        label = { Text(stringResource(R.string.retry_action)) },
                                    )
                                    CompactChip(
                                        onClick = {
                                            viewModel.disconnect()
                                            finish()
                                        },
                                        label = { Text(stringResource(R.string.close_action)) },
                                    )
                                }
                            }
                        }

                        is MirrorUiState.Connected -> {
                            if (!showControls) {
                                Button(
                                    onClick = { showControls = true },
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .padding(top = 6.dp)
                                        .size(width = 44.dp, height = 24.dp),
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        backgroundColor = Color.Black.copy(alpha = 0.55f),
                                        contentColor = Color.White,
                                    ),
                                ) {
                                    Icon(
                                        Icons.Default.MoreHoriz,
                                        contentDescription = "Controls",
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                WearControlOverlay(
                                    viewModel = viewModel,
                                    videoWidth = ui.videoWidth,
                                    videoHeight = ui.videoHeight,
                                    transportLabel = transportLabel,
                                    zoomLevel = zoomLevel,
                                    precisionCursor = precisionCursor,
                                    onBackKey = { viewModel.sendKey(KeyEvent.KEYCODE_BACK) },
                                    onHomeKey = { viewModel.sendKey(KeyEvent.KEYCODE_HOME) },
                                    onRecentsKey = { viewModel.sendKey(KeyEvent.KEYCODE_APP_SWITCH) },
                                    onPowerKey = { viewModel.sendKey(KeyEvent.KEYCODE_POWER) },
                                    onCycleZoom = {
                                        zoomLevel = when {
                                            zoomLevel < 1.5f -> 1.75f
                                            zoomLevel < 2.25f -> 2.5f
                                            else -> 1f
                                        }
                                    },
                                    onToggleCursor = { precisionCursor = !precisionCursor },
                                    onDisconnect = {
                                        viewModel.disconnect()
                                        finish()
                                    },
                                    onResume = { showControls = false },
                                )
                            }
                        }

                        MirrorUiState.Disconnected -> Unit
                    }
                }
            }
        }
    }

    private var adaptedIntent: Intent? = null

    private fun relaunchWithLowerQuality(
        config: WearStreamConfig,
        host: String?,
        port: Int,
        deviceId: String?,
        wearNodeId: String?,
        directCompanion: Boolean,
    ) {
        if (adaptedIntent != null) return
        val lowerFps = WearStreamConfig.FPS_OPTIONS.lastOrNull { it < config.maxFps } ?: config.maxFps
        val next = config.copy(
            bitRateKbps = (config.bitRateKbps * 7 / 10).coerceAtLeast(ADAPT_MIN_KBPS),
            maxFps = lowerFps,
        )
        adaptedIntent = createIntent(
            context = this,
            host = host ?: "wear-datalayer",
            port = port,
            deviceId = deviceId,
            deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME).orEmpty(),
            streamConfig = next,
            directCompanion = directCompanion,
            wearNodeId = wearNodeId,
        )
        finish()
    }

    private val idleHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val finishWhenIdle = Runnable { finish() }

    override fun onStart() {
        super.onStart()
        idleHandler.removeCallbacks(finishWhenIdle)
        viewModel.onVisibilityChanged(true)
    }

    override fun onStop() {
        viewModel.onVisibilityChanged(false)
        // Screen off / wrist down: end the stream after a grace period to save battery on both devices.
        if (!isFinishing) idleHandler.postDelayed(finishWhenIdle, IDLE_DISCONNECT_MS)
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) {
            viewModel.disconnect()
        }
        super.onDestroy()
        adaptedIntent?.let { startActivity(it) }
    }

    companion object {
        private const val IDLE_DISCONNECT_MS = 10_000L
        private const val ADAPT_LATENCY_MS = 400
        private const val ADAPT_SUSTAIN_MS = 3_000L
        private const val ADAPT_MIN_KBPS = 200
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_DEVICE_ID = "device_id"
        private const val EXTRA_DEVICE_NAME = "device_name"
        private const val EXTRA_MAX_SIZE = "max_size"
        private const val EXTRA_BITRATE_KBPS = "bitrate_kbps"
        private const val EXTRA_MAX_FPS = "max_fps"
        private const val EXTRA_VIDEO_CODEC = "video_codec"
        private const val EXTRA_DISPLAY_MODE = "display_mode"
        private const val EXTRA_DIRECT_COMPANION = "direct_companion"
        private const val EXTRA_WEAR_NODE_ID = "wear_node_id"
        private const val EXTRA_LOW_BANDWIDTH = "low_bandwidth_mode"

        fun createIntent(
            context: Context,
            host: String,
            port: Int,
            deviceId: String?,
            deviceName: String,
            streamConfig: WearStreamConfig,
            directCompanion: Boolean = false,
            wearNodeId: String? = null,
        ): Intent = Intent(context, WearMirrorActivity::class.java).apply {
            putExtra(EXTRA_HOST, host)
            putExtra(EXTRA_PORT, port)
            putExtra(EXTRA_DEVICE_ID, deviceId)
            putExtra(EXTRA_DEVICE_NAME, deviceName)
            putExtra(EXTRA_MAX_SIZE, streamConfig.maxSize)
            putExtra(EXTRA_BITRATE_KBPS, streamConfig.bitRateKbps)
            putExtra(EXTRA_MAX_FPS, streamConfig.maxFps)
            putExtra(EXTRA_VIDEO_CODEC, streamConfig.videoCodec.name)
            putExtra(EXTRA_DISPLAY_MODE, streamConfig.displayMode.name)
            putExtra(EXTRA_LOW_BANDWIDTH, streamConfig.lowBandwidthMode)
            putExtra(EXTRA_DIRECT_COMPANION, directCompanion)
            if (wearNodeId != null) putExtra(EXTRA_WEAR_NODE_ID, wearNodeId)
        }
    }
}

@Composable
private fun WearControlOverlay(
    viewModel: MirrorViewModel,
    videoWidth: Int,
    videoHeight: Int,
    transportLabel: String,
    zoomLevel: Float,
    precisionCursor: Boolean,
    onBackKey: () -> Unit,
    onHomeKey: () -> Unit,
    onRecentsKey: () -> Unit,
    onPowerKey: () -> Unit,
    onCycleZoom: () -> Unit,
    onToggleCursor: () -> Unit,
    onDisconnect: () -> Unit,
    onResume: () -> Unit,
) {
    val frames by viewModel.videoFrames.collectAsState()
    val latency by viewModel.videoLatency.collectAsState()
    val bitrateText = if (frames.receivedKbps >= 1000) {
        String.format("%.1f Mbps", frames.receivedKbps / 1000f)
    } else {
        "${frames.receivedKbps} kbps"
    }
    val latencyText = if (latency.hasSamples) {
        "${latency.medianMillis}ms (p95 ${latency.p95Millis}ms)"
    } else {
        "-- ms"
    }
    val dropText = if (frames.skippedFrames > 0) " · ${frames.skippedFrames} drop" else ""

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.86f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "$transportLabel · ${videoWidth}×${videoHeight} · ${frames.decodedFps}/${frames.receivedFps} fps",
            style = MaterialTheme.typography.caption3,
            color = Color.White.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "$bitrateText · $latencyText$dropText",
            style = MaterialTheme.typography.caption3,
            color = Color(0xFF9AA0A6),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            OverlayIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBackKey)
            OverlayIconButton(Icons.Default.Home, "Home", onHomeKey)
            OverlayIconButton(Icons.Default.Apps, "Recents", onRecentsKey)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            OverlayIconButton(Icons.Default.PowerSettingsNew, "Power", onPowerKey)
            OverlayIconButton(
                icon = Icons.Default.ZoomIn,
                desc = "Zoom ${zoomLevel}x",
                active = zoomLevel > 1f,
                onClick = onCycleZoom,
            )
            OverlayIconButton(
                icon = Icons.Default.Mouse,
                desc = "Cursor",
                active = precisionCursor,
                onClick = onToggleCursor,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onDisconnect,
                modifier = Modifier.size(40.dp),
                colors = ButtonDefaults.buttonColors(
                    backgroundColor = Color(0xFFD32F2F),
                    contentColor = Color.White,
                ),
            ) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.disconnect_action), modifier = Modifier.size(18.dp))
            }
            CompactChip(
                onClick = onResume,
                label = { Text(stringResource(R.string.resume_action)) },
            )
        }
    }
}

@Composable
private fun OverlayIconButton(
    icon: ImageVector,
    desc: String,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    Button(
        onClick = onClick,
        modifier = Modifier.size(40.dp),
        colors = if (active) ButtonDefaults.primaryButtonColors() else ButtonDefaults.secondaryButtonColors(),
    ) {
        Icon(icon, contentDescription = desc, modifier = Modifier.size(18.dp))
    }
}
