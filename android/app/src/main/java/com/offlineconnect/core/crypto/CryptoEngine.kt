package com.offlineconnect.core.crypto

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

data class KeyPairBytes(
    val publicKey: ByteArray,
    val privateKey: ByteArray,
) {
    val publicKeyBase64: String get() = Base64.getEncoder().encodeToString(publicKey)
    val privateKeyBase64: String get() = Base64.getEncoder().encodeToString(privateKey)
}

data class AesGcmResult(
    val ciphertextBase64: String,
    val nonceBase64: String,
)

/**
 * Reviewed cryptographic primitives engine:
 * - Ed25519 for identity signing & relay envelope integrity
 * - X25519 for Diffie-Hellman key agreement
 * - HKDF-SHA256 & HMAC-SHA256 for key derivation & symmetric ratcheting
 * - AES-256-GCM with AAD for authenticated message encryption
 */
@Singleton
class CryptoEngine @Inject constructor() {

    private val secureRandom = SecureRandom()

    fun generateEd25519KeyPair(): KeyPairBytes {
        val privateParams = Ed25519PrivateKeyParameters(secureRandom)
        val publicParams = privateParams.generatePublicKey()
        return KeyPairBytes(
            publicKey = publicParams.encoded,
            privateKey = privateParams.encoded,
        )
    }

    fun generateX25519KeyPair(): KeyPairBytes {
        val privateParams = X25519PrivateKeyParameters(secureRandom)
        val publicParams = privateParams.generatePublicKey()
        return KeyPairBytes(
            publicKey = publicParams.encoded,
            privateKey = privateParams.encoded,
        )
    }

    fun computeKeyFingerprint(signingPublicKey: ByteArray, identityPublicKey: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(signingPublicKey)
        digest.update(identityPublicKey)
        val hash = digest.digest()
        // Format first 24 bytes into 12 readable 4-hex-char safety blocks
        return hash.take(24)
            .joinToString("") { "%02X".format(it) }
            .chunked(4)
            .joinToString(" ")
    }

    fun computeSha256Base64(data: ByteArray): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(data)
        return Base64.getEncoder().encodeToString(hash)
    }

    fun signEd25519(privateKeyBytes: ByteArray, message: ByteArray): String {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(privateKeyBytes, 0))
        signer.update(message, 0, message.size)
        return Base64.getEncoder().encodeToString(signer.generateSignature())
    }

    fun verifyEd25519(publicKeyBytes: ByteArray, message: ByteArray, signatureBase64: String): Boolean {
        return try {
            val signatureBytes = Base64.getDecoder().decode(signatureBase64)
            val verifier = Ed25519Signer()
            verifier.init(false, Ed25519PublicKeyParameters(publicKeyBytes, 0))
            verifier.update(message, 0, message.size)
            verifier.verifySignature(signatureBytes)
        } catch (_: Exception) {
            false
        }
    }

    fun computeX25519SharedSecret(localPrivateKey: ByteArray, remotePublicKey: ByteArray): ByteArray {
        val agreement = X25519Agreement()
        agreement.init(X25519PrivateKeyParameters(localPrivateKey, 0))
        val secret = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(X25519PublicKeyParameters(remotePublicKey, 0), secret, 0)
        return secret
    }

    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(ikm, salt, info))
        val output = ByteArray(length)
        hkdf.generateBytes(output, 0, length)
        return output
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun encryptAes256Gcm(key: ByteArray, plaintext: ByteArray, aad: ByteArray): AesGcmResult {
        require(key.size == 32) { "AES-256 requires a 32-byte key" }
        val nonce = ByteArray(GCM_NONCE_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        return AesGcmResult(
            ciphertextBase64 = Base64.getEncoder().encodeToString(ciphertext),
            nonceBase64 = Base64.getEncoder().encodeToString(nonce),
        )
    }

    fun decryptAes256Gcm(
        key: ByteArray,
        ciphertextBase64: String,
        nonceBase64: String,
        aad: ByteArray,
    ): ByteArray {
        require(key.size == 32) { "AES-256 requires a 32-byte key" }
        val ciphertext = Base64.getDecoder().decode(ciphertextBase64)
        val nonce = Base64.getDecoder().decode(nonceBase64)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    fun buildMessageAad(
        messageId: String,
        senderId: String,
        recipientId: String,
        conversationId: String,
        sequenceNumber: Long,
        createdAt: Long,
    ): ByteArray = "$messageId|$senderId|$recipientId|$conversationId|$sequenceNumber|$createdAt".toByteArray(Charsets.UTF_8)

    fun decodeBase64(value: String): ByteArray = Base64.getDecoder().decode(value)
    fun encodeBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    companion object {
        private const val GCM_NONCE_BYTES = 12
    }
}
