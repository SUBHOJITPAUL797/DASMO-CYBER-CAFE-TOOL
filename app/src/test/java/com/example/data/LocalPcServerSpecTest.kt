package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPcServerSpecTest {

    @Test
    fun isAllowedLanHost_acceptsPrivateRfc1918AndLoopback() {
        assertTrue(LocalPcServerSpec.isAllowedLanHost("192.168.1.42"))
        assertTrue(LocalPcServerSpec.isAllowedLanHost("192.168.0.1"))
        assertTrue(LocalPcServerSpec.isAllowedLanHost("10.0.0.15"))
        assertTrue(LocalPcServerSpec.isAllowedLanHost("172.16.0.1"))
        assertTrue(LocalPcServerSpec.isAllowedLanHost("172.31.255.254"))
        assertTrue(LocalPcServerSpec.isAllowedLanHost("127.0.0.1"))
    }

    @Test
    fun isAllowedLanHost_rejectsPublicMetadataAndHostnames() {
        assertFalse(LocalPcServerSpec.isAllowedLanHost("8.8.8.8"))
        assertFalse(LocalPcServerSpec.isAllowedLanHost("169.254.169.254"))
        assertFalse(LocalPcServerSpec.isAllowedLanHost("172.15.255.254"))
        assertFalse(LocalPcServerSpec.isAllowedLanHost("172.32.0.1"))
        assertFalse(LocalPcServerSpec.isAllowedLanHost("0.0.0.0"))
        assertFalse(LocalPcServerSpec.isAllowedLanHost("127.0.0.2"))
        assertFalse(LocalPcServerSpec.isAllowedLanHost("localhost"))
        assertFalse(LocalPcServerSpec.isAllowedLanHost("evil.example.com"))
        assertFalse(LocalPcServerSpec.isAllowedLanHost("192.168.1.999"))
        assertFalse(LocalPcServerSpec.isAllowedLanHost(""))
    }

    @Test
    fun parseHostAndPort_parsesValidLanAndRejectsUnsafeInputs() {
        assertEquals("192.168.1.50" to 8765, LocalPcServerSpec.parseHostAndPort("192.168.1.50"))
        assertEquals("192.168.1.50" to 9001, LocalPcServerSpec.parseHostAndPort("http://192.168.1.50:9001/"))
        assertEquals("10.0.0.8" to 8443, LocalPcServerSpec.parseHostAndPort("https://10.0.0.8", "8443"))
        assertEquals("127.0.0.1" to 8765, LocalPcServerSpec.parseHostAndPort("127.0.0.1", "8765"))

        assertNull(LocalPcServerSpec.parseHostAndPort("8.8.8.8", "8765"))
        assertNull(LocalPcServerSpec.parseHostAndPort("192.168.1.50", "80"))
        assertNull(LocalPcServerSpec.parseHostAndPort("192.168.1.50", "70000"))
        assertNull(LocalPcServerSpec.parseHostAndPort("192.168.1.50", "abc"))
    }

    @Test
    fun sanitizeRelativePath_blocksTraversalAndReservedNames() {
        assertEquals("root", LocalPcServerSpec.sanitizeRelativePath(null))
        assertEquals("root", LocalPcServerSpec.sanitizeRelativePath(""))
        assertEquals("root", LocalPcServerSpec.sanitizeRelativePath("root"))
        assertEquals("KYC/Ramesh", LocalPcServerSpec.sanitizeRelativePath("KYC/Ramesh"))
        assertEquals("KYC/Ramesh", LocalPcServerSpec.sanitizeRelativePath("KYC\\Ramesh"))

        assertNull(LocalPcServerSpec.sanitizeRelativePath(".."))
        assertNull(LocalPcServerSpec.sanitizeRelativePath("../Windows"))
        assertNull(LocalPcServerSpec.sanitizeRelativePath("KYC/../../etc/passwd"))
        assertNull(LocalPcServerSpec.sanitizeRelativePath("/etc/passwd"))
        assertNull(LocalPcServerSpec.sanitizeRelativePath("C:\\Windows\\System32"))
        assertNull(LocalPcServerSpec.sanitizeRelativePath("KYC/CON/file"))
        assertNull(LocalPcServerSpec.sanitizeRelativePath("NUL.txt"))
        assertNull(LocalPcServerSpec.sanitizeRelativePath("folder\u0000name"))
        assertNull(LocalPcServerSpec.sanitizeRelativePath("bad<name>"))
    }

    @Test
    fun sanitizeSingleFolderName_allowsDescriptiveFilenamesAndBlocksSlashes() {
        assertEquals(
            "DASMO_Print_IDCard_20261214_Ramesh_Kumar.pdf",
            LocalPcServerSpec.sanitizeSingleFolderName("DASMO_Print_IDCard_20261214_Ramesh_Kumar.pdf")
        )
        assertNull(LocalPcServerSpec.sanitizeSingleFolderName("a/b"))
        assertNull(LocalPcServerSpec.sanitizeSingleFolderName("a\\b"))
        assertNull(LocalPcServerSpec.sanitizeSingleFolderName("root"))
        assertNull(LocalPcServerSpec.sanitizeSingleFolderName("COM1"))
        assertNull(LocalPcServerSpec.sanitizeSingleFolderName(".."))
    }

    @Test
    fun computeRequestSignature_isDeterministicAndSensitiveToTampering() {
        val secret = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val emptySha = LocalPcServerSpec.sha256Hex(ByteArray(0))
        val sig1 = LocalPcServerSpec.computeRequestSignature(
            signingSecret = secret,
            method = "GET",
            canonicalPathAndQuery = "/api/v1/files?folderId=root",
            timestampMillis = 1700000000000L,
            nonce = "00112233445566778899aabbccddeeff",
            contentSha256Hex = emptySha
        )
        val sig2 = LocalPcServerSpec.computeRequestSignature(
            signingSecret = secret,
            method = "get",
            canonicalPathAndQuery = "/api/v1/files?folderId=root",
            timestampMillis = 1700000000000L,
            nonce = "00112233445566778899aabbccddeeff",
            contentSha256Hex = emptySha.uppercase()
        )
        assertEquals(64, sig1.length)
        assertEquals(sig1, sig2)

        val tamperedPath = LocalPcServerSpec.computeRequestSignature(
            signingSecret = secret,
            method = "GET",
            canonicalPathAndQuery = "/api/v1/files?folderId=KYC",
            timestampMillis = 1700000000000L,
            nonce = "00112233445566778899aabbccddeeff",
            contentSha256Hex = emptySha
        )
        val tamperedNonce = LocalPcServerSpec.computeRequestSignature(
            signingSecret = secret,
            method = "GET",
            canonicalPathAndQuery = "/api/v1/files?folderId=root",
            timestampMillis = 1700000000000L,
            nonce = "ffeeddccbbaa99887766554433221100",
            contentSha256Hex = emptySha
        )
        assertNotEquals(sig1, tamperedPath)
        assertNotEquals(sig1, tamperedNonce)
    }

    @Test
    fun buildDisplayPath_formatsDriveAndPcPathsCleanly() {
        assertEquals(
            "My Drive/Scans/Ramesh",
            LocalPcServerSpec.buildDisplayPath(StorageBackendMode.GOOGLE_DRIVE, "", "Scans", "Ramesh")
        )
        assertEquals(
            "PC (Shop-PC)/DASMO_SCANS/Print",
            LocalPcServerSpec.buildDisplayPath(StorageBackendMode.LOCAL_PC, "Shop-PC", "DASMO_SCANS", "Print")
        )
    }
}
