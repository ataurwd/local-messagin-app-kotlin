package com.offlineconnect.core.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Abstraction for protecting private cryptographic key material at rest.
 * Backed by Android Keystore in production and an in-memory cipher in JVM tests.
 */
interface SecretStorageCipher {
    fun encryptSecret(alias: String, plaintext: ByteArray): String
    fun decryptSecret(alias: String, wrappedPayload: String): ByteArray
    fun saveWrappedKey(keyName: String, wrappedValue: String)
    fun loadWrappedKey(keyName: String): String?
    fun deleteWrappedKey(keyName: String)
}

@Singleton
class AndroidKeystoreManager @Inject constructor(
    @ApplicationContext private val context: Context,
) : SecretStorageCipher {

    private val prefs by lazy {
        context.getSharedPreferences("offline_connect_secure_keys", Context.MODE_PRIVATE)
    }

    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    override fun encryptSecret(alias: String, plaintext: ByteArray): String {
        val secretKey = getOrCreateMasterKey(alias)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return Base64.getEncoder().encodeToString(combined)
    }

    override fun decryptSecret(alias: String, wrappedPayload: String): ByteArray {
        val combined = Base64.getDecoder().decode(wrappedPayload)
        require(combined.size > GCM_IV_LENGTH) { "Invalid wrapped secret payload" }
        val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
        val secretKey = getOrCreateMasterKey(alias)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    override fun saveWrappedKey(keyName: String, wrappedValue: String) {
        prefs.edit().putString(keyName, wrappedValue).apply()
    }

    override fun loadWrappedKey(keyName: String): String? = prefs.getString(keyName, null)

    override fun deleteWrappedKey(keyName: String) {
        prefs.edit().remove(keyName).apply()
    }

    private fun getOrCreateMasterKey(alias: String): SecretKey {
        val existing = keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) {
            return existing.secretKey
        }
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        const val MASTER_KEY_ALIAS = "offline_connect_master_aes_v1"
    }
}

/**
 * Pure-JVM AES-256-GCM fallback used exclusively in unit tests where AndroidKeyStore is unavailable.
 */
class InMemorySecretStorageCipher : SecretStorageCipher {
    private val keyBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val storage = mutableMapOf<String, String>()

    override fun encryptSecret(alias: String, plaintext: ByteArray): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(keyBytes, "AES"),
            GCMParameterSpec(128, iv),
        )
        val ciphertext = cipher.doFinal(plaintext)
        return Base64.getEncoder().encodeToString(iv + ciphertext)
    }

    override fun decryptSecret(alias: String, wrappedPayload: String): ByteArray {
        val combined = Base64.getDecoder().decode(wrappedPayload)
        val iv = combined.copyOfRange(0, 12)
        val ciphertext = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(keyBytes, "AES"),
            GCMParameterSpec(128, iv),
        )
        return cipher.doFinal(ciphertext)
    }

    override fun saveWrappedKey(keyName: String, wrappedValue: String) {
        storage[keyName] = wrappedValue
    }

    override fun loadWrappedKey(keyName: String): String? = storage[keyName]

    override fun deleteWrappedKey(keyName: String) {
        storage.remove(keyName)
    }
}
