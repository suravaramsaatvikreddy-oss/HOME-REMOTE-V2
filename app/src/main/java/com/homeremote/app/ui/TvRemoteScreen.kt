package com.homeremote.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.homeremote.app.AppViewModel
import com.homeremote.app.data.Device
import com.homeremote.app.net.ConnectionState
import com.homeremote.app.net.LgTvClient
import com.homeremote.app.net.TvApp
import com.homeremote.app.net.TvChannel
import com.homeremote.app.net.TvInput

private val KNOWN_APPS = mapOf(
    "netflix" to "Netflix", "youtube.leanback.v4" to "YouTube", "amazon" to "Prime Video",
    "com.webos.app.home" to "Home", "com.webos.app.livetv" to "Live TV", "com.webos.app.browser" to "Web Browser",
    "com.webos.app.hdmi1" to "HDMI 1", "com.webos.app.hdmi2" to "HDMI 2", "com.webos.app.hdmi3" to "HDMI 3",
    "com.webos.app.externalinput.av1" to "AV 1", "com.webos.app.settings" to "Settings",
    "disney" to "Disney+", "spotify-beehive" to "Spotify"
)

@Composable
fun TvRemoteScreen(vm: AppViewModel, device: Device, padding: PaddingValues) {
    val tv = vm.tv
    val state by tv.state.collectAsStateWithLifecycle()
    val ok = state is ConnectionState.Connected
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Remote", "Touch & keys", "Apps & inputs", "Settings")

    Column(Modifier.padding(padding).fillMaxSize()) {
        Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
            ConnectionBar(
                state, device.name,
                onReconnect = { vm.connectSelected() },
                onForgetPairing = { vm.forgetPairingAndReconnect() }
            )
        }
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            tabs.forEachIndexed { i, t ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t, maxLines = 1) })
            }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (tab) {
                0 -> RemoteTab(vm, device, tv, ok)
                1 -> TouchKeysTab(tv, ok)
                2 -> AppsTab(tv, ok)
                else -> SettingsTab(vm, device, tv, ok)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ------------------------------------------------------------------------ tab 1: remote

@Composable
private fun RemoteTab(vm: AppViewModel, device: Device, tv: LgTvClient, ok: Boolean) {
    val volume by tv.volume.collectAsStateWithLifecycle()
    val muted by tv.muted.collectAsStateWithLifecycle()
    val fg by tv.foregroundApp.collectAsStateWithLifecycle()
    var dragging by remember { mutableStateOf<Float?>(null) }

    fg?.let {
        Text("Now on TV: ${KNOWN_APPS[it] ?: it}", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary)
    }

    SectionTitle("Power")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextKey("Power off", ok, Modifier.weight(1f)) { tv.powerOff() }
        TextKey("Screen off", ok, Modifier.weight(1f)) { tv.screenOff() }
        TextKey("Screen on", ok, Modifier.weight(1f)) { tv.screenOn() }
    }
    if (device.mac.isNotBlank()) {
        TextKey("Power on (Wake-on-LAN)", true, Modifier.fillMaxWidth()) { vm.wake(device) }
    } else {
        Text("Connect once and the TV’s MAC is saved automatically for Wake-on-LAN.",
            style = MaterialTheme.typography.bodySmall)
    }

    SectionTitle("Volume & channel")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp, null)
        Slider(
            value = dragging ?: volume.coerceAtLeast(0).toFloat(),
            onValueChange = { dragging = it },
            onValueChangeFinished = { dragging?.let { tv.setVolume(it.toInt()) }; dragging = null },
            valueRange = 0f..100f, enabled = ok,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
        )
        Text("${(dragging ?: volume.coerceAtLeast(0).toFloat()).toInt()}")
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            IconKey(Icons.Default.VolumeUp, "Volume up", ok) { tv.volumeUp() }
            IconKey(Icons.Default.VolumeOff, "Mute", ok) { tv.toggleMute() }
            IconKey(Icons.Default.VolumeDown, "Volume down", ok) { tv.volumeDown() }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            IconKey(Icons.Default.KeyboardArrowUp, "Channel up", ok) { tv.channelUp() }
            Text("CH", style = MaterialTheme.typography.labelMedium)
            IconKey(Icons.Default.KeyboardArrowDown, "Channel down", ok) { tv.channelDown() }
        }
    }

    SectionTitle("Navigation")
    IconKey(Icons.Default.KeyboardArrowUp, "Up", ok) { tv.sendButton("UP") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconKey(Icons.Default.KeyboardArrowLeft, "Left", ok) { tv.sendButton("LEFT") }
        FilledIconButton(onClick = { tv.sendButton("ENTER") }, enabled = ok, modifier = Modifier.size(72.dp)) {
            Text("OK", style = MaterialTheme.typography.titleMedium)
        }
        IconKey(Icons.Default.KeyboardArrowRight, "Right", ok) { tv.sendButton("RIGHT") }
    }
    IconKey(Icons.Default.KeyboardArrowDown, "Down", ok) { tv.sendButton("DOWN") }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextKey("Back", ok, Modifier.weight(1f)) { tv.sendButton("BACK") }
        TextKey("Home", ok, Modifier.weight(1f)) { tv.sendButton("HOME") }
        TextKey("Menu", ok, Modifier.weight(1f)) { tv.sendButton("MENU") }
        TextKey("Exit", ok, Modifier.weight(1f)) { tv.sendButton("EXIT") }
    }

    SectionTitle("Media")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        IconKey(Icons.Default.FastRewind, "Rewind", ok) { tv.rewind() }
        IconKey(Icons.Default.PlayArrow, "Play", ok) { tv.play() }
        IconKey(Icons.Default.Pause, "Pause", ok) { tv.pause() }
        IconKey(Icons.Default.Stop, "Stop", ok) { tv.stop() }
        IconKey(Icons.Default.FastForward, "Fast forward", ok) { tv.fastForward() }
    }
}

// ------------------------------------------------------------------------ tab 2: touchpad, keyboard, numbers

@Composable
private fun TouchKeysTab(tv: LgTvClient, ok: Boolean) {
    var sens by remember { mutableFloatStateOf(1.6f) }
    var text by remember { mutableStateOf("") }

    SectionTitle("TV touchpad (works like the Magic Remote pointer)")
    Row(Modifier.fillMaxWidth().height(220.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .pointerInput(ok) { detectTapGestures(onTap = { if (ok) tv.pointerClick() }) }
                .pointerInput(ok, sens) {
                    var ax = 0f
                    var ay = 0f
                    detectDragGestures { change, drag ->
                        change.consume()
                        if (!ok) return@detectDragGestures
                        ax += drag.x * sens; ay += drag.y * sens
                        val ix = ax.toInt(); val iy = ay.toInt()
                        ax -= ix; ay -= iy
                        if (ix != 0 || iy != 0) tv.pointerMove(ix, iy)
                    }
                },
            contentAlignment = Alignment.Center
        ) { Text("Drag = move cursor · tap = click", style = MaterialTheme.typography.bodySmall) }
        Box(
            Modifier.width(48.dp).fillMaxHeight().clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .pointerInput(ok) {
                    detectVerticalDragGestures { change, dy ->
                        change.consume()
                        if (ok) tv.pointerScroll(dy.toInt())
                    }
                },
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Default.UnfoldMore, "Scroll") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Speed", style = MaterialTheme.typography.labelMedium)
        Slider(sens, { sens = it }, valueRange = 0.6f..4f, modifier = Modifier.weight(1f).padding(start = 12.dp))
    }

    SectionTitle("Type on TV (focus a text field on the TV first)")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { text = it }, label = { Text("Text") }, singleLine = true, modifier = Modifier.weight(1f))
        Button(enabled = ok && text.isNotEmpty(), onClick = { tv.typeText(text); text = "" }) { Text("Send") }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextKey("⌫ Delete", ok, Modifier.weight(1f)) { tv.backspace() }
        TextKey("Enter", ok, Modifier.weight(1f)) { tv.imeEnter() }
    }

    SectionTitle("Number pad")
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"))
    rows.forEach { r ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            r.forEach { n -> TextKey(n, ok, Modifier.weight(1f)) { tv.sendButton(n) } }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextKey("–", ok, Modifier.weight(1f)) { tv.sendButton("DASH") }
        TextKey("0", ok, Modifier.weight(1f)) { tv.sendButton("0") }
        TextKey("*", ok, Modifier.weight(1f)) { tv.sendButton("ASTERISK") }
    }

    SectionTitle("Colour keys & info")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("RED" to Color(0xFFD32F2F), "GREEN" to Color(0xFF388E3C), "YELLOW" to Color(0xFFFBC02D), "BLUE" to Color(0xFF1976D2))
            .forEach { (name, c) ->
                Button(
                    onClick = { tv.sendButton(name) }, enabled = ok, modifier = Modifier.weight(1f).height(40.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c)
                ) { }
            }
    }
    TextKey("Info", ok, Modifier.fillMaxWidth()) { tv.sendButton("INFO") }
}

// ------------------------------------------------------------------------ tab 3: apps, inputs, channels, URL

@Composable
private fun AppsTab(tv: LgTvClient, ok: Boolean) {
    var apps by remember { mutableStateOf<List<TvApp>?>(null) }
    var inputs by remember { mutableStateOf<List<TvInput>?>(null) }
    var channels by remember { mutableStateOf<List<TvChannel>?>(null) }
    var showChannels by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    val fg by tv.foregroundApp.collectAsStateWithLifecycle()

    SectionTitle("Quick launch")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextKey("Netflix", ok, Modifier.weight(1f)) { tv.launchApp("netflix") }
        TextKey("YouTube", ok, Modifier.weight(1f)) { tv.launchApp("youtube.leanback.v4") }
        TextKey("Prime", ok, Modifier.weight(1f)) { tv.launchApp("amazon") }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextKey("Live TV", ok, Modifier.weight(1f)) { tv.launchApp("com.webos.app.livetv") }
        TextKey("Browser", ok, Modifier.weight(1f)) { tv.launchApp("com.webos.app.browser") }
        TextKey("Settings", ok, Modifier.weight(1f)) { tv.launchApp("com.webos.app.settings") }
    }
    fg?.let { id ->
        TextKey("Close current app (${KNOWN_APPS[id] ?: id})", ok, Modifier.fillMaxWidth()) { tv.closeApp(id) }
    }

    SectionTitle("Open link on TV")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(url, { url = it.trim() }, label = { Text("YouTube or web URL") }, singleLine = true, modifier = Modifier.weight(1f))
        Button(enabled = ok && url.isNotEmpty(), onClick = { tv.openUrl(url) }) { Text("Open") }
    }

    SectionTitle("Inputs")
    TextKey("Load inputs from TV", ok, Modifier.fillMaxWidth()) { tv.listInputs { inputs = it } }
    inputs?.forEach { i ->
        TextKey(i.label + if (i.connected) "  ●" else "", ok, Modifier.fillMaxWidth()) { tv.switchInput(i.id) }
    }

    SectionTitle("Channels")
    TextKey("Browse channel list", ok, Modifier.fillMaxWidth()) {
        channels = null; showChannels = true; tv.listChannels { channels = it }
    }

    SectionTitle("Installed apps")
    TextKey("Load all apps", ok, Modifier.fillMaxWidth()) { tv.listApps { apps = it } }
    apps?.forEach { a ->
        TextKey(a.title, ok, Modifier.fillMaxWidth()) { tv.launchApp(a.id) }
    }

    if (showChannels) {
        AlertDialog(
            onDismissRequest = { showChannels = false },
            title = { Text("Channels") },
            text = {
                val list = channels
                when {
                    list == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    list.isEmpty() -> Text("No channels returned (TV may be on an external input or have no tuner channels).")
                    else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(list, key = { it.id }) { c ->
                            TextButton(onClick = { tv.openChannel(c.id); showChannels = false }, modifier = Modifier.fillMaxWidth()) {
                                Text("${c.number}  ${c.name}", modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showChannels = false }) { Text("Close") } }
        )
    }
}

// ------------------------------------------------------------------------ tab 4: settings & info

@Composable
private fun SettingsTab(vm: AppViewModel, device: Device, tv: LgTvClient, ok: Boolean) {
    var info by remember { mutableStateOf<String?>(null) }
    var showToast by remember { mutableStateOf(false) }
    var toastText by remember { mutableStateOf("Hello from HomeRemote") }

    SectionTitle("Picture mode")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("vivid", "standard", "eco", "cinema", "sports", "game", "expert1", "expert2").forEach { m ->
            TextKey(m.replaceFirstChar { it.uppercase() }, ok) { tv.setPictureMode(m) }
        }
    }

    SectionTitle("Sound output")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            "TV speaker" to "tv_speaker", "HDMI ARC" to "external_arc", "Optical" to "external_optical",
            "Bluetooth" to "bt_soundbar", "Headphone" to "headphone", "Line out" to "lineout"
        ).forEach { (label, out) -> TextKey(label, ok) { tv.setSoundOutput(out) } }
    }

    SectionTitle("3D")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextKey("3D on", ok, Modifier.weight(1f)) { tv.set3d(true) }
        TextKey("3D off", ok, Modifier.weight(1f)) { tv.set3d(false) }
    }

    SectionTitle("Tools")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextKey("TV info", ok, Modifier.weight(1f)) { info = "Loading…"; tv.getTvInfo { info = it } }
        TextKey("Show message", ok, Modifier.weight(1f)) { showToast = true }
    }
    Text(
        "Some settings (picture mode, sound output, 3D) are only accepted by certain models/firmware; " +
            "if the TV ignores one, that model does not expose it over the network.",
        style = MaterialTheme.typography.bodySmall
    )

    info?.let {
        AlertDialog(
            onDismissRequest = { info = null },
            title = { Text(device.name) },
            text = { Text("$it\nAddress: ${device.host}:${device.port}${if (device.mac.isNotBlank()) "\nMAC: ${device.mac}" else ""}") },
            confirmButton = { TextButton(onClick = { info = null }) { Text("OK") } }
        )
    }
    if (showToast) {
        AlertDialog(
            onDismissRequest = { showToast = false },
            title = { Text("Show message on TV") },
            text = { OutlinedTextField(toastText, { toastText = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { tv.toast(toastText); showToast = false }) { Text("Send") } },
            dismissButton = { TextButton(onClick = { showToast = false }) { Text("Cancel") } }
        )
    }
}
