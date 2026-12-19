package com.example.security

import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Offline, password-derived AES-256-GCM encryption for portable Ready backup files (.ready-enc).
 * Uses PBKDF2WithHmacSHA256 (120,000 iterations, random 16-byte salt) and AES/GCM/NoPadding
 * (256-bit key, random 12-byte IV, 128-bit authentication tag). Passphrases are never persisted.
 */
object ReadyBackupCrypto {

    private const val FORMAT_VERSION = 1
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val KDF_ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 600_000

    private val secureRandom = SecureRandom()

    fun isEncryptedBackup(rawText: String): Boolean {
        val trimmed = rawText.trim()
        if (!trimmed.startsWith("{")) return false
        return runCatching {
            val obj = JSONObject(trimmed)
            obj.optBoolean("ready_encrypted", false) &&
                obj.has("salt") &&
                obj.has("iv") &&
                obj.has("ct")
        }.getOrDefault(false)
    }

    fun encryptBackup(plainJson: String, passphrase: String): String {
        require(passphrase.length >= 6) { "Passphrase must be at least 6 characters." }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val keyBytes = deriveKey(passphrase.toCharArray(), salt, KDF_ITERATIONS)
        val ciphertext = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(GCM_TAG_BITS, iv)
            )
            cipher.doFinal(plainJson.toByteArray(StandardCharsets.UTF_8))
        } finally {
            keyBytes.fill(0)
        }

        return JSONObject().apply {
            put("ready_encrypted", true)
            put("v", FORMAT_VERSION)
            put("kdf", KDF_ALGORITHM)
            put("iter", KDF_ITERATIONS)
            put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("ct", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
        }.toString(2)
    }

    fun decryptBackup(envelopeJson: String, passphrase: String): Result<String> {
        if (passphrase.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter the backup passphrase."))
        }
        return runCatching {
            val obj = JSONObject(envelopeJson.trim())
            if (!obj.optBoolean("ready_encrypted", false)) {
                throw IllegalArgumentException("This file is not an encrypted Ready backup.")
            }
            val iterations = obj.optInt("iter", KDF_ITERATIONS)
            if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
                throw IllegalArgumentException("Unsupported encryption parameters.")
            }
            val salt = Base64.decode(obj.getString("salt"), Base64.DEFAULT)
            val iv = Base64.decode(obj.getString("iv"), Base64.DEFAULT)
            val ct = Base64.decode(obj.getString("ct"), Base64.DEFAULT)

            val keyBytes = deriveKey(passphrase.toCharArray(), salt, iterations)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(keyBytes, "AES"),
                    GCMParameterSpec(GCM_TAG_BITS, iv)
                )
                val plainBytes = cipher.doFinal(ct)
                String(plainBytes, StandardCharsets.UTF_8)
            } catch (_: AEADBadTagException) {
                throw IllegalArgumentException("Wrong passphrase or corrupted backup file.")
            } finally {
                keyBytes.fill(0)
            }
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            passphrase.fill('\u0000')
        }
    }
}
