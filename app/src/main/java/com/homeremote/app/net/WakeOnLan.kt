package com.homeremote.app.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

object WakeOnLan {
    /** Sends a magic packet. Returns null on success or an error message. */
    suspend fun send(mac: String, broadcast: String = "255.255.255.255"): String? = withContext(Dispatchers.IO) {
        val parts = mac.trim().split(':', '-')
        if (parts.size != 6) return@withContext "Invalid MAC address (expected AA:BB:CC:DD:EE:FF)"
        val macBytes = try {
            ByteArray(6) { parts[it].toInt(16).toByte() }
        } catch (e: NumberFormatException) {
            return@withContext "Invalid MAC address"
        }
        val payload = ByteArray(6) { 0xFF.toByte() } + ByteArray(16 * 6) { macBytes[it % 6] }
        try {
            DatagramSocket().use { s ->
                s.broadcast = true
                val addr = InetAddress.getByName(broadcast)
                for (port in intArrayOf(9, 7)) s.send(DatagramPacket(payload, payload.size, addr, port))
            }
            null
        } catch (e: Exception) {
            e.message ?: "Failed to send Wake-on-LAN packet"
        }
    }
}
