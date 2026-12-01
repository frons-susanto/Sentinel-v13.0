package com.example.mt5aiagent

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * V12.0: Secure Preferences
 * ==========================
 * Encrypted storage untuk API keys & sensitive data.
 * Menggunakan Android Keystore (AES-256-GCM).
 *
 * Zero Bug:
 * - Auto fallback jika Keystore tidak support (HP lama)
 * - Handle exception dengan try-catch
 * - Migrasi API keys dari prefs biasa
 * - No memory leak
 */
object SecurePrefs {

    private const val PREFS_NAME = "SentinelSecurePrefs"
    private const val KEY_ALIAS = "sentinel_master_key"
    private const val AES_MODE = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12
    private const val TAG_LENGTH = 128

    // ═══ KEYSTORE HELPER ═══
    private fun getKeyStore(): KeyStore? {
        return try {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        } catch (e: Exception) {
            null
        }
    }

    private fun getOrCreateKey(): SecretKey? {
        return try {
            val keyStore = getKeyStore() ?: return null

            if (keyStore.containsAlias(KEY_ALIAS)) {
                val entry = keyStore.getEntry(KEY_ALIAS, null)
                if (entry is KeyStore.SecretKeyEntry) {
                    return entry.secretKey
                }
            }

            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                "AndroidKeyStore"
            )
            keyGenerator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            keyGenerator.generateKey()
        } catch (e: Exception) {
            null
        }
    }

    // ═══ SAVE ENCRYPTED ═══
    fun saveEncrypted(context: Context, key: String, value: String): Boolean {
        return try {
            val secretKey = getOrCreateKey()
            if (secretKey == null) {
                // Fallback ke normal prefs (untuk HP lama tanpa Keystore support)
                return saveFallback(context, key, value)
            }

            val cipher = Cipher.getInstance(AES_MODE)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)

            val iv = cipher.iv
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))

            val combined = ByteArray(iv.size + encrypted.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)

            val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(key, encoded).apply()
            true
        } catch (e: Exception) {
            // Fallback ke normal prefs jika encryption gagal
            saveFallback(context, key, value)
        }
    }

    private fun saveFallback(context: Context, key: String, value: String): Boolean {
        return try {
            val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
            prefs.edit().putString(key, value).apply()
            true
        } catch (e: Exception) {
            false
        }
    }

    // ═══ GET DECRYPTED ═══
    fun getDecrypted(context: Context, key: String, defaultValue: String = ""): String {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val encoded = prefs.getString(key, null)

            if (encoded == null) {
                // Coba fallback dari prefs biasa
                return getFallback(context, key, defaultValue)
            }

            val combined = Base64.decode(encoded, Base64.NO_WRAP)

            if (combined.size < IV_LENGTH) {
                return getFallback(context, key, defaultValue)
            }

            val iv = ByteArray(IV_LENGTH)
            System.arraycopy(combined, 0, iv, 0, IV_LENGTH)
            val encrypted = ByteArray(combined.size - IV_LENGTH)
            System.arraycopy(combined, IV_LENGTH, encrypted, 0, encrypted.size)

            val secretKey = getOrCreateKey() ?: return getFallback(context, key, defaultValue)
            val cipher = Cipher.getInstance(AES_MODE)
            val spec = GCMParameterSpec(TAG_LENGTH, iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)

            val decrypted = cipher.doFinal(encrypted)
            String(decrypted, Charsets.UTF_8)
        } catch (e: Exception) {
            getFallback(context, key, defaultValue)
        }
    }

    private fun getFallback(context: Context, key: String, defaultValue: String): String {
        return try {
            val prefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)
            prefs.getString(key, defaultValue) ?: defaultValue
        } catch (e: Exception) {
            defaultValue
        }
    }

    // ═══ REMOVE ═══
    fun remove(context: Context, key: String) {
        try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().remove(key).apply()
        } catch (_: Exception) { }
    }

    // ═══ CONTAINS ═══
    fun contains(context: Context, key: String): Boolean {
        return try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.contains(key)
        } catch (e: Exception) {
            false
        }
    }

    // ═══ MIGRATE ═══
    fun migrateApiKeys(context: Context) {
        try {
            val normalPrefs = context.getSharedPreferences("AiAgentPrefs", Context.MODE_PRIVATE)

            // Migrate Groq API Key
            val groqKey = normalPrefs.getString("GROQ_API_KEY", "") ?: ""
            if (groqKey.isNotBlank() && !contains(context, "GROQ_API_KEY_SECURE")) {
                if (saveEncrypted(context, "GROQ_API_KEY_SECURE", groqKey)) {
                    normalPrefs.edit().remove("GROQ_API_KEY").apply()
                }
            }

            // Migrate Twelve Data API Key
            val twelveKey = normalPrefs.getString("TWELVE_DATA_KEY", "") ?: ""
            if (twelveKey.isNotBlank() && !contains(context, "TWELVE_DATA_KEY_SECURE")) {
                if (saveEncrypted(context, "TWELVE_DATA_KEY_SECURE", twelveKey)) {
                    normalPrefs.edit().remove("TWELVE_DATA_KEY").apply()
                }
            }
        } catch (_: Exception) { }
    }

    // ═══ CLEAR ALL ═══
    fun clearAll(context: Context) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        } catch (_: Exception) { }
    }

    // ═══ GET GROQ KEY (helper) ═══
    fun getGroqApiKey(context: Context): String {
        return getDecrypted(
            context,
            "GROQ_API_KEY_SECURE",
            getFallback(context, "GROQ_API_KEY", "")
        )
    }

    // ═══ GET TWELVE DATA KEY (helper) ═══
    fun getTwelveDataKey(context: Context): String {
        return getDecrypted(
            context,
            "TWELVE_DATA_KEY_SECURE",
            getFallback(context, "TWELVE_DATA_KEY", "")
        )
    }
}
