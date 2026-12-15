package com.scrcpy.remote.companion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.scrcpy.remote.R
import com.scrcpy.remote.scrcpy.DirectBridgeProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.Inet4Address

data class CompanionHostState(
    val starting: Boolean = false,
    val running: Boolean = false,
    val backend: ActiveBackend? = null,
    val hostIp: String? = null,
    val port: Int = DirectBridgeProtocol.DEFAULT_PORT,
    val securityEnabled: Boolean = true,
    val pin: String? = null,
    val authSecret: String? = null,
    val certFingerprint: String? = null,
    val error: String? = null,
)

class CompanionHostService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var backend: PrivilegeBackend
    private var startJob: Job? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    override fun onCreate() {
        super.onCreate()
        backend = PrivilegeBackend(applicationContext)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopHost(preserveError = false)
            stopSelf()
            return START_NOT_STICKY
        }

        val modeName = intent?.getStringExtra(EXTRA_MODE)
        val mode = HostMode.entries.firstOrNull { it.name == modeName } ?: HostMode.AUTO
        val port = intent?.getIntExtra(EXTRA_PORT, DirectBridgeProtocol.DEFAULT_PORT)
            ?: DirectBridgeProtocol.DEFAULT_PORT
        val securityEnabled = intent?.getBooleanExtra(EXTRA_SECURITY_ENABLED, true) ?: true

        val ip = resolveLanIp(this) ?: "127.0.0.1"
        val notification = buildNotification(ip, port, "starting")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val authSecret = if (securityEnabled) com.scrcpy.remote.scrcpy.DirectBridgeTls.generateAuthSecret() else null
        val authPin = if (securityEnabled) com.scrcpy.remote.scrcpy.DirectBridgeTls.generatePin() else null

        startJob?.cancel()
        _state.value = CompanionHostState(
            starting = true,
            hostIp = ip,
            port = port,
            securityEnabled = securityEnabled,
        )
        startJob = scope.launch {
            try {
                backend.stop()
                val started = backend.start(
                    mode = mode,
                    port = port,
                    tlsEnabled = securityEnabled,
                    authSecret = authSecret,
                    authPin = authPin,
                )
                registerMdns(started.port)
                val lanIp = resolveLanIp(this@CompanionHostService) ?: ip
                _state.value = CompanionHostState(
                    starting = false,
                    running = true,
                    backend = started.backend,
                    hostIp = lanIp,
                    port = started.port,
                    securityEnabled = securityEnabled,
                    pin = authPin,
                    authSecret = authSecret,
                    certFingerprint = started.certFingerprint,
                )
                getSystemService(NotificationManager::class.java)
                    ?.notify(NOTIFICATION_ID, buildNotification(lanIp, started.port, started.backend.label))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to start companion host", t)
                backend.stop()
                unregisterMdns()
                _state.value = CompanionHostState(
                    starting = false,
                    running = false,
                    hostIp = ip,
                    port = port,
                    error = t.message ?: "Failed to start host",
                )
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        startJob?.cancel()
        stopHost(preserveError = true)
        scope.cancel()
        super.onDestroy()
    }

    private fun stopHost(preserveError: Boolean = false) {
        CompanionWearListenerService.closeAllChannels()
        unregisterMdns()
        Thread({ runCatching { backend.stop() } }, "host-stop").apply {
            isDaemon = true
            start()
        }
        val previousError = if (preserveError) _state.value.error else null
        _state.value = CompanionHostState(error = previousError)
    }

    private fun registerMdns(port: Int) {
        unregisterMdns()
        val manager = getSystemService(NsdManager::class.java) ?: return
        val info = NsdServiceInfo().apply {
            serviceName = Build.MODEL.ifBlank { "ScrcpyPhone" }
            serviceType = DirectBridgeProtocol.MDNS_SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        nsdListener = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }
    }

    private fun unregisterMdns() {
        val listener = nsdListener ?: return
        nsdListener = null
        runCatching { getSystemService(NsdManager::class.java)?.unregisterService(listener) }
    }

    private fun buildNotification(ip: String, port: Int, backendLabel: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.host_channel_name), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, com.scrcpy.remote.ui.MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, CompanionHostService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(com.scrcpy.remote.core.R.drawable.ic_notification_session)
            .setContentTitle(getString(R.string.host_notification_title))
            .setContentText(getString(R.string.host_notification_text, ip, port, backendLabel))
            .setContentIntent(open)
            .addAction(0, getString(R.string.host_notification_stop), stop)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val TAG = "CompanionHostService"
        private const val CHANNEL_ID = "companion-host"
        private const val NOTIFICATION_ID = 101
        private const val ACTION_STOP = "com.scrcpy.remote.companion.STOP"
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_SECURITY_ENABLED = "security_enabled"

        private val _state = MutableStateFlow(CompanionHostState())
        val state: StateFlow<CompanionHostState> = _state.asStateFlow()

        fun start(
            context: Context,
            mode: HostMode,
            port: Int = DirectBridgeProtocol.DEFAULT_PORT,
            securityEnabled: Boolean = true,
        ) {
            val intent = Intent(context, CompanionHostService::class.java)
                .putExtra(EXTRA_MODE, mode.name)
                .putExtra(EXTRA_PORT, port)
                .putExtra(EXTRA_SECURITY_ENABLED, securityEnabled)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CompanionHostService::class.java))
        }

        fun resolveLanIp(context: Context): String? {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
            val network = cm.activeNetwork ?: return null
            val props: LinkProperties = cm.getLinkProperties(network) ?: return null
            return props.linkAddresses
                .map { it.address }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?.hostAddress
        }
    }
}
