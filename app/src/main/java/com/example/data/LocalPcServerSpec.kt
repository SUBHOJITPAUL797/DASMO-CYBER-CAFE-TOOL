package com.example.data

import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class StorageBackendMode(val storageKey: String, val displayLabel: String) {
    GOOGLE_DRIVE("GOOGLE_DRIVE", "Google Drive"),
    LOCAL_PC("LOCAL_PC", "PC Local Drive");

    companion object {
        fun fromKey(raw: String?): StorageBackendMode {
            return entries.firstOrNull { it.storageKey.equals(raw?.trim(), ignoreCase = true) }
                ?: GOOGLE_DRIVE
        }
    }
}

data class LocalPcServerConfig(
    val host: String = "",
    val port: Int = LocalPcServerSpec.DEFAULT_PORT,
    val useHttps: Boolean = false,
    val serverName: String = "",
    val rootLabel: String = "PC Root",
    val certFingerprintSha256: String = "",
    val isPaired: Boolean = false,
    val pairedAtMillis: Long = 0L,
    val serverId: String = ""
) {
    val isConfiguredAndPaired: Boolean
        get() = isPaired &&
            LocalPcServerSpec.isAllowedLanHost(host) &&
            port in LocalPcServerSpec.MIN_PORT..LocalPcServerSpec.MAX_PORT

    val displayName: String
        get() = serverName.trim().ifEmpty { host.ifBlank { "Local PC" } }

    val baseUrl: String
        get() {
            val scheme = if (useHttps) "https" else "http"
            return "$scheme://${host.trim()}:$port"
        }
}

data class LocalPcCredentials(
    val deviceId: String,
    val deviceToken: String,
    val signingSecret: String
) {
    val isValid: Boolean
        get() = deviceId.isNotBlank() && deviceToken.length >= 16 && signingSecret.length >= 32
}

data class DiscoveredPcServer(
    val serverName: String,
    val host: String,
    val port: Int,
    val useHttps: Boolean,
    val rootLabel: String,
    val certFingerprintSha256: String = "",
    val lastSeenMillis: Long = System.currentTimeMillis(),
    val serverId: String = ""
)

data class PcServerHealth(
    val serverName: String,
    val rootLabel: String,
    val protocolVersion: Int,
    val useHttps: Boolean,
    val certFingerprintSha256: String,
    val freeSpaceBytes: Long,
    val pairedDevicesCount: Int,
    val serverId: String = "",
    val rootDir: String = ""
)

data class PcDriveVolume(
    val path: String,
    val label: String,
    val freeSpaceBytes: Long = -1L,
    val totalSpaceBytes: Long = -1L,
    val isActive: Boolean = false
)

/**
 * Security validation, path confinement, and HMAC-SHA256 request signing rules shared by
 * the Android client and DASMO PC Companion Server.
 */
object LocalPcServerSpec {
    const val DEFAULT_PORT = 8765
    const val MIN_PORT = 1024
    const val MAX_PORT = 65535
    const val DISCOVERY_UDP_PORT = 45890
    const val DISCOVERY_SERVICE_TYPE = "_dasmo-pc._tcp."
    const val DISCOVERY_MAGIC_REQUEST = "DASMO_PC_DISCOVER_V1"
    const val ROOT_FOLDER_ID = "root"
    const val PROTOCOL_VERSION = 1

    const val HEADER_DEVICE_ID = "X-Dasmo-Device-Id"
    const val HEADER_TIMESTAMP = "X-Dasmo-Timestamp"
    const val HEADER_NONCE = "X-Dasmo-Nonce"
    const val HEADER_CONTENT_SHA256 = "X-Dasmo-Content-SHA256"
    const val HEADER_SIGNATURE = "X-Dasmo-Signature"

    private val IPV4_REGEX = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    private val WINDOWS_RESERVED_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    )

    /**
     * Strictly restricts Local PC Server connections to RFC1918 private LAN IPv4 addresses
     * (192.168.0.0/16, 10.0.0.0/8, 172.16.0.0/12) or loopback (127.0.0.1 for USB adb reverse).
     * Blocks public IPs, cloud metadata endpoints (169.254.x.x), and arbitrary hostnames.
     */
    fun isAllowedLanHost(rawHost: String): Boolean {
        val host = rawHost.trim()
        if (host.isEmpty() || host.length > 45) return false
        val match = IPV4_REGEX.matchEntire(host) ?: return false
        val octets = match.groupValues.drop(1).map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val (a, b, _, _) = octets
        return when {
            a == 192 && b == 168 -> true
            a == 10 -> true
            a == 172 && b in 16..31 -> true
            a == 127 && b == 0 && octets[2] == 0 && octets[3] == 1 -> true
            else -> false
        }
    }

    /**
     * Parses raw user input like "192.168.1.40", "http://192.168.1.40:8765", or "192.168.1.40:9000".
     * Returns Pair(host, port) or null if invalid / non-LAN.
     */
    fun parseHostAndPort(rawHostInput: String, rawPortInput: String = ""): Pair<String, Int>? {
        var cleaned = rawHostInput.trim()
        cleaned = cleaned.removePrefix("https://").removePrefix("http://")
        cleaned = cleaned.substringBefore("/").trim()
        if (cleaned.isEmpty()) return null

        val hostPart: String
        val inlinePortPart: String?
        if (cleaned.contains(":")) {
            val idx = cleaned.lastIndexOf(':')
            hostPart = cleaned.substring(0, idx).trim()
            inlinePortPart = cleaned.substring(idx + 1).trim()
        } else {
            hostPart = cleaned
            inlinePortPart = null
        }

        if (!isAllowedLanHost(hostPart)) return null

        val portStr = rawPortInput.trim().ifEmpty { inlinePortPart ?: DEFAULT_PORT.toString() }
        val parsedPort = portStr.toIntOrNull() ?: return null
        if (parsedPort !in MIN_PORT..MAX_PORT) return null
        return hostPart to parsedPort
    }

    fun normalizePin(rawPin: String): String = rawPin.filter { it.isDigit() }.take(6)

    fun isValidPairingPin(rawPin: String): Boolean = normalizePin(rawPin).length == 6

    /**
     * Normalizes a relative PC folder path ("root", "", "KYC/Ramesh") and rejects any
     * path traversal attempt ("..", drive letters, null bytes, reserved Windows names).
     * Returns null if unsafe; returns "root" for the root directory.
     */
    fun sanitizeRelativePath(rawPath: String?): String? {
        if (rawPath == null) return ROOT_FOLDER_ID
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty() || trimmed.equals(ROOT_FOLDER_ID, ignoreCase = true) || trimmed == "/") {
            return ROOT_FOLDER_ID
        }
        if (trimmed.contains('\u0000') || trimmed.contains(':')) return null
        val normalizedSlashes = trimmed.replace('\\', '/')
        if (normalizedSlashes.startsWith("/") || normalizedSlashes.startsWith("~")) return null

        val segments = normalizedSlashes.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return ROOT_FOLDER_ID

        val cleanSegments = mutableListOf<String>()
        for (segment in segments) {
            val s = segment.trim()
            if (s.isEmpty() || s == "." || s == "..") return null
            if (s.contains("..")) return null
            val baseUpper = s.substringBefore('.').uppercase(Locale.US)
            if (baseUpper in WINDOWS_RESERVED_NAMES) return null
            if (s.any { it < ' ' || it in listOf('<', '>', '"', '|', '?', '*') }) return null
            cleanSegments.add(s)
        }
        return cleanSegments.joinToString("/")
    }

    fun sanitizeSingleFolderName(rawName: String): String? {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty() || trimmed.length > 180) return null
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains(':')) return null
        val sanitized = sanitizeRelativePath(trimmed) ?: return null
        if (sanitized == ROOT_FOLDER_ID) return null
        return sanitized
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.toHexStringLower()
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    fun normalizeCertFingerprint(raw: String): String =
        raw.replace(":", "").trim().lowercase(Locale.US)

    /**
     * Computes HMAC-SHA256 signature over canonical request components to prevent
     * tampering and replay attacks on local Wi-Fi networks.
     */
    fun computeRequestSignature(
        signingSecret: String,
        method: String,
        canonicalPathAndQuery: String,
        timestampMillis: Long,
        nonce: String,
        contentSha256Hex: String
    ): String {
        val payload = buildString {
            append(method.uppercase(Locale.US))
            append('\n')
            append(canonicalPathAndQuery)
            append('\n')
            append(timestampMillis)
            append('\n')
            append(nonce)
            append('\n')
            append(contentSha256Hex.lowercase(Locale.US))
        }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(signingSecret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(payload.toByteArray(Charsets.UTF_8)).toHexStringLower()
    }

    fun buildDisplayPath(
        mode: StorageBackendMode,
        pcServerName: String,
        folderName: String,
        subFolderName: String = ""
    ): String {
        val prefix = when (mode) {
            StorageBackendMode.GOOGLE_DRIVE -> "My Drive"
            StorageBackendMode.LOCAL_PC -> "PC (${pcServerName.trim().ifEmpty { "Local" }})"
        }
        val base = folderName.trim().ifEmpty {
            if (mode == StorageBackendMode.GOOGLE_DRIVE) "My Drive" else "PC Root"
        }
        val sub = subFolderName.trim()
        return if (sub.isNotEmpty() && !sub.equals(base, ignoreCase = true)) {
            "$prefix/$base/$sub"
        } else {
            "$prefix/$base"
        }
    }

    /**
     * Checks whether a LAN-discovered PC server safely represents the same paired PC after a
     * DHCP IP change or PC reboot. Enforces exact TLS certificate pin match for HTTPS and
     * prefers persistent `serverId` matching before falling back to name + port for older servers.
     */
    fun matchesForAutoReconnect(
        config: LocalPcServerConfig,
        candidate: DiscoveredPcServer
    ): Boolean {
        if (!config.isPaired) return false
        if (!isAllowedLanHost(candidate.host)) return false
        if (candidate.port !in MIN_PORT..MAX_PORT) return false
        if (candidate.useHttps != config.useHttps) return false

        if (config.useHttps) {
            val expectedPin = normalizeCertFingerprint(config.certFingerprintSha256)
            val candidatePin = normalizeCertFingerprint(candidate.certFingerprintSha256)
            if (expectedPin.length != 64 || !expectedPin.equals(candidatePin, ignoreCase = true)) {
                return false
            }
        }

        val knownId = config.serverId.trim()
        val foundId = candidate.serverId.trim()
        if (knownId.isNotEmpty() && foundId.isNotEmpty()) {
            return knownId.equals(foundId, ignoreCase = true)
        }

        // Legacy fallback when either side hasn't stored serverId yet
        val knownName = config.serverName.trim()
        val foundName = candidate.serverName.trim()
        return knownName.isNotEmpty() &&
            foundName.equals(knownName, ignoreCase = true) &&
            candidate.port == config.port
    }

    /**
     * Returns true only for transient LAN reachability errors where rediscovering the PC's
     * IP address can help (never for auth/revocation/TLS-mismatch errors).
     */
    fun isLikelyUnreachableError(error: Throwable): Boolean {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur is SecurityException || cur is java.security.cert.CertificateException) {
                return false
            }
            if (cur is java.net.ConnectException ||
                cur is java.net.SocketTimeoutException ||
                cur is java.net.NoRouteToHostException ||
                cur is java.net.UnknownHostException ||
                cur is java.io.InterruptedIOException
            ) {
                return true
            }
            val msg = cur.message.orEmpty().lowercase(Locale.US)
            if (msg.contains("401") || msg.contains("403") || msg.contains("revoked") ||
                msg.contains("not paired") || msg.contains("invalid hmac") ||
                msg.contains("certificate")
            ) {
                return false
            }
            if (msg.contains("failed to connect") || msg.contains("timed out") ||
                msg.contains("connection refused") || msg.contains("no route to host") ||
                msg.contains("network is unreachable") || msg.contains("connection reset")
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1.0 -> String.format(Locale.US, "%.1f GB", gb)
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }

    private fun ByteArray.toHexStringLower(): String {
        val chars = CharArray(size * 2)
        val hex = "0123456789abcdef"
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }
}
