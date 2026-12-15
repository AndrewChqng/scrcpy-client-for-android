package com.scrcpy.remote.companion

import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import com.scrcpy.remote.scrcpy.copyFlushing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Receives Wear OS Data Layer wake messages and `ChannelClient` streams from the Watch app,
 * auto-starting [CompanionHostService] and piping each channel to the local [ScrcpyTcpBridge].
 */
class CompanionWearListenerService : WearableListenerService() {
    private val scope get() = pipeScope

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != DirectBridgeProtocol.WEAR_PATH_WAKE) return
        val sourceNodeId = messageEvent.sourceNodeId
        scope.launch {
            val state = ensureHostRunning()
            val payload = if (state.running) {
                DirectBridgeProtocol.formatReadyPayload(
                    host = state.hostIp ?: "127.0.0.1",
                    port = state.port,
                    tlsEnabled = state.securityEnabled,
                    authSecret = state.authSecret,
                    certFingerprint = state.certFingerprint,
                ).toByteArray(Charsets.UTF_8)
            } else {
                "ERR:${state.error ?: "Host failed to start"}".toByteArray(Charsets.UTF_8)
            }
            runCatching {
                Tasks.await(
                    Wearable.getMessageClient(applicationContext)
                        .sendMessage(sourceNodeId, DirectBridgeProtocol.WEAR_PATH_READY, payload),
                )
            }
        }
    }

    override fun onChannelOpened(channel: ChannelClient.Channel) {
        val path = channel.path
        if (path != DirectBridgeProtocol.WEAR_PATH_VIDEO && path != DirectBridgeProtocol.WEAR_PATH_CONTROL) {
            return
        }
        scope.launch {
            val state = ensureHostRunning()
            val channelClient = Wearable.getChannelClient(applicationContext)
            if (!state.running) {
                runCatching { Tasks.await(channelClient.close(channel)) }
                return@launch
            }

            var tcp: Socket? = null
            try {
                val rawSocket = Socket().apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress("127.0.0.1", state.port), 3_000)
                }
                val localSocket: Socket = if (state.securityEnabled) {
                    val sslFactory = com.scrcpy.remote.scrcpy.DirectBridgeTls
                        .createClientSslContext(state.certFingerprint)
                        .socketFactory
                    (sslFactory.createSocket(rawSocket, "127.0.0.1", state.port, true) as javax.net.ssl.SSLSocket).apply {
                        startHandshake()
                    }
                } else {
                    rawSocket
                }
                tcp = localSocket

                val channelIn = Tasks.await(channelClient.getInputStream(channel))
                val channelOut = Tasks.await(channelClient.getOutputStream(channel))
                val tcpIn = localSocket.getInputStream()
                val tcpOut = localSocket.getOutputStream()
                val secret = state.authSecret
                if (!secret.isNullOrBlank()) {
                    DirectBridgeProtocol.performAuthHandshake(tcpIn, tcpOut, secret)
                }

                val closeBoth = {
                    runCatching { localSocket.close() }
                    runCatching { channelClient.close(channel) }
                }
                val resourceHandle = java.io.Closeable { closeBoth() }
                activeResources += resourceHandle

                val upstream = Thread({
                    try {
                        copyFlushing(channelIn, tcpOut)
                    } catch (_: Throwable) {
                    } finally {
                        closeBoth()
                    }
                }, "wear-dl-up").apply {
                    isDaemon = true
                    start()
                }

                try {
                    copyFlushing(tcpIn, channelOut)
                } catch (_: Throwable) {
                } finally {
                    activeResources.remove(resourceHandle)
                    closeBoth()
                    runCatching { upstream.join(300) }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Data Layer channel pipe failed for $path", t)
                runCatching { tcp?.close() }
                runCatching { Tasks.await(channelClient.close(channel)) }
            }
        }
    }

    override fun onDestroy() {
        // GMS unbinds WearableListenerService shortly after onChannelOpened() returns;
        // keep active Data Layer pipes alive until CompanionHostService stops.
        super.onDestroy()
    }

    private suspend fun ensureHostRunning(): CompanionHostState {
        val current = CompanionHostService.state.value
        if (current.running) return current
        if (!current.starting) {
            CompanionHostService.start(applicationContext, HostMode.AUTO)
        }
        return withTimeoutOrNull(8_000L) {
            CompanionHostService.state.first { it.running || (!it.starting && it.error != null) }
        } ?: CompanionHostService.state.value
    }

    companion object {
        private const val TAG = "CompanionWearListener"
        private val pipeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val activeResources = java.util.concurrent.CopyOnWriteArrayList<java.io.Closeable>()

        fun closeAllChannels() {
            activeResources.forEach { runCatching { it.close() } }
            activeResources.clear()
        }
    }
}
