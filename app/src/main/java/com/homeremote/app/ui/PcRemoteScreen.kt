package com.homeremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homeremote.app.AppViewModel
import com.homeremote.app.data.Device
import com.homeremote.app.net.ConnectionState

@Composable
fun PcRemoteScreen(vm: AppViewModel, device: Device, padding: PaddingValues) {
    val pc = vm.pc
    val state by pc.state.collectAsStateWithLifecycle()
    val ok = state is ConnectionState.Connected

    var sensitivity by remember { mutableFloatStateOf(1.8f) }
    var typed by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Pair<String, String>?>(null) } // label to action

    Column(
        Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ConnectionBar(state, device.name, onReconnect = { vm.connectSelected() })

        SectionTitle("Trackpad")
        Row(Modifier.fillMaxWidth().height(260.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier
                    .weight(1f).fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .pointerInput(ok) {
                        detectTapGestures(
                            onTap = { if (ok) pc.click("left") },
                            onLongPress = { if (ok) pc.click("right") }
                        )
                    }
                    .pointerInput(ok, sensitivity) {
                        var ax = 0f
                        var ay = 0f
                        detectDragGestures { change, drag ->
                            change.consume()
                            if (!ok) return@detectDragGestures
                            ax += drag.x * sensitivity
                            ay += drag.y * sensitivity
                            val ix = ax.toInt()
                            val iy = ay.toInt()
                            ax -= ix
                            ay -= iy
                            if (ix != 0 || iy != 0) pc.mouseMove(ix, iy)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("Drag to move · tap = click · long-press = right-click",
                    style = MaterialTheme.typography.bodySmall)
            }
            Box(
                Modifier
                    .width(48.dp).fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .pointerInput(ok) {
                        detectVerticalDragGestures { change, dy ->
                            change.consume()
                            if (ok) pc.scroll((dy * 3).toInt())
                        }
                    },
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.UnfoldMore, "Scroll") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Speed", style = MaterialTheme.typography.labelMedium)
            Slider(sensitivity, { sensitivity = it }, valueRange = 0.8f..4f, modifier = Modifier.weight(1f).padding(start = 12.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextKey("Left click", ok, Modifier.weight(1f)) { pc.click("left") }
            TextKey("Middle", ok, Modifier.weight(1f)) { pc.click("middle") }
            TextKey("Right click", ok, Modifier.weight(1f)) { pc.click("right") }
        }

        SectionTitle("Keyboard")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(typed, { typed = it }, label = { Text("Text to type on PC") },
                modifier = Modifier.weight(1f), singleLine = true)
            Button(enabled = ok && typed.isNotEmpty(), onClick = { pc.text(typed); typed = "" }) { Text("Send") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextKey("Enter", ok) { pc.key("enter") }
            TextKey("Backspace", ok) { pc.key("backspace") }
            TextKey("Esc", ok) { pc.key("esc") }
            TextKey("Tab", ok) { pc.key("tab") }
            TextKey("Space", ok) { pc.key("space") }
            TextKey("Delete", ok) { pc.key("delete") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextKey("←", ok) { pc.key("left") }
            TextKey("↑", ok) { pc.key("up") }
            TextKey("↓", ok) { pc.key("down") }
            TextKey("→", ok) { pc.key("right") }
            TextKey("Win", ok) { pc.key("win") }
            TextKey("Alt+Tab", ok) { pc.combo("alt", "tab") }
            TextKey("Ctrl+C", ok) { pc.combo("ctrl", "c") }
            TextKey("Ctrl+V", ok) { pc.combo("ctrl", "v") }
            TextKey("Ctrl+Z", ok) { pc.combo("ctrl", "z") }
            TextKey("Win+D", ok) { pc.combo("win", "d") }
            TextKey("F5", ok) { pc.key("f5") }
            TextKey("F11", ok) { pc.key("f11") }
        }

        SectionTitle("Media")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconKey(Icons.Default.SkipPrevious, "Previous", ok) { pc.key("prev") }
            IconKey(Icons.Default.PlayArrow, "Play / pause", ok) { pc.key("play_pause") }
            IconKey(Icons.Default.Stop, "Stop", ok) { pc.key("stop") }
            IconKey(Icons.Default.SkipNext, "Next", ok) { pc.key("next") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconKey(Icons.Default.VolumeDown, "Volume down", ok) { pc.key("volume_down") }
            IconKey(Icons.Default.VolumeOff, "Mute", ok) { pc.key("mute") }
            IconKey(Icons.Default.VolumeUp, "Volume up", ok) { pc.key("volume_up") }
        }

        SectionTitle("Power")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextKey("Lock", ok, Modifier.weight(1f)) { pc.power("lock") }
            TextKey("Screen off", ok, Modifier.weight(1f)) { pc.power("screen_off") }
            TextKey("Sleep", ok, Modifier.weight(1f)) { confirm = "Put the PC to sleep?" to "sleep" }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextKey("Shut down", ok, Modifier.weight(1f)) { confirm = "Shut down the PC?" to "shutdown" }
            TextKey("Restart", ok, Modifier.weight(1f)) { confirm = "Restart the PC?" to "restart" }
            TextKey("Cancel", ok, Modifier.weight(1f)) { pc.power("cancel") }
        }
        if (device.mac.isNotBlank()) {
            TextKey("Wake PC (Wake-on-LAN)", true, Modifier.fillMaxWidth()) { vm.wake(device) }
        }
        Spacer(Modifier.height(24.dp))
    }

    confirm?.let { (label, action) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(label) },
            text = { if (action != "sleep") Text("Shutdown/restart starts after ~5 seconds; press “Cancel” to abort.") },
            confirmButton = { TextButton(onClick = { pc.power(action); confirm = null }) { Text("Yes") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("No") } }
        )
    }
}
