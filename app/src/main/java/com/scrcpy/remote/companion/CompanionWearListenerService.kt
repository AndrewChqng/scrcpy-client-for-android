package com.scrcpy.remote.companion

import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Receives Wear OS Data Layer wake messages and `ChannelClient` streams from the Watch app,
 * auto-starting [CompanionHostService] and piping each channel to the local [ScrcpyTcpBridge].
 */
class CompanionWearListenerService : WearableListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path != DirectBridgeProtocol.WEAR_PATH_WAKE) return
        val sourceNodeId = messageEvent.sourceNodeId
        scope.launch {
            val state = ensureHostRunning()
            val payload = if (state.running) {
                "${state.hostIp ?: "127.0.0.1"}:${state.port}".toByteArray(Charsets.UTF_8)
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
                val localSocket = Socket().apply {
                    tcpNoDelay = true
                    connect(InetSocketAddress("127.0.0.1", state.port), 3_000)
                }
                tcp = localSocket

                val channelIn = Tasks.await(channelClient.getInputStream(channel))
                val channelOut = Tasks.await(channelClient.getOutputStream(channel))
                val tcpIn = localSocket.getInputStream()
                val tcpOut = localSocket.getOutputStream()

                val closeBoth = {
                    runCatching { localSocket.close() }
                    runCatching { channelClient.close(channel) }
                }

                val upstream = Thread({
                    try {
                        copyStream(channelIn, tcpOut)
                    } catch (_: Throwable) {
                    } finally {
                        closeBoth()
                    }
                }, "wear-dl-up").apply {
                    isDaemon = true
                    start()
                }

                try {
                    copyStream(tcpIn, channelOut)
                } catch (_: Throwable) {
                } finally {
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
        scope.cancel()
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

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            output.flush()
        }
    }

    private companion object {
        const val TAG = "CompanionWearListener"
    }
}
