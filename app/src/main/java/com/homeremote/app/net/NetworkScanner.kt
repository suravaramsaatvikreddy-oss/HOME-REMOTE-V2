package com.homeremote.app.net

import com.homeremote.app.data.DeviceType
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class HostKind { LG_TV, HOMEREMOTE_PC, WINDOWS_PC }

data class NetHost(
    val ip: String,
    val hostname: String?,
    val kind: HostKind,
    val ports: Set<Int>,
    val mac: String?,
    /** true = positively identified (LG handshake answered / HomeRemote receiver found). */
    val verified: Boolean
) {
    val deviceType: DeviceType get() = if (kind == HostKind.LG_TV) DeviceType.LG_WEBOS else DeviceType.PC
    val suggestedPort: Int
        get() = when (kind) {
            HostKind.LG_TV -> if (3000 in ports || 3001 !in ports) 3000 else 3001
            else -> 8765
        }
}

data class SubnetInfo(val localIp: String, val prefix: Int, val hostCount: Int) {
    val label: String get() = "$localIp/$prefix  ·  scanning $hostCount addresses"
}

/**
 * Finds LG webOS TVs and Windows PCs/laptops on the same LAN as the phone.
 *
 * Works for any device on the router's subnet, Wi-Fi OR wired (Ethernet), because it just
 * sweeps the subnet over TCP. A device is only found if it answers on a known port:
 *   LG TV            3000 / 3001   (verified with a WebSocket handshake) + SSDP
 *   HomeRemote PC    8765          (receiver script running) + UDP discovery
 *   Windows PC       445 / 135 / 139 / 3389 (file sharing / RPC / Remote Desktop)
 * Limits: guest Wi-Fi, "AP/client isolation", other VLANs/subnets, or a Windows firewall that
 * blocks everything hide a device. Add those manually by IP.
 */
object NetworkScanner {
    private val PROBE_PORTS = intArrayOf(3000, 3001, 8765, 445, 135, 139, 3389)

    private class Subnet(val selfIp: String, val prefix: Int, val hosts: List<String>)

    suspend fun scan(
        onProgress: (done: Int, total: Int) -> Unit,
        onFound: (NetHost) -> Unit
    ): SubnetInfo? = coroutineScope {
        val subnet = detectSubnet() ?: return@coroutineScope null
        val info = SubnetInfo(subnet.selfIp, subnet.prefix, subnet.hosts.size)

        val pool = Executors.newFixedThreadPool(96)
        val dnsPool = Executors.newFixedThreadPool(8)
        val dispatcher = pool.asCoroutineDispatcher()
        try {
            val ssdp = async { Discovery.scan(DeviceType.LG_WEBOS, 4000).map { it.host }.toSet() }
            val udpNames = async { Discovery.scan(DeviceType.PC, 4000).associate { it.host to it.name } }

            val found = ConcurrentHashMap<String, NetHost>()
            val done = AtomicInteger(0)
            val total = subnet.hosts.size

            subnet.hosts.map { ip ->
                async(dispatcher) {
                    try {
                        val open = mutableSetOf<Int>()
                        for (port in PROBE_PORTS) {
                            if (!isActive) return@async
                            if (portOpen(ip, port)) open += port
                        }
                        if (open.isNotEmpty()) {
                            classify(ip, open, dnsPool)?.let { found[ip] = it; onFound(it) }
                        }
                    } finally {
                        onProgress(done.incrementAndGet(), total)
                    }
                }
            }.awaitAll()

            // Merge extra info: SSDP hits, receiver names, ARP table MACs (best effort).
            val ssdpHosts = ssdp.await()
            val names = udpNames.await()
            val arp = readArp()
            for (ip in ssdpHosts) {
                if (!found.containsKey(ip) && ip != subnet.selfIp) {
                    found[ip] = NetHost(ip, null, HostKind.LG_TV, emptySet(), null, true)
                }
            }
            for ((ip, h) in found.toMap()) {
                val updated = h.copy(
                    hostname = h.hostname ?: names[ip],
                    mac = h.mac ?: arp[ip],
                    verified = h.verified || (h.kind == HostKind.LG_TV && ip in ssdpHosts)
                )
                found[ip] = updated
                onFound(updated)
            }
            info
        } finally {
            dispatcher.close()
            pool.shutdownNow()
            dnsPool.shutdownNow()
        }
    }

    // ---------------------------------------------------------------- classification

    private fun classify(ip: String, open: Set<Int>, dnsPool: ExecutorService): NetHost? {
        var kind: HostKind? = null
        var verified = false
        when {
            3000 in open && verifyLg(ip, 3000) -> { kind = HostKind.LG_TV; verified = true }
            3001 in open && verifyLg(ip, 3001) -> { kind = HostKind.LG_TV; verified = true }
            8765 in open -> { kind = HostKind.HOMEREMOTE_PC; verified = true }
            open.any { it == 445 || it == 135 || it == 139 || it == 3389 } -> kind = HostKind.WINDOWS_PC
        }
        if (kind == null) return null
        return NetHost(ip, lookupHostname(ip, dnsPool), kind, open, null, verified)
    }

    private fun portOpen(ip: String, port: Int, timeoutMs: Int = 350): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(ip, port), timeoutMs); true }
    } catch (e: IOException) {
        false
    }

    /** LG webOS answers a WebSocket upgrade on its SSAP port with "101 Switching Protocols". */
    private fun verifyLg(ip: String, port: Int): Boolean = try {
        val raw = Socket()
        raw.connect(InetSocketAddress(ip, port), 1500)
        val sock: Socket = if (port == 3001) LanHttp.socketFactory.createSocket(raw, ip, port, true) else raw
        sock.use { s ->
            s.soTimeout = 2000
            val req = "GET / HTTP/1.1\r\nHost: $ip:$port\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n"
            s.getOutputStream().apply { write(req.toByteArray()); flush() }
            val line = BufferedReader(InputStreamReader(s.getInputStream())).readLine().orEmpty()
            line.contains("101")
        }
    } catch (e: Exception) {
        false
    }

    private fun lookupHostname(ip: String, pool: ExecutorService): String? {
        val future = pool.submit(Callable<String?> {
            val n = InetAddress.getByName(ip).canonicalHostName
            if (n == ip) null else n
        })
        return try {
            future.get(1500, TimeUnit.MILLISECONDS)
        } catch (e: Exception) {
            future.cancel(true)
            null
        }
    }

    /** Android 10+ often blocks this file; then MACs are simply filled in after the first TV connection. */
    private fun readArp(): Map<String, String> = runCatching {
        File("/proc/net/arp").readLines().drop(1).mapNotNull { line ->
            val p = line.trim().split(Regex("\\s+"))
            if (p.size >= 4 && p[3] != "00:00:00:00:00:00") p[0] to p[3].uppercase() else null
        }.toMap()
    }.getOrDefault(emptyMap())

    // ---------------------------------------------------------------- subnet detection

    private fun detectSubnet(): Subnet? {
        data class Cand(val name: String, val ip: Long, val prefix: Int, val text: String)

        val cands = mutableListOf<Cand>()
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull().orEmpty()
        for (ni in ifaces) {
            if (!runCatching { ni.isUp && !ni.isLoopback }.getOrDefault(false)) continue
            for (ia in ni.interfaceAddresses) {
                val a = ia.address as? Inet4Address ?: continue
                if (!a.isSiteLocalAddress) continue
                val ip = a.address.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }
                cands += Cand(ni.name, ip, ia.networkPrefixLength.toInt(), a.hostAddress ?: continue)
            }
        }
        val best = cands.sortedBy {
            when {
                it.name.startsWith("wlan") -> 0
                it.name.startsWith("eth") -> 1
                else -> 2
            }
        }.firstOrNull() ?: return null

        val prefix = if (best.prefix < 22 || best.prefix > 30) 24 else best.prefix
        val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val network = best.ip and mask
        val count = (1L shl (32 - prefix)).toInt() - 2
        val hosts = (1..count).map { network + it }.filter { it != best.ip }.map(::longToIp)
        return Subnet(best.text, prefix, hosts)
    }

    private fun longToIp(v: Long) =
        "${(v shr 24) and 0xFF}.${(v shr 16) and 0xFF}.${(v shr 8) and 0xFF}.${v and 0xFF}"
}
