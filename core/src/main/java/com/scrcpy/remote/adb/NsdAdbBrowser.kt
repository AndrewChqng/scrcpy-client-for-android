package com.scrcpy.remote.adb

import android.annotation.SuppressLint
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.util.ArrayDeque
import java.util.concurrent.Executor

enum class AdbServiceKind(val serviceType: String) {
    COMPANION("_scrcpy-watch._tcp."),
    CONNECT("_adb-tls-connect._tcp."),
    PAIRING("_adb-tls-pairing._tcp."),
}

data class LanAdbService(
    val serviceName: String,
    val host: String,
    val port: Int,
    val kind: AdbServiceKind,
)

/**
 * Pure-Kotlin state tracker for discovered LAN ADB mDNS services.
 *
 * Deduplicates by normalized `(canonicalHost, port, kind)` and keeps the list sorted stably.
 */
class AdbServiceRegistry {
    private data class ServiceKey(val serviceName: String, val kind: AdbServiceKind)
    private data class EndpointKey(val canonicalHost: String, val port: Int, val kind: AdbServiceKind)

    private val lock = Any()
    private val byService = LinkedHashMap<ServiceKey, LanAdbService>()

    fun upsert(serviceName: String, host: String?, port: Int, kind: AdbServiceKind): List<LanAdbService>? {
        val cleanName = serviceName.trim()
        val cleanHost = host?.trim()?.removeSurrounding("[", "]").orEmpty()
        if (cleanName.isEmpty() || cleanHost.isEmpty() || port !in 1..65535) return null
        val canonical = EndpointHost.normalize(cleanHost) ?: return null
        if (isLoopbackOrUnspecified(cleanHost)) return null

        val entry = LanAdbService(cleanName, cleanHost, port, kind)
        synchronized(lock) {
            val endpointKey = EndpointKey(canonical, port, kind)
            val iterator = byService.entries.iterator()
            while (iterator.hasNext()) {
                val existing = iterator.next().value
                val existingCanonical = EndpointHost.normalize(existing.host)
                if (existingCanonical != null &&
                    EndpointKey(existingCanonical, existing.port, existing.kind) == endpointKey &&
                    existing.serviceName != cleanName
                ) {
                    iterator.remove()
                }
            }
            byService[ServiceKey(cleanName, kind)] = entry
            return snapshotLocked()
        }
    }

    fun remove(serviceName: String, kind: AdbServiceKind): List<LanAdbService> = synchronized(lock) {
        byService.remove(ServiceKey(serviceName.trim(), kind))
        snapshotLocked()
    }

    fun clear(): List<LanAdbService> = synchronized(lock) {
        byService.clear()
        emptyList()
    }

    private fun snapshotLocked(): List<LanAdbService> =
        byService.values.sortedWith(
            compareBy<LanAdbService> { it.kind.ordinal }
                .thenBy { it.serviceName.lowercase() }
                .thenBy { it.host }
                .thenBy { it.port },
        )

    private fun isLoopbackOrUnspecified(host: String): Boolean =
        host == "127.0.0.1" || host == "::1" || host == "0.0.0.0" || host == "::" || host.equals("localhost", ignoreCase = true)
}

/**
 * Live mDNS browser for `_adb-tls-connect._tcp.` and `_adb-tls-pairing._tcp.` services on the LAN.
 */
class NsdAdbBrowser(context: Context) {
    private val application = context.applicationContext
    private val registry = AdbServiceRegistry()
    private val _services = MutableStateFlow<List<LanAdbService>>(emptyList())
    val services: StateFlow<List<LanAdbService>> = _services.asStateFlow()

    private val lock = Any()
    private var running = false
    private var multicastLock: WifiManager.MulticastLock? = null
    private val browsers = mutableListOf<KindBrowser>()

    fun start() {
        synchronized(lock) {
            if (running) return
            val manager = application.getSystemService(NsdManager::class.java) ?: return
            running = true
            if (Build.VERSION.SDK_INT < 34) {
                multicastLock = runCatching {
                    application.getSystemService(WifiManager::class.java)
                        ?.createMulticastLock("scrcpy-adb-browser")
                        ?.apply {
                            setReferenceCounted(false)
                            acquire()
                        }
                }.getOrNull()
            }
            AdbServiceKind.entries.forEach { kind ->
                val browser = KindBrowser(manager, kind)
                browsers += browser
                browser.start()
            }
        }
    }

    fun stop() {
        val toClose: List<KindBrowser>
        val multicast: WifiManager.MulticastLock?
        synchronized(lock) {
            if (!running) return
            running = false
            toClose = browsers.toList()
            browsers.clear()
            multicast = multicastLock
            multicastLock = null
        }
        toClose.forEach { runCatching { it.stop() } }
        runCatching {
            if (multicast?.isHeld == true) multicast.release()
        }
        _services.value = registry.clear()
    }

    private inner class KindBrowser(
        private val manager: NsdManager,
        private val kind: AdbServiceKind,
    ) {
        private val browserLock = Any()
        private var stopped = false
        private var discoveryStarted = false
        private val pending = ArrayDeque<NsdServiceInfo>()
        private var resolving = false
        private val activeCallbacks = mutableMapOf<String, Any>()

        private val discoveryListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "mDNS discovery start failed for ${kind.serviceType}: $errorCode")
                synchronized(browserLock) { discoveryStarted = false }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "mDNS discovery stop failed for ${kind.serviceType}: $errorCode")
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!NsdServiceTypes.matches(serviceInfo.serviceType, kind.serviceType)) return
                val name = serviceInfo.serviceName ?: return
                if (Build.VERSION.SDK_INT >= 34) {
                    registerInfoCallbackApi34(name, serviceInfo)
                } else {
                    synchronized(browserLock) {
                        if (stopped) return
                        pending.addLast(serviceInfo)
                        resolveNextLegacy()
                    }
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val name = serviceInfo.serviceName ?: return
                if (Build.VERSION.SDK_INT >= 34) {
                    unregisterInfoCallbackApi34(name)
                }
                _services.value = registry.remove(name, kind)
            }
        }

        fun start() {
            synchronized(browserLock) {
                if (stopped) return
                runCatching {
                    manager.discoverServices(kind.serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
                    discoveryStarted = true
                }.onFailure {
                    Log.w(TAG, "Unable to start mDNS discovery for ${kind.serviceType}", it)
                }
            }
        }

        fun stop() {
            val callbacks: List<Any>
            val shouldStopDiscovery: Boolean
            synchronized(browserLock) {
                stopped = true
                pending.clear()
                callbacks = activeCallbacks.values.toList()
                activeCallbacks.clear()
                shouldStopDiscovery = discoveryStarted
                discoveryStarted = false
            }
            if (Build.VERSION.SDK_INT >= 34) {
                callbacks.forEach { cb ->
                    @Suppress("NewApi")
                    runCatching { manager.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback) }
                }
            }
            if (shouldStopDiscovery) {
                runCatching { manager.stopServiceDiscovery(discoveryListener) }
            }
        }

        @SuppressLint("NewApi")
        private fun registerInfoCallbackApi34(name: String, serviceInfo: NsdServiceInfo) {
            val callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                override fun onServiceUpdated(info: NsdServiceInfo) {
                    val host = pickAddress(info.hostAddresses)
                    registry.upsert(info.serviceName ?: name, host, info.port, kind)?.let {
                        _services.value = it
                    }
                }

                override fun onServiceLost() {
                    _services.value = registry.remove(name, kind)
                }

                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            val previous: Any?
            synchronized(browserLock) {
                if (stopped) return
                previous = activeCallbacks.put(name, callback)
            }
            if (previous != null) {
                runCatching { manager.unregisterServiceInfoCallback(previous as NsdManager.ServiceInfoCallback) }
            }
            try {
                manager.registerServiceInfoCallback(serviceInfo, Executor { it.run() }, callback)
            } catch (_: Throwable) {
                synchronized(browserLock) { activeCallbacks.remove(name, callback) }
            }
        }

        @SuppressLint("NewApi")
        private fun unregisterInfoCallbackApi34(name: String) {
            val previous = synchronized(browserLock) { activeCallbacks.remove(name) } ?: return
            runCatching { manager.unregisterServiceInfoCallback(previous as NsdManager.ServiceInfoCallback) }
        }

        @Suppress("DEPRECATION")
        private fun resolveNextLegacy() {
            val next = synchronized(browserLock) {
                if (stopped || resolving) return
                val item = pending.pollFirst() ?: return
                resolving = true
                item
            }
            runCatching {
                manager.resolveService(
                    next,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                            synchronized(browserLock) {
                                resolving = false
                                resolveNextLegacy()
                            }
                        }

                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            val host = serviceInfo.host?.hostAddress
                            registry.upsert(
                                serviceInfo.serviceName ?: next.serviceName ?: "",
                                host,
                                serviceInfo.port,
                                kind,
                            )?.let { _services.value = it }
                            synchronized(browserLock) {
                                resolving = false
                                resolveNextLegacy()
                            }
                        }
                    },
                )
            }.onFailure {
                synchronized(browserLock) {
                    resolving = false
                    resolveNextLegacy()
                }
            }
        }

        private fun pickAddress(addresses: List<InetAddress>): String? {
            val usable = addresses.filter { !it.isLoopbackAddress && !it.isAnyLocalAddress && !it.isLinkLocalAddress }
            val v4 = usable.firstOrNull { it is Inet4Address }
            return (v4 ?: usable.firstOrNull())?.hostAddress
        }
    }

    private companion object {
        const val TAG = "NsdAdbBrowser"
    }
}
