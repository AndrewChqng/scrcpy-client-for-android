package com.scrcpy.remote.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import com.scrcpy.remote.scrcpy.ScrcpySession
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
        transportMode: WearTransportMode = WearTransportMode.AUTO,
        onTransportSelected: (String) -> Unit = {},
    ): (StartupResources, (String) -> Unit) -> ScrcpyByteStreams = { startup, onStatus ->
        val appContext = context.applicationContext
        val token = UUID.randomUUID().toString().replace("-", "").take(16)

        onStatus("Waking phone companion…")
        val readyReply = wakePhoneCompanion(appContext, nodeId)
        if (readyReply != null && readyReply.startsWith("ERR:")) {
            throw IOException(readyReply.removePrefix("ERR:").ifBlank { "Phone companion failed to start" })
        }

        val ready = DirectBridgeProtocol.parseReadyPayload(readyReply)
        if (transportMode == WearTransportMode.BT_ONLY) {
            onStatus("Connecting via Bluetooth Data Layer…")
            onTransportSelected("BT")
            openBluetoothChannels(appContext, nodeId, token, options, wmSize, startup)
        } else if (ready != null && ready.host != "127.0.0.1") {
            onStatus("Trying Wi-Fi ${ready.host}:${ready.port}…")
            val tcpStreams = tryOpenLanTcp(
                host = ready.host,
                port = ready.port,
                token = token,
                options = options,
                wmSize = wmSize,
                startup = startup,
                tlsEnabled = ready.tlsEnabled,
                authSecret = ready.authSecret,
                certFingerprint = ready.certFingerprint,
            )
            if (tcpStreams != null) {
                onTransportSelected("Wi-Fi")
                tcpStreams
            } else if (transportMode == WearTransportMode.WIFI_ONLY) {
                throw IOException("Wi-Fi connection failed to ${ready.host}:${ready.port} (Wi-Fi only mode)")
            } else {
                onStatus("Switching to Bluetooth Data Layer…")
                onTransportSelected("BT")
                openBluetoothChannels(appContext, nodeId, token, options, wmSize, startup)
            }
        } else if (transportMode == WearTransportMode.WIFI_ONLY) {
            throw IOException("Phone did not report a Wi-Fi address (Wi-Fi only mode)")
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
        } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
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
        tlsEnabled: Boolean = false,
        authSecret: String? = null,
        certFingerprint: String? = null,
    ): ScrcpyByteStreams? = try {
        ScrcpySession.openDirectTcpStreams(
            host = host,
            port = port,
            token = token,
            options = options,
            wmSize = wmSize,
            connectTimeoutMs = 1_500,
            socketTimeoutMs = 4_000,
            startup = startup,
            tlsEnabled = tlsEnabled,
            authSecret = authSecret,
            certFingerprint = certFingerprint,
        )
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (t: Throwable) {
        Log.d(TAG, "Direct LAN TCP failed ($host:$port), will use Data Layer", t)
        null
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
            DirectBridgeProtocol.performVideoHandshake(
                input = vIn,
                output = vOut,
                token = token,
                options = options,
                wmSize = wmSize,
                errorFallback = "Phone refused video channel",
            )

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
            DirectBridgeProtocol.performControlHandshake(
                input = cIn,
                output = cOut,
                token = token,
                errorFallback = "Phone refused control channel",
            )

            return ScrcpyByteStreams(
                videoInput = vIn,
                controlInput = cIn,
                controlOutput = cOut,
                closeables = listOf(vCloseable, cCloseable),
                fallbackDeviceName = "Phone (BT)",
            )
        } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (t: Throwable) {
            videoChannel?.let { runCatching { channelClient.close(it) } }
            controlChannel?.let { runCatching { channelClient.close(it) } }
            throw t
        }
    }
}
