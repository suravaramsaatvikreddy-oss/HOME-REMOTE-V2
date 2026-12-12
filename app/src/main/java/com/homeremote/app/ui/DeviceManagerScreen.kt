@file:OptIn(ExperimentalMaterial3Api::class)

package com.homeremote.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homeremote.app.AppViewModel
import com.homeremote.app.data.Device
import com.homeremote.app.data.DeviceType

@Composable
fun DeviceManagerScreen(vm: AppViewModel, onOpenRemote: () -> Unit, onScan: () -> Unit) {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val selectedId by vm.selectedId.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Device?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Device?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("My devices") },
                actions = {
                    TextButton(onClick = onScan) {
                        Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Find on network")
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Add device") }
            )
        }
    ) { padding ->
        if (devices.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        "No devices yet.\nScan your network to find TVs and laptops automatically, or add one by IP.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Button(onClick = onScan) { Text("Find devices on network") }
                }
            }
        } else {
            LazyColumn(
                Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(devices, key = { it.id }) { d ->
                    val selected = d.id == selectedId
                    OutlinedCard(
                        border = BorderStroke(
                            if (selected) 2.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier.fillMaxWidth().clickable {
                            vm.select(d)
                            onOpenRemote()
                        }
                    ) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (d.type == DeviceType.LG_WEBOS) Icons.Default.Tv else Icons.Default.Computer,
                                contentDescription = d.type.label,
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(Modifier.width(16.dp))
                            Column(Modifier.weight(1f)) {
                                Text(d.name, style = MaterialTheme.typography.titleMedium)
                                Text("${d.type.label} · ${d.host}:${d.port}", style = MaterialTheme.typography.bodySmall)
                                val status = when {
                                    d.token.isNotBlank() && d.type == DeviceType.LG_WEBOS -> "Paired"
                                    d.token.isNotBlank() -> "Token saved"
                                    d.type == DeviceType.LG_WEBOS -> "Not paired yet"
                                    else -> "No token"
                                }
                                Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = { editing = d }) { Icon(Icons.Default.Edit, "Edit") }
                            IconButton(onClick = { deleting = d }) { Icon(Icons.Default.Delete, "Delete") }
                        }
                    }
                }
            }
        }
    }

    if (adding) {
        DeviceEditDialog(vm, initial = null, onDismiss = { adding = false; vm.clearScan() }) {
            vm.save(it); adding = false; vm.clearScan()
        }
    }
    editing?.let { d ->
        DeviceEditDialog(vm, initial = d, onDismiss = { editing = null; vm.clearScan() }) {
            vm.save(it); editing = null; vm.clearScan()
        }
    }
    deleting?.let { d ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete “${d.name}”?") },
            text = { Text("The saved profile and pairing key will be removed from this phone.") },
            confirmButton = { TextButton(onClick = { vm.delete(d); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun DeviceEditDialog(
    vm: AppViewModel,
    initial: Device?,
    onDismiss: () -> Unit,
    onSave: (Device) -> Unit
) {
    var type by remember { mutableStateOf(initial?.type ?: DeviceType.LG_WEBOS) }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf((initial?.port ?: type.defaultPort).toString()) }
    var token by remember { mutableStateOf(initial?.token ?: "") }
    var mac by remember { mutableStateOf(initial?.mac ?: "") }
    var error by remember { mutableStateOf<String?>(null) }

    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val results by vm.scanResults.collectAsStateWithLifecycle()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add device" else "Edit device") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DeviceType.values().forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            if (port == type.defaultPort.toString()) port = t.defaultPort.toString()
                            type = t
                            vm.clearScan()
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = type == t, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Text(t.label)
                    }
                }
                OutlinedButton(onClick = { vm.scan(type) }, enabled = !scanning) {
                    Icon(Icons.Default.Search, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (scanning) "Scanning…" else "Scan network")
                }
                results.forEach { f ->
                    TextButton(onClick = {
                        host = f.host; port = f.port.toString()
                        if (name.isBlank()) name = f.name
                    }) { Text("${f.name}  (${f.host})") }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    host, { host = it.trim() }, label = { Text("IP address") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    port, { port = it.filter(Char::isDigit) }, label = { Text("Port") }, singleLine = true,
                    supportingText = {
                        Text(if (type == DeviceType.LG_WEBOS) "3000 (ws) or 3001 (wss, newer TVs)" else "Receiver default: 8765")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    token, { token = it.trim() },
                    label = { Text(if (type == DeviceType.LG_WEBOS) "Pairing key (auto-filled)" else "Receiver token") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    mac, { mac = it.trim() }, label = { Text("MAC address (optional, for Wake-on-LAN)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val p = port.toIntOrNull()
                error = when {
                    name.isBlank() -> "Enter a name"
                    host.isBlank() -> "Enter the IP address"
                    p == null || p !in 1..65535 -> "Enter a valid port (1-65535)"
                    else -> null
                }
                if (error == null) {
                    val base = initial ?: Device(name = name, type = type, host = host, port = p!!)
                    onSave(base.copy(name = name.trim(), type = type, host = host, port = p!!, token = token, mac = mac))
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
