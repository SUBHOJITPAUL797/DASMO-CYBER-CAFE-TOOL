package com.example.network

import android.content.Context
import android.net.wifi.WifiManager
import com.example.data.DiscoveredPcServer
import com.example.data.LocalPcServerConfig
import com.example.data.LocalPcServerSpec
import com.example.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong

/**
 * Discovers running DASMO PC Companion Servers on the local Wi-Fi / LAN using a lightweight
 * UDP broadcast probe on port 45890. Never auto-pairs or auto-trusts discovered servers —
 * simply populates the picker list so the user avoids typing IP addresses manually.
 */
object LocalPcDiscoveryManager {
    private val reconnectMutex = Mutex()
    private val lastFailedScanAtMs = AtomicLong(0L)
    private const val RECONNECT_FAILURE_COOLDOWN_MS = 12_000L

    /**
     * Attempts to re-discover a paired PC on the LAN after a reboot or DHCP IP change.
     * Deduplicates concurrent scans and applies a short cooldown when no matching PC answers.
     * Returns the updated [LocalPcServerConfig] (already saved to DataStore) if found.
     */
    suspend fun tryReconnectAndSave(
        context: Context,
        settingsRepository: SettingsRepository,
        failedConfig: LocalPcServerConfig,
        forceScan: Boolean = false
    ): LocalPcServerConfig? {
        if (!failedConfig.isPaired) return null
        return reconnectMutex.withLock {
            // Another coroutine may have just updated the saved IP while we waited on the mutex
            val latest = try {
                settingsRepository.localPcConfig
            } catch (_: Exception) {
                null
            }
            if (latest != null) {
                val currentSaved = runCatching {
                    latest.firstOrNull()
                }.getOrNull()
                if (currentSaved != null &&
                    currentSaved.isConfiguredAndPaired &&
                    (currentSaved.host != failedConfig.host || currentSaved.port != failedConfig.port)
                ) {
                    return@withLock currentSaved
                }
            }

            val now = System.currentTimeMillis()
            if (!forceScan && now - lastFailedScanAtMs.get() < RECONNECT_FAILURE_COOLDOWN_MS) {
                return@withLock null
            }

            val discovered = scanLanForPcServers(context = context, timeoutMs = 2400L)
            val matched = discovered.firstOrNull { candidate ->
                LocalPcServerSpec.matchesForAutoReconnect(failedConfig, candidate)
            }
            if (matched == null) {
                lastFailedScanAtMs.set(System.currentTimeMillis())
                return@withLock null
            }

            lastFailedScanAtMs.set(0L)
            val updated = failedConfig.copy(
                host = matched.host,
                port = matched.port,
                serverId = matched.serverId.ifBlank { failedConfig.serverId },
                serverName = matched.serverName.ifBlank { failedConfig.serverName },
                rootLabel = matched.rootLabel.ifBlank { failedConfig.rootLabel }
            )
            if (updated.host != failedConfig.host ||
                updated.port != failedConfig.port ||
                updated.serverId != failedConfig.serverId
            ) {
                settingsRepository.saveLocalPcConfig(updated)
            }
            if (updated.host != failedConfig.host || updated.port != failedConfig.port) {
                updated
            } else {
                null
            }
        }
    }

    /**
     * Runs [block] against the paired PC and transparently auto-reconnects once if the PC
     * changed IP address after reboot/DHCP renewal.
     */
    suspend fun <T> runWithAutoReconnect(
        context: Context,
        settingsRepository: SettingsRepository,
        initialConfig: LocalPcServerConfig,
        onReconnected: ((LocalPcServerConfig) -> Unit)? = null,
        block: suspend (LocalPcServerConfig) -> T
    ): T {
        return try {
            block(initialConfig)
        } catch (err: Exception) {
            if (!LocalPcServerSpec.isLikelyUnreachableError(err)) throw err
            val updated = tryReconnectAndSave(
                context = context,
                settingsRepository = settingsRepository,
                failedConfig = initialConfig
            ) ?: throw err
            onReconnected?.invoke(updated)
            block(updated)
        }
    }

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
                        lastSeenMillis = System.currentTimeMillis(),
                        serverId = json.optString("serverId", "").trim()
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
