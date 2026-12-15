package com.example.network

import android.content.Context
import android.net.wifi.WifiManager
import com.example.data.DiscoveredPcServer
import com.example.data.LocalPcServerSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/**
 * Discovers running DASMO PC Companion Servers on the local Wi-Fi / LAN using a lightweight
 * UDP broadcast probe on port 45890. Never auto-pairs or auto-trusts discovered servers —
 * simply populates the picker list so the user avoids typing IP addresses manually.
 */
object LocalPcDiscoveryManager {

    suspend fun scanLanForPcServers(
        context: Context,
        timeoutMs: Long = 2200L
    ): List<DiscoveredPcServer> = withContext(Dispatchers.IO) {
        val foundByKey = linkedMapOf<String, DiscoveredPcServer>()
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = try {
            wifiManager?.createMulticastLock("dasmo_pc_discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            null
        }

        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 350
            }

            val probeBytes = LocalPcServerSpec.DISCOVERY_MAGIC_REQUEST.toByteArray(Charsets.UTF_8)
            val broadcastAddresses = collectBroadcastAddresses()
            for (addr in broadcastAddresses) {
                try {
                    val packet = DatagramPacket(
                        probeBytes,
                        probeBytes.size,
                        addr,
                        LocalPcServerSpec.DISCOVERY_UDP_PORT
                    )
                    socket.send(packet)
                } catch (_: Exception) {
                    // Ignore interface-specific send errors
                }
            }

            val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(800L, 5000L)
            val receiveBuffer = ByteArray(2048)
            while (System.currentTimeMillis() < deadline) {
                try {
                    val responsePacket = DatagramPacket(receiveBuffer, receiveBuffer.size)
                    socket.receive(responsePacket)
                    val senderIp = responsePacket.address?.hostAddress?.trim().orEmpty()
                    if (!LocalPcServerSpec.isAllowedLanHost(senderIp)) continue

                    val payload = String(
                        responsePacket.data,
                        responsePacket.offset,
                        responsePacket.length,
                        Charsets.UTF_8
                    ).trim()
                    val json = JSONObject(payload)
                    if (json.optString("service") != "dasmo-pc-server") continue

                    val port = json.optInt("port", LocalPcServerSpec.DEFAULT_PORT)
                    if (port !in LocalPcServerSpec.MIN_PORT..LocalPcServerSpec.MAX_PORT) continue

                    val advertisedHost = json.optString("host", senderIp).trim()
                    val effectiveHost = if (LocalPcServerSpec.isAllowedLanHost(advertisedHost)) {
                        advertisedHost
                    } else {
                        senderIp
                    }

                    val server = DiscoveredPcServer(
                        serverName = json.optString("serverName", effectiveHost).trim().ifEmpty { effectiveHost },
                        host = effectiveHost,
                        port = port,
                        useHttps = json.optBoolean("useHttps", false),
                        rootLabel = json.optString("rootLabel", "PC Root").trim().ifEmpty { "PC Root" },
                        certFingerprintSha256 = LocalPcServerSpec.normalizeCertFingerprint(
                            json.optString("certFingerprintSha256", "")
                        ),
                        lastSeenMillis = System.currentTimeMillis()
                    )
                    foundByKey["${server.host}:${server.port}"] = server
                } catch (_: SocketTimeoutException) {
                    // Keep listening until deadline
                } catch (_: Exception) {
                    // Ignore malformed UDP packets on LAN
                }
            }
        } catch (_: Exception) {
            // Return whatever was discovered
        } finally {
            try { socket?.close() } catch (_: Exception) {}
            try {
                if (multicastLock?.isHeld == true) multicastLock.release()
            } catch (_: Exception) {}
        }

        foundByKey.values.sortedBy { it.serverName.lowercase() }
    }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val result = linkedSetOf<InetAddress>()
        try {
            result.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {}

        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ifaceAddr in iface.interfaceAddresses) {
                    val bcast = ifaceAddr.broadcast ?: continue
                    result.add(bcast)
                }
            }
        } catch (_: Exception) {}

        return result.toList()
    }
}
