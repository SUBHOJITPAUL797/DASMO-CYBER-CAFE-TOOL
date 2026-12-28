package com.example.network

import android.content.Context
import com.example.data.LocalPcCredentials
import com.example.data.LocalPcServerConfig
import com.example.data.LocalPcServerSpec
import com.example.data.PcDriveVolume
import com.example.data.PcServerHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class PcPairingResult(
    val config: LocalPcServerConfig,
    val credentials: LocalPcCredentials
)

/**
 * Authenticated, LAN-only client that talks to the user's DASMO PC Companion Server over Wi-Fi.
 * Mirrors GoogleDriveClient's folder/file APIs so every scan, passport, print, and browse flow
 * works seamlessly against either Google Drive or a local PC folder.
 */
object LocalPcDriveClient {
    private val secureRandom = SecureRandom()

    private val plainClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun buildClientForConfig(
        host: String,
        useHttps: Boolean,
        pinnedCertSha256: String,
        allowTofuDuringPair: Boolean = false,
        capturedFingerprintOut: ((String) -> Unit)? = null
    ): OkHttpClient {
        require(LocalPcServerSpec.isAllowedLanHost(host)) {
            "Blocked non-LAN host: Local PC Server only allows private Wi-Fi/LAN IP addresses."
        }
        if (!useHttps) return plainClient

        val expectedFp = LocalPcServerSpec.normalizeCertFingerprint(pinnedCertSha256)
        if (!allowTofuDuringPair && expectedFp.length != 64) {
            throw SecurityException("Missing pinned TLS certificate fingerprint for HTTPS PC server.")
        }

        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("Server presented no TLS certificate")
                val actualFp = LocalPcServerSpec.sha256Hex(leaf.encoded)
                if (expectedFp.isNotEmpty()) {
                    if (!actualFp.equals(expectedFp, ignoreCase = true)) {
                        throw CertificateException(
                            "PC Server TLS certificate mismatch! Expected $expectedFp but got $actualFp."
                        )
                    }
                } else if (!allowTofuDuringPair) {
                    throw CertificateException("TLS certificate pin required.")
                }
                capturedFingerprintOut?.invoke(actualFp)
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), secureRandom)
        }
        val normalizedHost = host.trim()
        val hostnameVerifier = HostnameVerifier { hostname, _ ->
            hostname.equals(normalizedHost, ignoreCase = true)
        }

        return plainClient.newBuilder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier(hostnameVerifier)
            .build()
    }

    private fun generateNonceHex(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        val hex = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hex[v ushr 4]
            out[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(out)
    }

    private fun sha256FileHex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        val bytes = digest.digest()
        val hex = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hex[v ushr 4]
            out[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(out)
    }

    private fun Request.Builder.addSignedHeaders(
        creds: LocalPcCredentials,
        method: String,
        canonicalPathAndQuery: String,
        contentSha256Hex: String
    ): Request.Builder {
        val ts = System.currentTimeMillis()
        val nonce = generateNonceHex()
        val signature = LocalPcServerSpec.computeRequestSignature(
            signingSecret = creds.signingSecret,
            method = method,
            canonicalPathAndQuery = canonicalPathAndQuery,
            timestampMillis = ts,
            nonce = nonce,
            contentSha256Hex = contentSha256Hex
        )
        return this
            .addHeader("Authorization", "Bearer ${creds.deviceToken}")
            .addHeader(LocalPcServerSpec.HEADER_DEVICE_ID, creds.deviceId)
            .addHeader(LocalPcServerSpec.HEADER_TIMESTAMP, ts.toString())
            .addHeader(LocalPcServerSpec.HEADER_NONCE, nonce)
            .addHeader(LocalPcServerSpec.HEADER_CONTENT_SHA256, contentSha256Hex)
            .addHeader(LocalPcServerSpec.HEADER_SIGNATURE, signature)
    }

    private fun requireValidConfigAndCreds(
        config: LocalPcServerConfig,
        creds: LocalPcCredentials?
    ): LocalPcCredentials {
        if (!config.isConfiguredAndPaired) {
            throw IllegalStateException("Local PC Server is not paired yet.")
        }
        if (creds == null || !creds.isValid) {
            throw SecurityException("Local PC pairing credentials missing. Please pair again.")
        }
        return creds
    }

    private fun encodeQuery(value: String): String = URLEncoder.encode(value, "UTF-8")

    suspend fun pingHealth(
        host: String,
        port: Int,
        useHttps: Boolean,
        pinnedCertSha256: String = ""
    ): PcServerHealth = withContext(Dispatchers.IO) {
        var observedFp = LocalPcServerSpec.normalizeCertFingerprint(pinnedCertSha256)
        val client = buildClientForConfig(
            host = host,
            useHttps = useHttps,
            pinnedCertSha256 = pinnedCertSha256,
            allowTofuDuringPair = pinnedCertSha256.isBlank(),
            capturedFingerprintOut = { fp -> observedFp = fp }
        )
        val scheme = if (useHttps) "https" else "http"
        val url = "$scheme://${host.trim()}:$port/api/v1/health"
        val request = Request.Builder().url(url).get().build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception("PC Server unreachable (${response.code}): ${extractServerError(body)}")
            }
            val json = JSONObject(body)
            PcServerHealth(
                serverName = json.optString("serverName", host),
                rootLabel = json.optString("rootLabel", "PC Root"),
                protocolVersion = json.optInt("protocolVersion", LocalPcServerSpec.PROTOCOL_VERSION),
                useHttps = json.optBoolean("useHttps", useHttps),
                certFingerprintSha256 = json.optString("certFingerprintSha256", observedFp)
                    .ifBlank { observedFp },
                freeSpaceBytes = json.optLong("freeSpaceBytes", -1L),
                pairedDevicesCount = json.optInt("pairedDevicesCount", 0),
                serverId = json.optString("serverId", "").trim(),
                rootDir = json.optString("rootDir", "").trim()
            )
        }
    }

    suspend fun pairWithPin(
        host: String,
        port: Int,
        useHttps: Boolean,
        pin: String,
        deviceName: String,
        pinnedCertSha256: String = ""
    ): PcPairingResult = withContext(Dispatchers.IO) {
        val cleanPin = LocalPcServerSpec.normalizePin(pin)
        if (cleanPin.length != 6) {
            throw IllegalArgumentException("Enter the 6-digit pairing PIN shown on your PC.")
        }
        var observedFp = LocalPcServerSpec.normalizeCertFingerprint(pinnedCertSha256)
        val client = buildClientForConfig(
            host = host,
            useHttps = useHttps,
            pinnedCertSha256 = pinnedCertSha256,
            allowTofuDuringPair = true,
            capturedFingerprintOut = { fp -> observedFp = fp }
        )
        val payload = JSONObject().apply {
            put("pin", cleanPin)
            put("deviceName", deviceName.trim().ifEmpty { "DASMO Android" })
            put("protocolVersion", LocalPcServerSpec.PROTOCOL_VERSION)
        }.toString()

        val scheme = if (useHttps) "https" else "http"
        val url = "$scheme://${host.trim()}:$port/api/v1/pair"
        val request = Request.Builder()
            .url(url)
            .post(payload.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception(extractServerError(body).ifBlank { "Pairing failed (${response.code})" })
            }
            val json = JSONObject(body)
            val deviceId = json.optString("deviceId", "")
            val deviceToken = json.optString("deviceToken", "")
            val signingSecret = json.optString("signingSecret", "")
            val creds = LocalPcCredentials(
                deviceId = deviceId,
                deviceToken = deviceToken,
                signingSecret = signingSecret
            )
            if (!creds.isValid) {
                throw SecurityException("PC Server returned incomplete pairing credentials.")
            }
            val serverName = json.optString("serverName", host.trim())
            val rootLabel = json.optString("rootLabel", "PC Root")
            val finalFp = json.optString("certFingerprintSha256", observedFp).ifBlank { observedFp }

            PcPairingResult(
                config = LocalPcServerConfig(
                    host = host.trim(),
                    port = port,
                    useHttps = useHttps,
                    serverName = serverName,
                    rootLabel = rootLabel,
                    certFingerprintSha256 = finalFp,
                    isPaired = true,
                    pairedAtMillis = System.currentTimeMillis(),
                    serverId = json.optString("serverId", "").trim()
                ),
                credentials = creds
            )
        }
    }

    suspend fun verifyAuthenticatedSession(
        config: LocalPcServerConfig,
        creds: LocalPcCredentials?
    ): PcServerHealth = withContext(Dispatchers.IO) {
        val validCreds = requireValidConfigAndCreds(config, creds)
        val client = buildClientForConfig(config.host, config.useHttps, config.certFingerprintSha256)
        val path = "/api/v1/session"
        val emptySha = LocalPcServerSpec.sha256Hex(ByteArray(0))
        val request = Request.Builder()
            .url("${config.baseUrl}$path")
            .get()
            .addSignedHeaders(validCreds, "GET", path, emptySha)
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception("PC auth check failed (${response.code}): ${extractServerError(body)}")
            }
            val json = JSONObject(body)
            PcServerHealth(
                serverName = json.optString("serverName", config.displayName),
                rootLabel = json.optString("rootLabel", config.rootLabel),
                protocolVersion = json.optInt("protocolVersion", LocalPcServerSpec.PROTOCOL_VERSION),
                useHttps = config.useHttps,
                certFingerprintSha256 = config.certFingerprintSha256,
                freeSpaceBytes = json.optLong("freeSpaceBytes", -1L),
                pairedDevicesCount = json.optInt("pairedDevicesCount", 1),
                serverId = json.optString("serverId", config.serverId).trim(),
                rootDir = json.optString("rootDir", "").trim()
            )
        }
    }

    suspend fun listDrives(
        config: LocalPcServerConfig,
        creds: LocalPcCredentials?
    ): List<PcDriveVolume> = withContext(Dispatchers.IO) {
        val validCreds = requireValidConfigAndCreds(config, creds)
        val client = buildClientForConfig(config.host, config.useHttps, config.certFingerprintSha256)
        val path = "/api/v1/drives"
        val emptySha = LocalPcServerSpec.sha256Hex(ByteArray(0))
        val request = Request.Builder()
            .url("${config.baseUrl}$path")
            .get()
            .addSignedHeaders(validCreds, "GET", path, emptySha)
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception("PC Drive List Error (${response.code}): ${extractServerError(body)}")
            }
            val json = JSONObject(body)
            val arr = json.optJSONArray("drives")
            val result = mutableListOf<PcDriveVolume>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val drivePath = item.optString("path", "").trim()
                    val label = item.optString("label", drivePath).trim()
                    if (drivePath.isNotEmpty()) {
                        result.add(
                            PcDriveVolume(
                                path = drivePath,
                                label = label.ifEmpty { drivePath },
                                freeSpaceBytes = item.optLong("freeSpaceBytes", -1L),
                                totalSpaceBytes = item.optLong("totalSpaceBytes", -1L),
                                isActive = item.optBoolean("isActive", false)
                            )
                        )
                    }
                }
            }
            result
        }
    }

    suspend fun switchActiveRoot(
        config: LocalPcServerConfig,
        creds: LocalPcCredentials?,
        rootPath: String
    ): PcServerHealth = withContext(Dispatchers.IO) {
        val validCreds = requireValidConfigAndCreds(config, creds)
        val cleanedPath = rootPath.trim()
        require(cleanedPath.isNotEmpty()) { "Target PC drive path cannot be empty." }
        val client = buildClientForConfig(config.host, config.useHttps, config.certFingerprintSha256)
        val path = "/api/v1/set-root"
        val bodyBytes = JSONObject().apply {
            put("rootPath", cleanedPath)
        }.toString().toByteArray(Charsets.UTF_8)
        val contentSha = LocalPcServerSpec.sha256Hex(bodyBytes)
        val request = Request.Builder()
            .url("${config.baseUrl}$path")
            .post(bodyBytes.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .addSignedHeaders(validCreds, "POST", path, contentSha)
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception("PC Drive Switch Failed (${response.code}): ${extractServerError(body)}")
            }
            val json = JSONObject(body)
            PcServerHealth(
                serverName = json.optString("serverName", config.displayName),
                rootLabel = json.optString("rootLabel", config.rootLabel),
                protocolVersion = json.optInt("protocolVersion", LocalPcServerSpec.PROTOCOL_VERSION),
                useHttps = config.useHttps,
                certFingerprintSha256 = config.certFingerprintSha256,
                freeSpaceBytes = json.optLong("freeSpaceBytes", -1L),
                pairedDevicesCount = json.optInt("pairedDevicesCount", 1),
                serverId = json.optString("serverId", config.serverId).trim(),
                rootDir = json.optString("rootDir", cleanedPath).trim()
            )
        }
    }

    suspend fun listFolders(
        config: LocalPcServerConfig,
        creds: LocalPcCredentials?,
        parentId: String = LocalPcServerSpec.ROOT_FOLDER_ID
    ): List<GoogleDriveFolder> = withContext(Dispatchers.IO) {
        val validCreds = requireValidConfigAndCreds(config, creds)
        val safeParent = LocalPcServerSpec.sanitizeRelativePath(parentId)
            ?: throw SecurityException("Invalid folder path")
        val client = buildClientForConfig(config.host, config.useHttps, config.certFingerprintSha256)
        val path = "/api/v1/folders?parentId=${encodeQuery(safeParent)}"
        val emptySha = LocalPcServerSpec.sha256Hex(ByteArray(0))
        val request = Request.Builder()
            .url("${config.baseUrl}$path")
            .get()
            .addSignedHeaders(validCreds, "GET", path, emptySha)
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception("PC Folder List Error (${response.code}): ${extractServerError(body)}")
            }
            val json = JSONObject(body)
            val arr = json.optJSONArray("folders")
            val result = mutableListOf<GoogleDriveFolder>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val id = item.optString("id", "")
                    val name = item.optString("name", "")
                    if (id.isNotBlank() && name.isNotBlank()) {
                        result.add(GoogleDriveFolder(id = id, name = name))
                    }
                }
            }
            result
        }
    }

    suspend fun getOrCreateFolder(
        config: LocalPcServerConfig,
        creds: LocalPcCredentials?,
        name: String,
        parentId: String = LocalPcServerSpec.ROOT_FOLDER_ID
    ): String? = withContext(Dispatchers.IO) {
        val validCreds = requireValidConfigAndCreds(config, creds)
        val safeParent = LocalPcServerSpec.sanitizeRelativePath(parentId)
            ?: throw SecurityException("Invalid parent folder path")
        val safeName = LocalPcServerSpec.sanitizeSingleFolderName(name)
            ?: throw IllegalArgumentException("Invalid folder name: $name")
        val client = buildClientForConfig(config.host, config.useHttps, config.certFingerprintSha256)
        val path = "/api/v1/folders/create"
        val jsonBody = JSONObject().apply {
            put("parentId", safeParent)
            put("name", safeName)
        }.toString()
        val bodyBytes = jsonBody.toByteArray(Charsets.UTF_8)
        val contentSha = LocalPcServerSpec.sha256Hex(bodyBytes)

        val request = Request.Builder()
            .url("${config.baseUrl}$path")
            .post(bodyBytes.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .addSignedHeaders(validCreds, "POST", path, contentSha)
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception("PC Folder Create Error (${response.code}): ${extractServerError(body)}")
            }
            val json = JSONObject(body)
            json.optString("id", "").takeIf { it.isNotBlank() }
        }
    }

    suspend fun uploadFile(
        config: LocalPcServerConfig,
        creds: LocalPcCredentials?,
        file: File,
        mimeType: String,
        fileName: String,
        parentId: String = LocalPcServerSpec.ROOT_FOLDER_ID,
        oldFileName: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val validCreds = requireValidConfigAndCreds(config, creds)
        if (!file.exists() || !file.isFile) {
            throw java.io.FileNotFoundException("Local file missing: ${file.name}")
        }
        val safeParent = LocalPcServerSpec.sanitizeRelativePath(parentId)
            ?: throw SecurityException("Invalid upload folder path")
        val safeFileName = LocalPcServerSpec.sanitizeSingleFolderName(fileName)
            ?: throw IllegalArgumentException("Invalid file name: $fileName")
        val safeOldName = oldFileName?.takeIf { it.isNotBlank() }?.let {
            LocalPcServerSpec.sanitizeSingleFolderName(it)
        }

        val fileSha256 = sha256FileHex(file)
        val client = buildClientForConfig(config.host, config.useHttps, config.certFingerprintSha256)
        val path = buildString {
            append("/api/v1/upload?parentId=")
            append(encodeQuery(safeParent))
            append("&fileName=")
            append(encodeQuery(safeFileName))
            if (!safeOldName.isNullOrBlank()) {
                append("&oldFileName=")
                append(encodeQuery(safeOldName))
            }
        }

        val multipartBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                name = "file",
                filename = safeFileName,
                body = file.asRequestBody(mimeType.toMediaType())
            )
            .build()

        val request = Request.Builder()
            .url("${config.baseUrl}$path")
            .post(multipartBody)
            .addSignedHeaders(validCreds, "POST", path, fileSha256)
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                true
            } else {
                throw Exception("PC Upload Failed (${response.code}): ${extractServerError(body)}")
            }
        }
    }

    suspend fun listFiles(
        config: LocalPcServerConfig,
        creds: LocalPcCredentials?,
        folderId: String = LocalPcServerSpec.ROOT_FOLDER_ID
    ): List<DriveFile> = withContext(Dispatchers.IO) {
        val validCreds = requireValidConfigAndCreds(config, creds)
        val safeFolder = LocalPcServerSpec.sanitizeRelativePath(folderId)
            ?: throw SecurityException("Invalid folder path")
        val client = buildClientForConfig(config.host, config.useHttps, config.certFingerprintSha256)
        val path = "/api/v1/files?folderId=${encodeQuery(safeFolder)}"
        val emptySha = LocalPcServerSpec.sha256Hex(ByteArray(0))
        val request = Request.Builder()
            .url("${config.baseUrl}$path")
            .get()
            .addSignedHeaders(validCreds, "GET", path, emptySha)
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw Exception("PC File List Error (${response.code}): ${extractServerError(body)}")
            }
            val json = JSONObject(body)
            val arr = json.optJSONArray("files")
            val result = mutableListOf<DriveFile>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val id = item.optString("id", "")
                    result.add(
                        DriveFile(
                            id = id,
                            name = item.optString("name", "Unnamed File"),
                            mimeType = item.optString("mimeType", "application/octet-stream"),
                            size = item.optLong("size", 0L),
                            createdTime = item.optString("modifiedTime", "").takeIf { it.isNotBlank() },
                            webViewLink = "dasmo-pc://$id",
                            folderId = safeFolder
                        )
                    )
                }
            }
            result
        }
    }

    suspend fun downloadFileToCache(
        context: Context,
        config: LocalPcServerConfig,
        creds: LocalPcCredentials?,
        remoteFileId: String,
        displayFileName: String
    ): File = withContext(Dispatchers.IO) {
        val validCreds = requireValidConfigAndCreds(config, creds)
        val safeFileId = LocalPcServerSpec.sanitizeRelativePath(remoteFileId)
            ?: throw SecurityException("Invalid PC file path")
        val safeLocalName = LocalPcServerSpec.sanitizeSingleFolderName(displayFileName)
            ?: "pc_preview_${System.currentTimeMillis()}"

        val client = buildClientForConfig(config.host, config.useHttps, config.certFingerprintSha256)
        val path = "/api/v1/download?fileId=${encodeQuery(safeFileId)}"
        val emptySha = LocalPcServerSpec.sha256Hex(ByteArray(0))
        val request = Request.Builder()
            .url("${config.baseUrl}$path")
            .get()
            .addSignedHeaders(validCreds, "GET", path, emptySha)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val err = response.body?.string().orEmpty()
                throw Exception("Download failed (${response.code}): ${extractServerError(err)}")
            }
            val bodyStream = response.body?.byteStream()
                ?: throw Exception("Empty response from PC server")
            val previewDir = File(context.cacheDir, "pc_previews").apply { mkdirs() }
            val outFile = File(previewDir, safeLocalName)
            outFile.outputStream().use { out ->
                bodyStream.copyTo(out)
            }
            outFile
        }
    }

    suspend fun revokeSelf(config: LocalPcServerConfig, creds: LocalPcCredentials?) = withContext(Dispatchers.IO) {
        if (!config.isConfiguredAndPaired || creds == null || !creds.isValid) return@withContext
        try {
            val client = buildClientForConfig(config.host, config.useHttps, config.certFingerprintSha256)
            val path = "/api/v1/unpair"
            val emptySha = LocalPcServerSpec.sha256Hex(ByteArray(0))
            val request = Request.Builder()
                .url("${config.baseUrl}$path")
                .post(ByteArray(0).toRequestBody("application/json".toMediaType()))
                .addSignedHeaders(creds, "POST", path, emptySha)
                .build()
            client.newCall(request).execute().close()
        } catch (_: Exception) {
            // Best-effort server revoke; local credentials are always wiped regardless
        }
    }

    private fun extractServerError(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        return try {
            val json = JSONObject(rawBody)
            json.optString("error", rawBody).take(180)
        } catch (_: Exception) {
            rawBody.take(180)
        }
    }
}
