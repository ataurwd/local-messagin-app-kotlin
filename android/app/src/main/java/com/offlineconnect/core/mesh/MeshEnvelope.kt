package com.offlineconnect.core.mesh

import com.offlineconnect.core.crypto.CryptoEngine
import com.offlineconnect.data.local.entity.EnvelopeType
import kotlinx.serialization.Serializable

data class MeshRoutingPolicy(
    val maxHops: Int = 6,
    val defaultTtlSeconds: Long = 86_400L,
    val initialSprayCopies: Int = 4,
    val maxRelayQueueBytes: Long = 25L * 1024L * 1024L,
    val minBatteryPercentForRelay: Int = 20,
)

@Serializable
data class MeshEnvelope(
    val envelopeId: String,
    val messageId: String,
    val envelopeType: EnvelopeType = EnvelopeType.MESSAGE,
    val senderId: String,
    val recipientId: String,
    val senderSigningPublicKey: String,
    val encryptedPayload: String,
    val nonce: String,
    val ratchetHeader: String,
    val createdAt: Long,
    val ttlSeconds: Long,
    val expiresAt: Long,
    val hopCount: Int = 0,
    val maxHops: Int = 6,
    val sprayCopies: Int = 4,
    val immutableSignature: String = "",
) {
    fun canonicalImmutableBytes(cryptoEngine: CryptoEngine): ByteArray {
        val payloadHash = cryptoEngine.computeSha256Base64(encryptedPayload.toByteArray(Charsets.UTF_8))
        return listOf(
            envelopeId,
            messageId,
            envelopeType.name,
            senderId,
            recipientId,
            payloadHash,
            nonce,
            createdAt.toString(),
            expiresAt.toString(),
            maxHops.toString(),
        ).joinToString("|").toByteArray(Charsets.UTF_8)
    }

    fun signWith(cryptoEngine: CryptoEngine, signingPrivateKey: ByteArray): MeshEnvelope {
        val sig = cryptoEngine.signEd25519(signingPrivateKey, canonicalImmutableBytes(cryptoEngine))
        return copy(immutableSignature = sig)
    }

    fun verifyIntegrity(cryptoEngine: CryptoEngine): Boolean {
        if (immutableSignature.isBlank()) return false
        return runCatching {
            cryptoEngine.verifyEd25519(
                publicKeyBytes = cryptoEngine.decodeBase64(senderSigningPublicKey),
                message = canonicalImmutableBytes(cryptoEngine),
                signatureBase64 = immutableSignature,
            )
        }.getOrDefault(false)
    }
}
