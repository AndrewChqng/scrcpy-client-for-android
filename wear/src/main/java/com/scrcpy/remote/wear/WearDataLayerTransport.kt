package com.scrcpy.remote.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.ScrcpyByteStreams
import com.scrcpy.remote.scrcpy.ScrcpyOptions
import com.scrcpy.remote.session.StartupResources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

data class PairedPhoneNode(
    val id: String,
    val displayName: String,
)

object WearDataLayerTransport {
    private const val TAG = "WearDataLayerTransport"

    suspend fun findPairedPhone(context: Context): PairedPhoneNode? = withContext(Dispatchers.IO) {
        runCatching {
            val nodes = Tasks.await(Wearable.getNodeClient(context).connectedNodes)
            val best = nodes.firstOrNull { it.isNearby } ?: nodes.firstOrNull()
            best?.let { PairedPhoneNode(it.id, it.displayName) }
        }.getOrNull()
    }

    fun createHybridTransport(
        context: Context,
        nodeId: String,
        options: ScrcpyOptions,
        wmSize: String? = null,
        onTransportSelected: (String) -> Unit = {},
    ): (StartupResources, (String) -> Unit) -> ScrcpyByteStreams = { startup, onStatus ->
        val appContext = context.applicationContext
        val token = UUID.randomUUID().toString().replace("-", "").take(16)

        onStatus("Waking phone companion…")
        val readyReply = wakePhoneCompanion(appContext, nodeId)
        if (readyReply != null && readyReply.startsWith("ERR:")) {
            throw IOException(readyReply.removePrefix("ERR:").ifBlank { "Phone companion failed to start" })
        }

        val lanEndpoint = parseEndpoint(readyReply)
        if (lanEndpoint != null) {
            onStatus("Trying Wi-Fi ${lanEndpoint.first}:${lanEndpoint.second}…")
            val tcpStreams = tryOpenLanTcp(lanEndpoint.first, lanEndpoint.second, token, options, wmSize, startup)
            if (tcpStreams != null) {
                onTransportSelected("Wi-Fi")
                tcpStreams
            } else {
                onStatus("Switching to Bluetooth Data Layer…")
                onTransportSelected("BT")
                openBluetoothChannels(appContext, nodeId, token, options, wmSize, startup)
            }
        } else {
            onStatus("Connecting via Bluetooth Data Layer…")
            onTransportSelected("BT")
            openBluetoothChannels(appContext, nodeId, token, options, wmSize, startup)
        }
    }

    internal fun wakePhoneCompanion(context: Context, nodeId: String): String? {
        val messageClient = Wearable.getMessageClient(context)
        val latch = CountDownLatch(1)
        val reply = AtomicReference<String?>(null)
        val listener = MessageClient.OnMessageReceivedListener { event ->
            if (event.sourceNodeId == nodeId && event.path == DirectBridgeProtocol.WEAR_PATH_READY) {
                reply.set(String(event.data, Charsets.UTF_8))
                latch.countDown()
            }
        }
        return try {
            Tasks.await(messageClient.addListener(listener), 3, TimeUnit.SECONDS)
            Tasks.await(
                messageClient.sendMessage(nodeId, DirectBridgeProtocol.WEAR_PATH_WAKE, ByteArray(0)),
                3,
                TimeUnit.SECONDS,
            )
            latch.await(6, TimeUnit.SECONDS)
            reply.get()
        } catch (t: Throwable) {
            Log.w(TAG, "Wake message failed, falling back to ChannelClient", t)
            null
        } finally {
            runCatching { messageClient.removeListener(listener) }
        }
    }

    internal fun parseEndpoint(reply: String?): Pair<String, Int>? {
        if (reply.isNullOrBlank()) return null
        val idx = reply.lastIndexOf(':')
        if (idx <= 0) return null
        val host = reply.substring(0, idx).trim()
        val port = reply.substring(idx + 1).trim().toIntOrNull() ?: return null
        if (host.isEmpty() || host == "127.0.0.1" || port !in 1..65535) return null
        return host to port
    }

    private fun tryOpenLanTcp(
        host: String,
        port: Int,
        token: String,
        options: ScrcpyOptions,
        wmSize: String?,
        startup: StartupResources,
    ): ScrcpyByteStreams? {
        val videoSocket = Socket()
        val controlSocket = Socket()
        return try {
            videoSocket.tcpNoDelay = true
            videoSocket.soTimeout = 4_000
            videoSocket.connect(InetSocketAddress(host, port), 1_500)

            val videoOut = videoSocket.getOutputStream()
            videoOut.write((DirectBridgeProtocol.formatVideoLine(token, options, wmSize = wmSize) + "\n").toByteArray(Charsets.UTF_8))
            videoOut.flush()
            val videoIn = videoSocket.getInputStream()
            val videoReply = DirectBridgeProtocol.readUtf8Line(videoIn)
            if (videoReply != "OK") {
                throw IOException(videoReply)
            }

            controlSocket.tcpNoDelay = true
            controlSocket.soTimeout = 4_000
            controlSocket.connect(InetSocketAddress(host, port), 1_500)
            val controlOut = controlSocket.getOutputStream()
            controlOut.write((DirectBridgeProtocol.formatControlLine(token) + "\n").toByteArray(Charsets.UTF_8))
            controlOut.flush()
            val controlIn = controlSocket.getInputStream()
            val controlReply = DirectBridgeProtocol.readUtf8Line(controlIn)
            if (controlReply != "OK") {
                throw IOException(controlReply)
            }

            videoSocket.soTimeout = 0
            controlSocket.soTimeout = 0
            startup.trackTransport(videoSocket)
            startup.trackTransport(controlSocket)
            ScrcpyByteStreams(
                videoInput = videoIn,
                controlInput = controlIn,
                controlOutput = controlOut,
                closeables = listOf(videoSocket, controlSocket),
                fallbackDeviceName = host,
            )
        } catch (t: Throwable) {
            Log.d(TAG, "Direct LAN TCP failed ($host:$port), will use Data Layer", t)
            runCatching { videoSocket.close() }
            runCatching { controlSocket.close() }
            null
        }
    }

    private fun openBluetoothChannels(
        context: Context,
        nodeId: String,
        token: String,
        options: ScrcpyOptions,
        wmSize: String?,
        startup: StartupResources,
    ): ScrcpyByteStreams {
        val channelClient = Wearable.getChannelClient(context)

        var videoChannel: ChannelClient.Channel? = null
        var controlChannel: ChannelClient.Channel? = null
        try {
            val vChan = Tasks.await(
                channelClient.openChannel(nodeId, DirectBridgeProtocol.WEAR_PATH_VIDEO),
                10,
                TimeUnit.SECONDS,
            )
            videoChannel = vChan
            val vCloseable = Closeable { runCatching { channelClient.close(vChan) } }
            startup.trackTransport(vCloseable)

            val vOut = Tasks.await(channelClient.getOutputStream(vChan), 5, TimeUnit.SECONDS)
            val vIn = Tasks.await(channelClient.getInputStream(vChan), 5, TimeUnit.SECONDS)
            vOut.write((DirectBridgeProtocol.formatVideoLine(token, options, wmSize = wmSize) + "\n").toByteArray(Charsets.UTF_8))
            vOut.flush()
            val vReply = DirectBridgeProtocol.readUtf8Line(vIn)
            if (vReply != "OK") {
                throw IOException(vReply.removePrefix("ERR ").ifBlank { "Phone refused video channel" })
            }

            val cChan = Tasks.await(
                channelClient.openChannel(nodeId, DirectBridgeProtocol.WEAR_PATH_CONTROL),
                10,
                TimeUnit.SECONDS,
            )
            controlChannel = cChan
            val cCloseable = Closeable { runCatching { channelClient.close(cChan) } }
            startup.trackTransport(cCloseable)

            val cOut = Tasks.await(channelClient.getOutputStream(cChan), 5, TimeUnit.SECONDS)
            val cIn = Tasks.await(channelClient.getInputStream(cChan), 5, TimeUnit.SECONDS)
            cOut.write((DirectBridgeProtocol.formatControlLine(token) + "\n").toByteArray(Charsets.UTF_8))
            cOut.flush()
            val cReply = DirectBridgeProtocol.readUtf8Line(cIn)
            if (cReply != "OK") {
                throw IOException(cReply.removePrefix("ERR ").ifBlank { "Phone refused control channel" })
            }

            return ScrcpyByteStreams(
                videoInput = vIn,
                controlInput = cIn,
                controlOutput = cOut,
                closeables = listOf(vCloseable, cCloseable),
                fallbackDeviceName = "Phone (BT)",
            )
        } catch (t: Throwable) {
            videoChannel?.let { runCatching { channelClient.close(it) } }
            controlChannel?.let { runCatching { channelClient.close(it) } }
            throw t
        }
    }
}
