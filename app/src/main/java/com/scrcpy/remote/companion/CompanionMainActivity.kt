package com.scrcpy.remote.companion

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import rikka.shizuku.Shizuku

class CompanionMainActivity : ComponentActivity() {

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }

        val backend = PrivilegeBackend(applicationContext)

        setContent {
            MaterialTheme {
                val hostState by CompanionHostService.state.collectAsState()
                var status by remember { mutableStateOf(backend.probeStatus()) }
                var selectedMode by remember { mutableStateOf(HostMode.AUTO) }

                DisposableEffect(Unit) {
                    val listener = Shizuku.OnRequestPermissionResultListener { _, _ ->
                        status = backend.probeStatus()
                    }
                    Shizuku.addRequestPermissionResultListener(listener)
                    onDispose {
                        Shizuku.removeRequestPermissionResultListener(listener)
                    }
                }

                Scaffold(
                    topBar = {
                        TopAppBar(title = { Text("Scrcpy Watch Host") })
                    },
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("Privilege Status", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = when {
                                        status.shizukuRunning && status.shizukuGranted -> "Shizuku: Ready"
                                        status.shizukuRunning -> "Shizuku: Running (permission needed)"
                                        else -> "Shizuku: Not running"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = if (status.rootAvailable) "Root (su): Available" else "Root (su): Not found",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (status.shizukuRunning && !status.shizukuGranted) {
                                        OutlinedButton(onClick = { Shizuku.requestPermission(0) }) {
                                            Text("Grant Shizuku")
                                        }
                                    }
                                    OutlinedButton(onClick = { status = backend.probeStatus() }) {
                                        Text("Refresh")
                                    }
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HostMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = selectedMode == mode,
                                    onClick = { selectedMode = mode },
                                    label = { Text(mode.label) },
                                    enabled = !hostState.running && !hostState.starting,
                                )
                            }
                        }

                        if (hostState.running) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        "Hosting via ${hostState.backend?.label ?: ""}",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "Address: ${hostState.hostIp ?: "?"}:${hostState.port}",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        "Advertising _scrcpy-watch._tcp. on LAN — open Scrcpy Watch to connect without pairing.",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }

                        hostState.error?.let { err ->
                            Text(
                                text = err,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }

                        Button(
                            onClick = {
                                if (hostState.running || hostState.starting) {
                                    CompanionHostService.stop(this@CompanionMainActivity)
                                } else {
                                    CompanionHostService.start(this@CompanionMainActivity, selectedMode)
                                }
                            },
                            colors = if (hostState.running) {
                                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                when {
                                    hostState.starting -> "Starting…"
                                    hostState.running -> "Stop Host"
                                    else -> "Start Host"
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
