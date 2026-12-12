package com.homeremote.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/** Persists device profiles (incl. pairing keys) in private SharedPreferences. */
class DeviceRepository(context: Context) {
    private val prefs = context.getSharedPreferences("devices", Context.MODE_PRIVATE)

    private val _devices = MutableStateFlow(load())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _selectedId = MutableStateFlow(prefs.getString(KEY_SELECTED, null))
    val selectedId: StateFlow<String?> = _selectedId.asStateFlow()

    fun upsert(device: Device) {
        val list = _devices.value.toMutableList()
        val i = list.indexOfFirst { it.id == device.id }
        if (i >= 0) list[i] = device else list.add(device)
        save(list)
    }

    fun delete(id: String) {
        save(_devices.value.filterNot { it.id == id })
        if (_selectedId.value == id) select(null)
    }

    fun select(id: String?) {
        _selectedId.value = id
        prefs.edit().putString(KEY_SELECTED, id).apply()
    }

    fun updateToken(id: String, token: String) {
        _devices.value.firstOrNull { it.id == id }?.let { upsert(it.copy(token = token)) }
    }

    fun updateMac(id: String, mac: String) {
        _devices.value.firstOrNull { it.id == id }?.let { if (it.mac.isBlank()) upsert(it.copy(mac = mac)) }
    }

    fun current(): Device? = _devices.value.firstOrNull { it.id == _selectedId.value }

    private fun save(list: List<Device>) {
        _devices.value = list
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_DEVICES, arr.toString()).apply()
    }

    private fun load(): List<Device> = runCatching {
        val arr = JSONArray(prefs.getString(KEY_DEVICES, "[]"))
        (0 until arr.length()).map { Device.fromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private companion object {
        const val KEY_DEVICES = "devices_json"
        const val KEY_SELECTED = "selected_id"
    }
}
