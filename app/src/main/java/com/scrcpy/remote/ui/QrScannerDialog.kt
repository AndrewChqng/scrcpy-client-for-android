package com.scrcpy.remote.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun QrScannerDialog(
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scan QR code") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Point at the Wireless debugging QR code or a scrcpy:// link.",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (hasCameraPermission) {
                    var cameraError by remember { mutableStateOf<String?>(null) }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(MaterialTheme.shapes.medium)
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        CameraQrPreview(
                            onScanned = onScanned,
                            onError = { cameraError = it },
                        )
                        cameraError?.let { err ->
                            Text(
                                text = err,
                                color = Color.White,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "Camera permission is needed to scan QR codes.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                            Text("Allow camera")
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun CameraQrPreview(
    onScanned: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val delivered = remember { AtomicBoolean(false) }
    val currentOnScanned by androidx.compose.runtime.rememberUpdatedState(onScanned)
    val currentOnError by androidx.compose.runtime.rememberUpdatedState(onError)

    val controller = remember {
        Camera2QrController(
            context = context.applicationContext,
            onDecoded = { raw ->
                if (delivered.compareAndSet(false, true)) {
                    mainHandler.post { currentOnScanned(raw) }
                }
            },
            onError = { msg -> mainHandler.post { currentOnError(msg) } },
        )
    }

    DisposableEffect(controller) {
        onDispose { controller.close() }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        controller.start(surface, this@apply, width, height)
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                        controller.updateTransform(this@apply, width, height)
                    }

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        controller.close()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
            }
        },
    )
}

private class Camera2QrController(
    private val context: Context,
    private val onDecoded: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val reader = QRCodeReader()
    private val lock = Any()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var previewSize: Size = Size(640, 480)
    private var sensorOrientation: Int = 90
    private var yBuffer: ByteArray = ByteArray(0)
    private var rotatedBuffer: ByteArray = ByteArray(0)
    private var rowBuffer: ByteArray = ByteArray(0)
    private var lastAnalyzeNs = 0L
    private var closed = false

    @SuppressLint("MissingPermission")
    fun start(surfaceTexture: SurfaceTexture, textureView: TextureView, viewWidth: Int, viewHeight: Int) {
        synchronized(lock) {
            if (closed || cameraDevice != null) return
            val manager = context.getSystemService(CameraManager::class.java)
            if (manager == null) {
                onError("Camera service unavailable")
                return
            }
            val cameraId = selectBackCamera(manager)
            if (cameraId == null) {
                onError("No camera available")
                return
            }
            val chars = runCatching { manager.getCameraCharacteristics(cameraId) }.getOrNull()
            sensorOrientation = chars?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val map = chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val chosenSize = choosePreviewSize(map)
            previewSize = chosenSize

            val bgThread = HandlerThread("QrScannerCamera").apply { start() }
            val bgHandler = Handler(bgThread.looper)
            thread = bgThread
            handler = bgHandler

            surfaceTexture.setDefaultBufferSize(chosenSize.width, chosenSize.height)
            updateTransform(textureView, viewWidth, viewHeight)
            val surface = Surface(surfaceTexture)
            previewSurface = surface

            val imgReader = ImageReader.newInstance(
                chosenSize.width,
                chosenSize.height,
                ImageFormat.YUV_420_888,
                2,
            ).apply {
                setOnImageAvailableListener({ r ->
                    val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                    try {
                        val now = System.nanoTime()
                        if (now - lastAnalyzeNs >= 150_000_000L) {
                            lastAnalyzeNs = now
                            decodeImage(image)?.let(onDecoded)
                        }
                    } finally {
                        image.close()
                    }
                }, bgHandler)
            }
            imageReader = imgReader

            try {
                manager.openCamera(
                    cameraId,
                    object : CameraDevice.StateCallback() {
                        override fun onOpened(camera: CameraDevice) {
                            synchronized(lock) {
                                if (closed) {
                                    camera.close()
                                    return
                                }
                                cameraDevice = camera
                                createSession(camera, surface, imgReader.surface, bgHandler)
                            }
                        }

                        override fun onDisconnected(camera: CameraDevice) {
                            camera.close()
                        }

                        override fun onError(camera: CameraDevice, error: Int) {
                            camera.close()
                            onError("Camera error ($error)")
                        }
                    },
                    bgHandler,
                )
            } catch (t: Throwable) {
                onError(t.message ?: "Failed to open camera")
            }
        }
    }

    fun updateTransform(textureView: TextureView, viewWidth: Int, viewHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val matrix = android.graphics.Matrix()
        val viewRect = android.graphics.RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        val bufferRect = android.graphics.RectF(0f, 0f, previewSize.height.toFloat(), previewSize.width.toFloat())
        val centerX = viewRect.centerX()
        val centerY = viewRect.centerY()
        bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY())
        matrix.setRectToRect(viewRect, bufferRect, android.graphics.Matrix.ScaleToFit.FILL)
        val scale = maxOf(
            viewHeight.toFloat() / previewSize.height.toFloat(),
            viewWidth.toFloat() / previewSize.width.toFloat(),
        )
        matrix.postScale(scale, scale, centerX, centerY)
        val displayRotation = textureView.display?.rotation ?: android.view.Surface.ROTATION_0
        val rotationDegrees = when (displayRotation) {
            android.view.Surface.ROTATION_90 -> 270f
            android.view.Surface.ROTATION_180 -> 180f
            android.view.Surface.ROTATION_270 -> 90f
            else -> if (sensorOrientation == 90 || sensorOrientation == 270) {
                (sensorOrientation - 90).toFloat()
            } else {
                0f
            }
        }
        if (rotationDegrees != 0f) {
            matrix.postRotate(rotationDegrees, centerX, centerY)
        }
        textureView.post { textureView.setTransform(matrix) }
    }

    private fun choosePreviewSize(map: android.hardware.camera2.params.StreamConfigurationMap?): Size {
        val yuvSizes = map?.getOutputSizes(ImageFormat.YUV_420_888)?.toSet().orEmpty()
        val texSizes = map?.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        val common = texSizes.filter { it in yuvSizes && it.width <= 1280 && it.height <= 960 }
        val candidates = common.ifEmpty { yuvSizes.toList() }.ifEmpty { texSizes }
        return candidates.minByOrNull {
            kotlin.math.abs(it.width - 640) + kotlin.math.abs(it.height - 480)
        } ?: Size(640, 480)
    }

    private fun createSession(
        camera: CameraDevice,
        preview: Surface,
        analysis: Surface,
        bgHandler: Handler,
    ) {
        runCatching {
            @Suppress("DEPRECATION")
            camera.createCaptureSession(
                listOf(preview, analysis),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        synchronized(lock) {
                            if (closed) {
                                session.close()
                                return
                            }
                            captureSession = session
                            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(preview)
                                addTarget(analysis)
                                set(
                                    CaptureRequest.CONTROL_AF_MODE,
                                    CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
                                )
                            }.build()
                            session.setRepeatingRequest(request, null, bgHandler)
                        }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        onError("Failed to configure camera session")
                    }
                },
                bgHandler,
            )
        }
    }

    private fun selectBackCamera(manager: CameraManager): String? {
        val ids = runCatching { manager.cameraIdList }.getOrNull() ?: return null
        return ids.firstOrNull { id ->
            val chars = runCatching { manager.getCameraCharacteristics(id) }.getOrNull()
            chars?.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: ids.firstOrNull()
    }

    private fun decodeImage(image: Image): String? {
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        val needed = width * height
        if (yBuffer.size != needed) yBuffer = ByteArray(needed)
        val yBytes = yBuffer
        if (rowStride == width) {
            buffer.get(yBytes, 0, needed)
        } else {
            if (rowBuffer.size < rowStride) rowBuffer = ByteArray(rowStride)
            val row = rowBuffer
            for (y in 0 until height) {
                buffer.position(y * rowStride)
                val remaining = minOf(rowStride, buffer.remaining())
                buffer.get(row, 0, remaining)
                System.arraycopy(row, 0, yBytes, y * width, width)
            }
        }

        decodeLuminance(yBytes, width, height)?.let { return it }
        val rotated = rotate90(yBytes, width, height)
        return decodeLuminance(rotated, height, width)
    }

    private fun decodeLuminance(data: ByteArray, width: Int, height: Int): String? {
        val source = PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        return try {
            reader.decode(bitmap).text
        } catch (_: ReaderException) {
            null
        } finally {
            reader.reset()
        }
    }

    private fun rotate90(src: ByteArray, width: Int, height: Int): ByteArray {
        if (rotatedBuffer.size != src.size) rotatedBuffer = ByteArray(src.size)
        val dst = rotatedBuffer
        for (y in 0 until height) {
            val rowOffset = y * width
            val dstCol = height - 1 - y
            for (x in 0 until width) {
                dst[x * height + dstCol] = src[rowOffset + x]
            }
        }
        return dst
    }

    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            runCatching { captureSession?.close() }
            runCatching { cameraDevice?.close() }
            runCatching { imageReader?.close() }
            runCatching { previewSurface?.release() }
            runCatching { thread?.quitSafely() }
            captureSession = null
            cameraDevice = null
            imageReader = null
            previewSurface = null
            thread = null
            handler = null
        }
    }
}
