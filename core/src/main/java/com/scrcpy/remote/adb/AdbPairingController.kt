package com.scrcpy.remote.adb

import android.content.Context
import android.util.Log
import com.scrcpy.remote.core.R
import com.scrcpy.remote.data.SettingsValidation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

sealed interface AdbPairingState {
    data object Idle : AdbPairingState
    data object Pairing : AdbPairingState
    data class Success(val message: String) : AdbPairingState
    data class Failure(val message: String) : AdbPairingState
}

class AdbPairingController(
    context: Context,
    private val browser: NsdAdbBrowser,
    private val scope: CoroutineScope,
) {
    private val application = context.applicationContext
    private val lock = Any()
    private val _state = MutableStateFlow<AdbPairingState>(AdbPairingState.Idle)
    val state: StateFlow<AdbPairingState> = _state.asStateFlow()

    @Volatile private var requestId = 0L
    private var pairingJob: Job? = null

    fun pair(host: String, port: Int, code: String) {
        val invalid = SettingsValidation.endpointError(host, port)
            ?: if (code.length != 6 || code.any { it !in '0'..'9' }) {
                application.getString(R.string.adb_pair_code_six_digits)
            } else null
        startAttempt(invalid) { id -> runPairing(id, host, port, code) }
    }

    fun pairWithQr(qr: AdbQrPairing) {
        startAttempt(null) { id ->
            browser.start()
            val match = withTimeoutOrNull(QR_DISCOVERY_TIMEOUT_MS) {
                browser.services.first { services ->
                    services.any {
                        it.kind == AdbServiceKind.PAIRING &&
                            it.serviceName.equals(qr.serviceName, ignoreCase = true)
                    }
                }.first {
                    it.kind == AdbServiceKind.PAIRING &&
                        it.serviceName.equals(qr.serviceName, ignoreCase = true)
                }
            }
            if (id != requestId) return@startAttempt
            if (match == null) {
                _state.value = AdbPairingState.Failure(
                    application.getString(R.string.adb_pair_qr_not_found, qr.serviceName),
                )
                return@startAttempt
            }
            runPairing(id, match.host, match.port, qr.password)
        }
    }

    fun reset() {
        synchronized(lock) {
            requestId++
            pairingJob?.cancel()
            _state.value = AdbPairingState.Idle
        }
    }

    private fun startAttempt(invalid: String?, action: suspend (Long) -> Unit) {
        synchronized(lock) {
            if (pairingJob?.isCompleted == false) {
                if (pairingJob?.isCancelled == true) {
                    _state.value = AdbPairingState.Failure(
                        application.getString(R.string.adb_pair_still_finishing),
                    )
                }
                return
            }
            if (invalid != null) {
                _state.value = AdbPairingState.Failure(invalid)
                return
            }
            val id = ++requestId
            _state.value = AdbPairingState.Pairing
            pairingJob = scope.launch { action(id) }
        }
    }

    private suspend fun runPairing(id: Long, host: String, port: Int, code: String) {
        try {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val manager = AdbDeviceConnection.create(application)
                var pairingFailure: Exception? = null
                try {
                    currentCoroutineContext().ensureActive()
                    val paired = DeadlineCall.within(
                        timeoutMillis = PAIRING_TIMEOUT_MS,
                        name = "adb-pairing",
                        message = "Pairing did not finish within ${PAIRING_TIMEOUT_MS / 1000} s",
                        dispose = { _ -> runCatching { manager.close() } },
                    ) { manager.pair(host, port, code) }
                    if (!paired) throw PairingRejectedException()
                    currentCoroutineContext().ensureActive()
                } catch (error: Exception) {
                    pairingFailure = error
                    throw error
                } finally {
                    try {
                        manager.disconnect()
                    } catch (error: IOException) {
                        val original = pairingFailure
                        if (original != null) {
                            original.addSuppressed(error)
                        } else {
                            Log.w(TAG, "Disconnect after successful pairing failed", error)
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (id == requestId) {
                _state.value = AdbPairingState.Success(
                    application.getString(R.string.adb_pair_success, host),
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Pairing failed", error)
            if (id == requestId) {
                _state.value = AdbPairingState.Failure(
                    application.getString(
                        if (error is PairingRejectedException) {
                            R.string.adb_pair_rejected
                        } else {
                            R.string.adb_pair_failed
                        },
                    ),
                )
            }
        }
    }

    private class PairingRejectedException : IOException("The device rejected the pairing request")

    private companion object {
        const val TAG = "AdbPairingController"
        const val PAIRING_TIMEOUT_MS = 30_000L
        const val QR_DISCOVERY_TIMEOUT_MS = 120_000L
    }
}
