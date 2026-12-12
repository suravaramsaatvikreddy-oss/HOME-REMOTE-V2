@file:OptIn(ExperimentalMaterial3Api::class)

package com.homeremote.app.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homeremote.app.AppViewModel
import com.homeremote.app.data.DeviceType

@Composable
fun RemoteScreen(vm: AppViewModel, onBack: () -> Unit) {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val selectedId by vm.selectedId.collectAsStateWithLifecycle()
    val device = devices.firstOrNull { it.id == selectedId }

    // Connect when the screen opens (or the selected device changes); disconnect when leaving.
    LaunchedEffect(selectedId) { vm.connectSelected() }
    DisposableEffect(Unit) { onDispose { vm.disconnectAll() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(device?.name ?: "Remote") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                }
            )
        }
    ) { padding ->
        when (device?.type) {
            DeviceType.LG_WEBOS -> TvRemoteScreen(vm, device, padding)
            DeviceType.PC -> PcRemoteScreen(vm, device, padding)
            null -> androidx.compose.foundation.layout.Box(
                Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center
            ) { Text("No device selected") }
        }
    }
}
