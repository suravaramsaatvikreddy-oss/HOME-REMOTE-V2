package com.homeremote.app.data

import org.json.JSONObject
import java.util.UUID

enum class DeviceType(val label: String, val defaultPort: Int) {
    LG_WEBOS("LG webOS TV", 3000),
    PC("Windows PC", 8765)
}

/**
 * A saved device profile.
 * @param token  LG: the "client-key" returned after pairing. PC: the receiver's access token.
 * @param mac    Optional MAC address (AA:BB:CC:DD:EE:FF) used for Wake-on-LAN.
 */
data class Device(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val type: DeviceType,
    val host: String,
    val port: Int,
    val token: String = "",
    val mac: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("type", type.name)
        .put("host", host).put("port", port).put("token", token).put("mac", mac)

    companion object {
        fun fromJson(o: JSONObject): Device {
            val type = runCatching { DeviceType.valueOf(o.getString("type")) }.getOrDefault(DeviceType.PC)
            return Device(
                id = o.optString("id", UUID.randomUUID().toString()),
                name = o.optString("name", "Device"),
                type = type,
                host = o.optString("host"),
                port = o.optInt("port", type.defaultPort),
                token = o.optString("token"),
                mac = o.optString("mac")
            )
        }
    }
}
