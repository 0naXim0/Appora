package com.appora.app.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.compose.foundation.layout.size
import androidx.datastore.preferences.core.edit
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.catch

/**
 * Stores per-account keychain passphrases encrypted with a key that never leaves
 * the Android Keystore. The engine uses the passphrase to encrypt its Apple session
 * file; Appora never stores the passphrase or the Apple password in plaintext.
 *
 * The Android Keystore key is non-exportable and generated with randomized GCM
 * encryption, so two encryptions of the same value produce different ciphertexts.
 */
class KeystorePassphraseStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    fun generatePassphrase(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun put(accountId: String, secret: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(secret.toByteArray(Charsets.UTF_8))
        val encoded = Base64.getEncoder().encodeToString(iv) + ":" +
            Base64.getEncoder().encodeToString(encrypted)
        prefs.edit().putString(KEY_PREFIX + accountId, encoded).apply()
    }

    fun get(accountId: String): String? {
        val encoded = prefs.getString(KEY_PREFIX + accountId, null) ?: return null
        val parts = encoded.split(":")
        if (parts.size != 2) return null
        return try {
            val iv = Base64.getDecoder().decode(parts[0])
            val encrypted = Base64.getDecoder().decode(parts[1])
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (invalid: KeyPermanentlyInvalidatedException) {
            Log.w(TAG, "Keystore key invalidated; clearing stored passphrases")
            clear()
            null
        } catch (error: Exception) {
            Log.w(TAG, "Unable to decrypt stored passphrase", error)
            null
        }
    }

    fun contains(accountId: String): Boolean = prefs.contains(KEY_PREFIX + accountId)

    fun remove(accountId: String) {
        prefs.edit().remove(KEY_PREFIX + accountId).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    @Synchronized
    private fun key(): SecretKey {
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val TAG = "ApporaVault"
        private const val PREFS_NAME = "appora_vault"
        private const val KEY_PREFIX = "pass_"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "appora_account_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BITS = 256
        private const val GCM_TAG_BITS = 128
    }
}
