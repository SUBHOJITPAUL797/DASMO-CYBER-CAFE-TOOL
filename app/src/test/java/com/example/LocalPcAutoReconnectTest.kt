package com.example

import com.example.data.DiscoveredPcServer
import com.example.data.LocalPcServerConfig
import com.example.data.LocalPcServerSpec
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException

class LocalPcAutoReconnectTest {

    private val pinA = "a".repeat(64)
    private val pinB = "b".repeat(64)

    @Test
    fun matchesByServerIdWhenIpChanges() {
        val paired = LocalPcServerConfig(
            host = "192.168.1.10",
            port = 8765,
            useHttps = false,
            serverName = "SHOP-PC",
            isPaired = true,
            serverId = "server-uuid-1"
        )
        val discovered = DiscoveredPcServer(
            serverName = "SHOP-PC-RENAMED",
            host = "192.168.1.42",
            port = 9001,
            useHttps = false,
            rootLabel = "D:",
            serverId = "server-uuid-1"
        )
        assertTrue(LocalPcServerSpec.matchesForAutoReconnect(paired, discovered))
    }

    @Test
    fun rejectsDifferentServerIdEvenWithSameName() {
        val paired = LocalPcServerConfig(
            host = "192.168.1.10",
            port = 8765,
            useHttps = false,
            serverName = "SHOP-PC",
            isPaired = true,
            serverId = "server-uuid-1"
        )
        val other = DiscoveredPcServer(
            serverName = "SHOP-PC",
            host = "192.168.1.42",
            port = 8765,
            useHttps = false,
            rootLabel = "D:",
            serverId = "server-uuid-2"
        )
        assertFalse(LocalPcServerSpec.matchesForAutoReconnect(paired, other))
    }

    @Test
    fun fallsBackToNameAndPortForLegacyServerWithoutId() {
        val paired = LocalPcServerConfig(
            host = "192.168.1.10",
            port = 8765,
            useHttps = false,
            serverName = "SHOP-PC",
            isPaired = true,
            serverId = ""
        )
        val discoveredSame = DiscoveredPcServer(
            serverName = "shop-pc",
            host = "192.168.1.55",
            port = 8765,
            useHttps = false,
            rootLabel = "D:",
            serverId = "new-id"
        )
        val discoveredWrongPort = discoveredSame.copy(port = 9999)
        assertTrue(LocalPcServerSpec.matchesForAutoReconnect(paired, discoveredSame))
        assertFalse(LocalPcServerSpec.matchesForAutoReconnect(paired, discoveredWrongPort))
    }

    @Test
    fun httpsRequiresExactPinnedCertFingerprint() {
        val paired = LocalPcServerConfig(
            host = "192.168.1.10",
            port = 8765,
            useHttps = true,
            serverName = "SHOP-PC",
            certFingerprintSha256 = pinA,
            isPaired = true,
            serverId = "server-uuid-1"
        )
        val match = DiscoveredPcServer(
            serverName = "SHOP-PC",
            host = "192.168.1.99",
            port = 8765,
            useHttps = true,
            rootLabel = "D:",
            certFingerprintSha256 = pinA,
            serverId = "server-uuid-1"
        )
        val mismatch = match.copy(certFingerprintSha256 = pinB)
        assertTrue(LocalPcServerSpec.matchesForAutoReconnect(paired, match))
        assertFalse(LocalPcServerSpec.matchesForAutoReconnect(paired, mismatch))
    }

    @Test
    fun classifiesUnreachableErrorsSeparatelyFromAuthAndTlsErrors() {
        assertTrue(LocalPcServerSpec.isLikelyUnreachableError(ConnectException("failed to connect")))
        assertTrue(LocalPcServerSpec.isLikelyUnreachableError(SocketTimeoutException("timeout")))
        assertFalse(LocalPcServerSpec.isLikelyUnreachableError(SecurityException("revoked")))
        assertFalse(LocalPcServerSpec.isLikelyUnreachableError(CertificateException("mismatch")))
        assertFalse(LocalPcServerSpec.isLikelyUnreachableError(Exception("PC auth check failed (401): Device was revoked")))
    }
}
