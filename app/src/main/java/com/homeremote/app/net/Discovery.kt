package com.homeremote.app.net

import com.homeremote.app.data.DeviceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

data class FoundDevice(val name: String, val host: String, val port: Int, val type: DeviceType)

/** Best-effort LAN discovery. Manual IP entry always works if scanning finds nothing. */
object Discovery {
    private const val SSDP_ADDR = "239.255.255.250"
    private const val SSDP_PORT = 1900
    const val PC_DISCOVERY_PORT = 8766

    suspend fun scan(type: DeviceType, windowMs: Long = 3000): List<FoundDevice> = when (type) {
        DeviceType.LG_WEBOS -> scanLg(windowMs)
        DeviceType.PC -> scanPc(windowMs)
    }

    private suspend fun scanLg(windowMs: Long): List<FoundDevice> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, FoundDevice>()
        runCatching {
            DatagramSocket().use { s ->
                s.soTimeout = 400
                val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: $SSDP_ADDR:$SSDP_PORT\r\n" +
                    "MAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
                    "ST: urn:lge-com:service:webos-second-screen:1\r\n\r\n").toByteArray()
                val group = InetAddress.getByName(SSDP_ADDR)
                repeat(2) { s.send(DatagramPacket(msg, msg.size, group, SSDP_PORT)) }
                val deadline = System.currentTimeMillis() + windowMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        s.receive(p)
                        val text = String(p.data, 0, p.length)
                        if (text.contains("webos", ignoreCase = true) || text.contains("lge", ignoreCase = true)) {
                            val host = p.address.hostAddress ?: continue
                            found.putIfAbsent(host, FoundDevice("LG webOS TV ($host)", host, 3000, DeviceType.LG_WEBOS))
                        }
                    } catch (_: SocketTimeoutException) { }
                }
            }
        }
        found.values.toList()
    }

    private suspend fun scanPc(windowMs: Long): List<FoundDevice> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, FoundDevice>()
        runCatching {
            DatagramSocket().use { s ->
                s.broadcast = true
                s.soTimeout = 400
                val msg = "HOMEREMOTE_DISCOVER".toByteArray()
                val dst = InetAddress.getByName("255.255.255.255")
                repeat(2) { s.send(DatagramPacket(msg, msg.size, dst, PC_DISCOVERY_PORT)) }
                val deadline = System.currentTimeMillis() + windowMs
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    try {
                        val p = DatagramPacket(buf, buf.size)
                        s.receive(p)
                        val j = JSONObject(String(p.data, 0, p.length))
                        val host = p.address.hostAddress ?: continue
                        found[host] = FoundDevice(j.optString("name", host), host, j.optInt("port", 8765), DeviceType.PC)
                    } catch (_: SocketTimeoutException) {
                    } catch (_: org.json.JSONException) { }
                }
            }
        }
        found.values.toList()
    }
}
