@file:OptIn(ExperimentalMaterial3Api::class)

package com.homeremote.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homeremote.app.AppViewModel
import com.homeremote.app.net.HostKind
import com.homeremote.app.net.NetHost

@Composable
fun NetworkScanScreen(vm: AppViewModel, onBack: () -> Unit) {
    val hosts by vm.netHosts.collectAsStateWithLifecycle()
    val running by vm.netRunning.collectAsStateWithLifecycle()
    val progress by vm.netProgress.collectAsStateWithLifecycle()
    val info by vm.netInfo.collectAsStateWithLifecycle()
    val saved by vm.devices.collectAsStateWithLifecycle()
    var tokenFor by remember { mutableStateOf<NetHost?>(null) }

    LaunchedEffect(Unit) { vm.startNetScan() }
    DisposableEffect(Unit) { onDispose { vm.stopNetScan() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Find devices on network") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton(onClick = { vm.startNetScan() }, enabled = !running) { Icon(Icons.Default.Refresh, "Rescan") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)) {
            info?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Spacer(Modifier.height(8.dp))
            if (running) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Text("Scanning your router’s network (Wi-Fi + wired)…", style = MaterialTheme.typography.labelMedium)
            } else {
                Text("${hosts.size} device(s) found", style = MaterialTheme.typography.labelMedium)
            }
            Spacer(Modifier.height(8.dp))

            if (hosts.isEmpty() && !running) {
                Text(
                    "Nothing found.\n\n• Phone and devices must be on the same router/subnet (not guest Wi-Fi).\n" +
                        "• Turn the TV on (not deep standby) and enable LG Connect Apps.\n" +
                        "• On Windows allow the receiver through the firewall (see README) or run it first.\n" +
                        "• Otherwise add the device by IP in the device list.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(hosts, key = { it.ip }) { h ->
                    val already = saved.any { it.host == h.ip }
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (h.kind == HostKind.LG_TV) Icons.Default.Tv else Icons.Default.Computer,
                                null, modifier = Modifier.size(30.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    when (h.kind) {
                                        HostKind.LG_TV -> if (h.verified) "LG webOS TV" else "Possible LG TV"
                                        HostKind.HOMEREMOTE_PC -> "PC / laptop · receiver ready"
                                        HostKind.WINDOWS_PC -> "Windows PC / laptop"
                                    },
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    listOfNotNull(h.ip, h.hostname, h.mac).joinToString("  ·  "),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (h.kind == HostKind.WINDOWS_PC) {
                                    Text(
                                        "Receiver not detected – run pc_receiver.py on it",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.tertiary
                                    )
                                }
                            }
                            if (already) {
                                Text("Saved", style = MaterialTheme.typography.labelMedium)
                            } else {
                                FilledTonalButton(onClick = {
                                    if (h.deviceType == com.homeremote.app.data.DeviceType.PC) tokenFor = h
                                    else vm.addScanned(h)
                                }) { Text("Add") }
                            }
                        }
                    }
                }
            }
        }
    }

    tokenFor?.let { h ->
        var token by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { tokenFor = null },
            title = { Text("Add ${h.hostname ?: h.ip}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter the token printed by pc_receiver.py (you can also add it later via Edit).")
                    OutlinedTextField(token, { token = it.trim() }, label = { Text("Receiver token") }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { vm.addScanned(h, token); tokenFor = null }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { tokenFor = null }) { Text("Cancel") } }
        )
    }
}
