package com.scrcpy.remote.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.scrcpy.remote.companion.CompanionHostService
import com.scrcpy.remote.companion.HostMode
import com.scrcpy.remote.companion.PrivilegeBackend
import rikka.shizuku.Shizuku

@Composable
fun WatchHostCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val backend = remember(context) { PrivilegeBackend(context.applicationContext) }
    val hostState by CompanionHostService.state.collectAsState()
    var status by remember {
        mutableStateOf(
            com.scrcpy.remote.companion.PrivilegeStatus(
                shizukuRunning = false,
                shizukuGranted = false,
                rootAvailable = false,
            ),
        )
    }
    var selectedMode by rememberSaveable { mutableStateOf(HostMode.AUTO) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val prefs = remember(context) {
        context.applicationContext.getSharedPreferences("watch_host_prefs", android.content.Context.MODE_PRIVATE)
    }
    var securityEnabled by rememberSaveable {
        mutableStateOf(prefs.getBoolean("watch_host_security_enabled", true))
    }

    androidx.compose.runtime.LaunchedEffect(backend) {
        status = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            backend.probeStatus()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        CompanionHostService.start(context, selectedMode, securityEnabled = securityEnabled)
    }

    val scope = rememberCoroutineScope()
    DisposableEffect(backend) {
        val listener = Shizuku.OnRequestPermissionResultListener { _, _ ->
            scope.launch {
                status = withContext(Dispatchers.IO) { backend.probeStatus() }
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        onDispose {
            Shizuku.removeRequestPermissionResultListener(listener)
        }
    }

    val startOrStop: () -> Unit = {
        if (hostState.running || hostState.starting) {
            CompanionHostService.stop(context)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            CompanionHostService.start(context, selectedMode, securityEnabled = securityEnabled)
        }
    }

    val subtitle = when {
        hostState.running -> "Active · ${hostState.hostIp ?: "?"}:${hostState.port} (${hostState.backend?.label ?: ""})"
        hostState.starting -> "Starting…"
        hostState.error != null -> hostState.error!!
        status.shizukuRunning && status.shizukuGranted -> "Shizuku ready · Tap Start to host"
        status.rootAvailable -> "Root ready · Tap Start to host"
        status.shizukuRunning -> "Shizuku needs permission"
        else -> "Host this phone for Wear OS"
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (hostState.running) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        expanded = !expanded
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Watch,
                    contentDescription = null,
                    tint = if (hostState.running) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Watch Host",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            hostState.error != null && !hostState.running -> MaterialTheme.colorScheme.error
                            hostState.running -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = startOrStop,
                    colors = if (hostState.running) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                ) {
                    Text(
                        when {
                            hostState.starting -> "Starting"
                            hostState.running -> "Stop"
                            else -> "Start"
                        },
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = when {
                            status.shizukuRunning && status.shizukuGranted -> "Shizuku: Ready"
                            status.shizukuRunning -> "Shizuku: Running (permission needed)"
                            else -> "Shizuku: Not running"
                        } + " · " + if (status.rootAvailable) "Root: Available" else "Root: Not found",
                        style = MaterialTheme.typography.bodySmall,
                    )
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (status.shizukuRunning && !status.shizukuGranted) {
                            OutlinedButton(onClick = { Shizuku.requestPermission(0) }) {
                                Text("Grant Shizuku")
                            }
                        }
                        OutlinedButton(onClick = {
                            scope.launch {
                                status = withContext(Dispatchers.IO) { backend.probeStatus() }
                            }
                        }) {
                            Text("Refresh")
                        }
                        if (status.rootAvailable) {
                            OutlinedButton(onClick = {
                                scope.launch(Dispatchers.IO) { backend.resetDisplaySize() }
                            }) {
                                Text("Reset display size")
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Require Auth & TLS",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = if (securityEnabled) {
                                    "Encrypted LAN + Data Layer auto-auth"
                                } else {
                                    "Open LAN (no auth or encryption)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (securityEnabled) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = securityEnabled,
                            enabled = !hostState.running && !hostState.starting,
                            onCheckedChange = { checked ->
                                securityEnabled = checked
                                prefs.edit().putBoolean("watch_host_security_enabled", checked).apply()
                            },
                        )
                    }
                    if (hostState.running && hostState.securityEnabled && hostState.pin != null) {
                        Text(
                            text = "LAN PIN: ${hostState.pin}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (hostState.running) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Advertising _scrcpy-watch._tcp. on LAN & Wear Data Layer — open Scrcpy Watch to connect without pairing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }
    }
}
