package com.homeremote.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.homeremote.app.net.ConnectionState

@Composable
fun IconKey(
    icon: ImageVector,
    desc: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    FilledTonalIconButton(onClick = onClick, enabled = enabled, modifier = modifier.size(58.dp)) {
        Icon(icon, contentDescription = desc)
    }
}

@Composable
fun TextKey(
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    ) { Text(text, maxLines = 1) }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    )
}

@Composable
fun ConnectionBar(
    state: ConnectionState,
    deviceName: String,
    onReconnect: () -> Unit,
    onForgetPairing: (() -> Unit)? = null
) {
    val (text, isError) = when (state) {
        ConnectionState.Disconnected -> "Disconnected from $deviceName" to false
        ConnectionState.Connecting -> "Connecting to $deviceName…" to false
        ConnectionState.WaitingForPairing -> "Accept the pairing request on your TV screen…" to false
        ConnectionState.Connected -> "Connected to $deviceName" to false
        is ConnectionState.Error -> state.message to true
    }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isError) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.secondaryContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state == ConnectionState.Connecting || state == ConnectionState.WaitingForPairing) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            if (state is ConnectionState.Error || state == ConnectionState.Disconnected) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onReconnect) { Text("Reconnect") }
                    if (state is ConnectionState.Error && onForgetPairing != null) {
                        OutlinedButton(onClick = onForgetPairing) { Text("Re-pair") }
                    }
                }
            }
        }
    }
}
