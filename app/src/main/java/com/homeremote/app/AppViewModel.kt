package com.homeremote.app

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.homeremote.app.data.Device
import com.homeremote.app.data.DeviceRepository
import com.homeremote.app.data.DeviceType
import com.homeremote.app.net.Discovery
import com.homeremote.app.net.FoundDevice
import com.homeremote.app.net.LgTvClient
import com.homeremote.app.net.PcClient
import com.homeremote.app.net.WakeOnLan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import com.homeremote.app.net.HostKind
import com.homeremote.app.net.NetHost
import com.homeremote.app.net.NetworkScanner
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val repo = DeviceRepository(app)
    val devices = repo.devices
    val selectedId = repo.selectedId

    val tv = LgTvClient()
    val pc = PcClient(viewModelScope)

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private val _scanResults = MutableStateFlow<List<FoundDevice>>(emptyList())
    val scanResults: StateFlow<List<FoundDevice>> = _scanResults.asStateFlow()

    // ---- full-network scan (TVs + laptops on Wi-Fi or wired)
    private val _netHosts = MutableStateFlow<List<NetHost>>(emptyList())
    val netHosts: StateFlow<List<NetHost>> = _netHosts.asStateFlow()
    private val _netRunning = MutableStateFlow(false)
    val netRunning: StateFlow<Boolean> = _netRunning.asStateFlow()
    private val _netProgress = MutableStateFlow(0f)
    val netProgress: StateFlow<Float> = _netProgress.asStateFlow()
    private val _netInfo = MutableStateFlow<String?>(null)
    val netInfo: StateFlow<String?> = _netInfo.asStateFlow()
    private var netJob: Job? = null

    init {
        // Persist the pairing key and the TV's MAC (for Wake-on-LAN) as soon as the TV reports them.
        tv.onClientKey = { id, key -> repo.updateToken(id, key) }
        tv.onMacAddress = { id, mac -> repo.updateMac(id, mac) }
    }

    fun startNetScan() {
        if (_netRunning.value) return
        netJob = viewModelScope.launch {
            _netRunning.value = true
            _netHosts.value = emptyList()
            _netProgress.value = 0f
            _netInfo.value = "Detecting network…"
            val info = withContext(Dispatchers.IO) {
                NetworkScanner.scan(
                    onProgress = { done, total -> _netProgress.value = done.toFloat() / total },
                    onFound = { h ->
                        _netHosts.update { list ->
                            (list.filterNot { it.ip == h.ip } + h)
                                .sortedBy { it.ip.substringAfterLast('.').toIntOrNull() ?: 0 }
                        }
                    }
                )
            }
            _netInfo.value = info?.label ?: "Not connected to a Wi-Fi/LAN network"
            _netRunning.value = false
        }
    }

    fun stopNetScan() {
        netJob?.cancel()
        _netRunning.value = false
    }

    /** Saves a scanned host as a device profile (PC: optional receiver token). */
    fun addScanned(host: NetHost, token: String = "") {
        val name = host.hostname?.substringBefore('.')?.takeIf { it.isNotBlank() }
            ?: if (host.kind == HostKind.LG_TV) "LG TV ${host.ip.substringAfterLast('.')}" else "PC ${host.ip.substringAfterLast('.')}"
        repo.upsert(
            Device(
                name = name, type = host.deviceType, host = host.ip,
                port = host.suggestedPort, token = token, mac = host.mac.orEmpty()
            )
        )
        toast("Added $name")
    }

    fun select(device: Device) = repo.select(device.id)

    fun save(device: Device) = repo.upsert(device)

    fun delete(device: Device) {
        if (repo.selectedId.value == device.id) disconnectAll()
        repo.delete(device.id)
    }

    /** (Re)connects to the currently selected device using the freshest saved data. */
    fun connectSelected() {
        val d = repo.current() ?: return
        when (d.type) {
            DeviceType.LG_WEBOS -> { pc.disconnect(); tv.connect(d) }
            DeviceType.PC -> { tv.disconnect(); pc.connect(d) }
        }
    }

    fun disconnectAll() {
        tv.disconnect()
        pc.disconnect()
    }

    /** Clears the saved pairing key and reconnects so the TV shows the pairing prompt again. */
    fun forgetPairingAndReconnect() {
        val d = repo.current() ?: return
        repo.updateToken(d.id, "")
        connectSelected()
    }

    fun wake(device: Device) {
        viewModelScope.launch {
            val err = WakeOnLan.send(device.mac)
            toast(err ?: "Wake-on-LAN packet sent")
        }
    }

    fun scan(type: DeviceType) {
        if (_scanning.value) return
        viewModelScope.launch {
            _scanning.value = true
            _scanResults.value = emptyList()
            _scanResults.value = Discovery.scan(type)
            _scanning.value = false
            if (_scanResults.value.isEmpty()) toast("No devices found - enter the IP address manually")
        }
    }

    fun clearScan() { _scanResults.value = emptyList() }

    private fun toast(msg: String) =
        Toast.makeText(getApplication(), msg, Toast.LENGTH_SHORT).show()

    override fun onCleared() {
        disconnectAll()
        super.onCleared()
    }
}
