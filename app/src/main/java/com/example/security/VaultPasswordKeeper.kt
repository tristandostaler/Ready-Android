package com.example.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume

/** The vault password, kept for unlocking with a fingerprint or face. */
interface VaultPasswordKeeper {
    /** This phone has a fingerprint or face enrolled that is strong enough to protect a key. */
    fun available(): Boolean
    fun hasPassword(): Boolean
    /** Asks for the fingerprint or face, then keeps [password]. Null in the result: the user cancelled. */
    suspend fun save(password: String): Result<Unit?>
    /** Asks for the fingerprint or face, then gives the password back. Null in the result: the user cancelled. */
    suspend fun read(): Result<String?>
    fun forget()
}

/**
 * Encrypts the password with a key that stays in Android's Keystore and only works right after a strong biometric check,
 * done by the system for that one use. The screen lock PIN is not enough, and enrolling a new fingerprint or face
 * destroys the key. The file is left out of backups; it is useless on another phone anyway.
 */
class BiometricVaultPassword(private val context: Context) : VaultPasswordKeeper {
    private val file = File(context.noBackupFilesDir, "vault_password")

    override fun available(): Boolean = ReadyBiometricLock.findFragmentActivity(context) != null &&
        BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    override fun hasPassword(): Boolean = file.isFile

    override suspend fun save(password: String): Result<Unit?> = guarded {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, newKey()) }
        // The key was replaced: whatever was kept with the earlier one can't be opened any more.
        file.delete()
        val open = confirm(cipher, "Save the vault password") ?: return@guarded null
        val sealed = open.doFinal(password.toByteArray())
        val part = File(file.path + ".part")
        part.writeBytes(byteArrayOf(open.iv.size.toByte()) + open.iv + sealed)
        if (!part.renameTo(file)) throw IOException("Could not save to this phone's storage")
    }

    override suspend fun read(): Result<String?> = guarded {
        val b = file.readBytes()
        val ivEnd = 1 + b[0]
        val key = keyStore().getKey(KEY, null) as? SecretKey ?: throw UnrecoverableKeyException()
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, b, 1, ivEnd - 1)) }
        confirm(cipher, "Unlock the document vault")?.let { String(it.doFinal(b, ivEnd, b.size - ivEnd)) }
    }

    override fun forget() {
        file.delete()
        runCatching { keyStore().deleteEntry(KEY) }
    }

    private suspend fun <T> guarded(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: PromptError) {
        Result.failure(e)
    } catch (e: Exception) {
        val changed = e is KeyPermanentlyInvalidatedException || e is UnrecoverableKeyException
        if (changed || e is GeneralSecurityException) forget()
        Result.failure(
            IllegalStateException(
                if (changed) "The fingerprints or faces on this phone changed, so the saved password was erased. Enter it again."
                else "The password could not be kept with biometrics. Enter it by hand.", e
            )
        )
    }

    private fun keyStore() = KeyStore.getInstance(STORE).apply { load(null) }

    private fun newKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .apply {
                // 0: a check for every use, and biometrics only. Earlier versions do this unless told otherwise.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            }
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply { init(spec) }.generateKey()
    }

    private class PromptError(message: String) : Exception(message)

    /** The cipher, usable once, after the biometric check; null when the user cancelled. */
    private suspend fun confirm(cipher: Cipher, title: String): Cipher? {
        val activity: FragmentActivity = ReadyBiometricLock.findFragmentActivity(context) ?: throw PromptError("Biometrics can't be used here.")
        val result = suspendCancellableCoroutine<Result<Cipher?>> { done ->
            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (done.isActive) done.resume(result.cryptoObject?.cipher?.let { Result.success(it) } ?: Result.failure(PromptError("The biometric check failed. Try again.")))
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED || errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    if (done.isActive) done.resume(if (cancelled) Result.success(null) else Result.failure(PromptError(errString.toString())))
                }
            })
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder().setTitle(title).setAllowedAuthenticators(BIOMETRIC_STRONG).setNegativeButtonText("Cancel").build(),
                BiometricPrompt.CryptoObject(cipher)
            )
            done.invokeOnCancellation { activity.runOnUiThread { prompt.cancelAuthentication() } }
        }
        return result.getOrThrow()
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val KEY = "ready_vault_password"
        const val CIPHER = "AES/GCM/NoPadding"
    }
}
