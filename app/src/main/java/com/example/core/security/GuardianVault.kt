package com.example.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val TAG = "GuardianVault"
private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
private const val KEY_ALIAS = "atlas_core_guardian_aes_key"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val PREFS_NAME = "atlas_guardian_vault_encrypted"
private const val GCM_TAG_BITS = 128

/**
 * Hardware-backed Android Keystore AES-256-GCM secret vault.
 * API keys, GitHub tokens, and sensitive credentials are encrypted locally on-device,
 * never logged, never exposed in full to UI, and never written to Firestore or Memory Universe.
 */
class GuardianVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var memoryFallbackKey: SecretKey? = null

    private fun getOrCreateSecretKey(): SecretKey {
        return try {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing

            val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGen.init(spec)
            keyGen.generateKey()
        } catch (e: Exception) {
            Log.w(TAG, "AndroidKeyStore unavailable in current runtime; using ephemeral AES key", e)
            memoryFallbackKey ?: KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
                .also { memoryFallbackKey = it }
        }
    }

    fun isHardwareKeystoreAvailable(): Boolean {
        return try {
            KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun putSecret(key: String, plainValue: String): Result<Unit> {
        return try {
            require(key.isNotBlank()) { "Secret key identifier must not be blank." }
            if (plainValue.isBlank()) {
                prefs.edit().remove(key).apply()
                return Result.success(Unit)
            }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainValue.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + cipherBytes.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
            val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
            prefs.edit().putString(key, encoded).apply()
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to store encrypted secret for slot '$key'", e)
            Result.failure(e)
        }
    }

    fun getSecret(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 2) return null
            val ivLen = combined[0].toInt() and 0xFF
            if (combined.size <= 1 + ivLen) return null
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt secret slot '$key'", e)
            null
        }
    }

    fun hasSecret(key: String): Boolean = !prefs.getString(key, null).isNullOrBlank()

    fun removeSecret(key: String) {
        prefs.edit().remove(key).apply()
    }

    fun listSecretKeys(): List<String> = prefs.all.keys.sorted()

    fun getMaskedPreview(key: String): String {
        val value = getSecret(key) ?: return "Not set"
        return if (value.length <= 6) "••••••" else "${value.take(3)}••••••••${value.takeLast(3)}"
    }

    fun encryptPayload(plainText: String): Result<String> {
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + cipherBytes.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
            Result.success(Base64.encodeToString(combined, Base64.NO_WRAP))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to encrypt payload", e)
            Result.failure(e)
        }
    }

    fun decryptPayload(encodedCipher: String): Result<String> {
        return try {
            val combined = Base64.decode(encodedCipher, Base64.NO_WRAP)
            if (combined.size < 2) return Result.failure(IllegalArgumentException("Ciphertext too short."))
            val ivLen = combined[0].toInt() and 0xFF
            if (combined.size <= 1 + ivLen) return Result.failure(IllegalArgumentException("Malformed IV header."))
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            Result.success(String(cipher.doFinal(cipherBytes), Charsets.UTF_8))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt payload", e)
            Result.failure(e)
        }
    }

    fun redactSecrets(text: String): String {
        val patterns = listOf(
            Regex("""sk-[A-Za-z0-9_\-]{16,}"""),
            Regex("""ghp_[A-Za-z0-9]{20,}"""),
            Regex("""github_pat_[A-Za-z0-9_]{20,}"""),
            Regex("""glpat-[A-Za-z0-9_\-]{16,}"""),
            Regex("""AIza[0-9A-Za-z_\-]{25,}"""),
            Regex("""AKIA[0-9A-Z]{16}"""),
            Regex("""Bearer\s+[A-Za-z0-9._\-]{16,}"""),
            Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----""")
        )
        var out = text
        patterns.forEach { p -> out = p.replace(out, "[REDACTED_SECRET]") }
        return out
    }

    /**
     * Checks text before saving into Memory Universe or logs to prevent accidental secret leaks.
     */
    fun containsLikelySecret(text: String): Boolean {
        val secretPatterns = listOf(
            Regex("""sk-[A-Za-z0-9_\-]{16,}"""),
            Regex("""ghp_[A-Za-z0-9]{20,}"""),
            Regex("""github_pat_[A-Za-z0-9_]{20,}"""),
            Regex("""glpat-[A-Za-z0-9_\-]{16,}"""),
            Regex("""AIza[0-9A-Za-z_\-]{25,}"""),
            Regex("""AKIA[0-9A-Z]{16}"""),
            Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----""")
        )
        return secretPatterns.any { it.containsMatchIn(text) }
    }

    companion object {
        const val KEY_GITHUB_TOKEN = "github_pat_token"
        const val KEY_COMPOSIO_API_KEY = "composio_api_key"
        fun providerKeySlot(providerId: String): String = "provider_api_key_$providerId"
        fun mcpTokenSlot(serverId: String): String = "mcp_bearer_token_$serverId"
    }
}
