package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware/AndroidKeyStore-backed AES-256-GCM vault for storing paired Local PC device
 * tokens and HMAC signing secrets without persisting plaintext secrets on disk.
 */
object LocalPcSecureStorage {
    private const val PREFS_NAME = "dasmo_local_pc_vault"
    private const val KEY_ALIAS = "dasmo_local_pc_aes_gcm_v1"
    private const val FIELD_DEVICE_ID = "enc_device_id"
    private const val FIELD_DEVICE_TOKEN = "enc_device_token"
    private const val FIELD_SIGNING_SECRET = "enc_signing_secret"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val key = getOrCreateSecretKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String? {
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LEN) return null
            val iv = combined.copyOfRange(0, GCM_IV_LEN)
            val cipherBytes = combined.copyOfRange(GCM_IV_LEN, combined.size)
            val key = getOrCreateSecretKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun saveCredentials(context: Context, credentials: LocalPcCredentials) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(FIELD_DEVICE_ID, encrypt(credentials.deviceId))
            .putString(FIELD_DEVICE_TOKEN, encrypt(credentials.deviceToken))
            .putString(FIELD_SIGNING_SECRET, encrypt(credentials.signingSecret))
            .apply()
    }

    fun loadCredentials(context: Context): LocalPcCredentials? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val encId = prefs.getString(FIELD_DEVICE_ID, null) ?: return null
        val encToken = prefs.getString(FIELD_DEVICE_TOKEN, null) ?: return null
        val encSecret = prefs.getString(FIELD_SIGNING_SECRET, null) ?: return null

        val deviceId = decrypt(encId) ?: return null
        val deviceToken = decrypt(encToken) ?: return null
        val signingSecret = decrypt(encSecret) ?: return null

        val creds = LocalPcCredentials(
            deviceId = deviceId,
            deviceToken = deviceToken,
            signingSecret = signingSecret
        )
        return creds.takeIf { it.isValid }
    }

    fun clearCredentials(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().apply()
    }
}
