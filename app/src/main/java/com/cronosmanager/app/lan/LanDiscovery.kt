package com.cronosmanager.app.lan

import androidx.compose.runtime.Immutable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Immutable
data class DiscoveredPeer(
    val host: String,
    val port: Int,
    val deviceName: String,
    val pinRequired: Boolean,
    val readOnly: Boolean,
    val lastSeenMs: Long,
)

@Serializable
private data class DiscoveryBeacon(
    val app: String = "cronos",
    val name: String,
    val port: Int,
    val pin: Boolean,
    val ro: Boolean,
)

/**
 * Lightweight UDP LAN discovery for Cronos Quick Share.
 * Broadcasts device name, FTP port, and security flags (never the session PIN) across active
 * Wi-Fi and Mobile Hotspot interfaces so nearby Cronos phones appear in 1 tap.
 */
object LanDiscovery {
    private const val DISCOVERY_PORT = 2122
    private const val BROADCAST_INTERVAL_MS = 2_000L
    private const val PEER_TTL_MS = 8_000L

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val broadcasting = AtomicBoolean(false)
    @Volatile
    private var broadcastThread: Thread? = null

    fun startBroadcast(
        deviceName: String,
        ftpPort: Int,
        pinRequired: Boolean,
        readOnly: Boolean,
    ) {
        stopBroadcast()
        broadcasting.set(true)
        val payload = json.encodeToString(
            DiscoveryBeacon(
                name = deviceName.take(42).ifBlank { "Cronos Phone" },
                port = ftpPort,
                pin = pinRequired,
                ro = readOnly,
            ),
        ).toByteArray(Charsets.UTF_8)

        val worker = Thread(
            {
                var socket: DatagramSocket? = null
                try {
                    socket = DatagramSocket().apply {
                        broadcast = true
                        soTimeout = 1_000
                    }
                    while (broadcasting.get() && !Thread.currentThread().isInterrupted) {
                        val targets = broadcastTargets()
                        for (addr in targets) {
                            runCatching {
                                val pkt = DatagramPacket(payload, payload.size, addr, DISCOVERY_PORT)
                                socket.send(pkt)
                            }
                        }
                        try {
                            Thread.sleep(BROADCAST_INTERVAL_MS)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    runCatching { socket?.close() }
                }
            },
            "cronos-lan-beacon",
        ).apply {
            isDaemon = true
            start()
        }
        broadcastThread = worker
    }

    fun stopBroadcast() {
        broadcasting.set(false)
        broadcastThread?.interrupt()
        broadcastThread = null
    }

    fun discoverPeers(): Flow<List<DiscoveredPeer>> = flow {
        val seen = LinkedHashMap<String, DiscoveredPeer>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 1_200
                bind(InetSocketAddress(DISCOVERY_PORT))
            }
            val buf = ByteArray(1024)
            var lastEmit = 0L
            while (currentCoroutineContext().isActive) {
                val ownIps = localIpv4Set()
                var changed = false
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    socket.receive(pkt)
                    val senderIp = pkt.address?.hostAddress
                    if (!senderIp.isNullOrBlank() && senderIp !in ownIps) {
                        val raw = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                        val beacon = runCatching { json.decodeFromString<DiscoveryBeacon>(raw) }.getOrNull()
                        if (beacon != null && beacon.app == "cronos" && beacon.port in 1..65535) {
                            val now = System.currentTimeMillis()
                            val peer = DiscoveredPeer(
                                host = senderIp,
                                port = beacon.port,
                                deviceName = beacon.name.trim().take(42).ifEmpty { senderIp },
                                pinRequired = beacon.pin,
                                readOnly = beacon.ro,
                                lastSeenMs = now,
                            )
                            val prev = seen[senderIp]
                            seen[senderIp] = peer
                            if (prev == null || prev.deviceName != peer.deviceName || prev.port != peer.port || prev.pinRequired != peer.pinRequired) {
                                changed = true
                            }
                        }
                    }
                } catch (_: SocketTimeoutException) {
                } catch (_: Exception) {
                    if (!currentCoroutineContext().isActive) break
                }

                val now = System.currentTimeMillis()
                val it = seen.entries.iterator()
                while (it.hasNext()) {
                    if (now - it.next().value.lastSeenMs > PEER_TTL_MS) {
                        it.remove()
                        changed = true
                    }
                }
                if (changed || now - lastEmit >= 2_500L) {
                    lastEmit = now
                    emit(seen.values.sortedBy { it.deviceName.lowercase() })
                }
            }
        } catch (_: Exception) {
            emit(emptyList())
        } finally {
            runCatching { socket?.close() }
        }
    }.flowOn(Dispatchers.IO)

    private fun broadcastTargets(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        runCatching { out.add(InetAddress.getByName("255.255.255.255")) }
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return out.toList()
        for (iface in Collections.list(ifaces)) {
            if (!iface.isUp || iface.isLoopback) continue
            for (ia in iface.interfaceAddresses) {
                val bcast = ia.broadcast
                if (bcast is Inet4Address && !bcast.isLoopbackAddress) {
                    out.add(bcast)
                }
            }
        }
        return out.toList()
    }

    private fun localIpv4Set(): Set<String> {
        val out = HashSet<String>()
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return out
        for (iface in Collections.list(ifaces)) {
            if (!iface.isUp) continue
            for (addr in Collections.list(iface.inetAddresses)) {
                if (addr is Inet4Address) {
                    addr.hostAddress?.let { out.add(it) }
                }
            }
        }
        return out
    }
}
