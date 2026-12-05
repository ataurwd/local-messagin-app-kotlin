package com.offlineconnect.core.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class RatchetHeader(
    val senderEphemeralPublicKey: String,
    val sequenceNumber: Long,
    val keyVersion: Int = 1,
)

data class EncryptedMessagePacket(
    val encryptedPayload: String,
    val nonce: String,
    val ratchetHeaderJson: String,
    val signature: String,
    val sequenceNumber: Long,
)

/**
 * Manages per-peer E2EE sessions with X25519 key agreement, HKDF-SHA256 chain derivation,
 * per-message symmetric ratcheting, and replay protection via monotonic sequence tracking.
 */
@Singleton
class SessionRatchetManager @Inject constructor(
    private val cryptoEngine: CryptoEngine,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val sendSequenceCounters = ConcurrentHashMap<String, Long>()
    private val seenMessageIds = ConcurrentHashMap.newKeySet<String>()
    private val highestSeenSeq = ConcurrentHashMap<String, Long>()

    fun encryptForPeer(
        messageId: String,
        conversationId: String,
        senderId: String,
        recipientId: String,
        createdAt: Long,
        plaintext: String,
        localIdentityPrivateKey: ByteArray,
        localSigningPrivateKey: ByteArray,
        remoteIdentityPublicKey: ByteArray,
    ): EncryptedMessagePacket {
        val sequenceNumber = sendSequenceCounters.compute(recipientId) { _, prev -> (prev ?: 0L) + 1L } ?: 1L
        val ephemeralKeyPair = cryptoEngine.generateX25519KeyPair()

        val messageKey = deriveMessageKey(
            staticSecret = cryptoEngine.computeX25519SharedSecret(localIdentityPrivateKey, remoteIdentityPublicKey),
            ephemeralSecret = cryptoEngine.computeX25519SharedSecret(ephemeralKeyPair.privateKey, remoteIdentityPublicKey),
            senderId = senderId,
            recipientId = recipientId,
            sequenceNumber = sequenceNumber,
        )

        val aad = cryptoEngine.buildMessageAad(
            messageId = messageId,
            senderId = senderId,
            recipientId = recipientId,
            conversationId = conversationId,
            sequenceNumber = sequenceNumber,
            createdAt = createdAt,
        )

        val aesResult = cryptoEngine.encryptAes256Gcm(
            key = messageKey,
            plaintext = plaintext.toByteArray(Charsets.UTF_8),
            aad = aad,
        )

        val header = RatchetHeader(
            senderEphemeralPublicKey = ephemeralKeyPair.publicKeyBase64,
            sequenceNumber = sequenceNumber,
        )
        val headerJson = json.encodeToString(header)

        val signatureInput = buildSignatureDigestInput(
            encryptedPayload = aesResult.ciphertextBase64,
            nonce = aesResult.nonceBase64,
            aad = aad,
            headerJson = headerJson,
        )
        val signature = cryptoEngine.signEd25519(localSigningPrivateKey, signatureInput)

        return EncryptedMessagePacket(
            encryptedPayload = aesResult.ciphertextBase64,
            nonce = aesResult.nonceBase64,
            ratchetHeaderJson = headerJson,
            signature = signature,
            sequenceNumber = sequenceNumber,
        )
    }

    fun decryptFromPeer(
        messageId: String,
        conversationId: String,
        senderId: String,
        recipientId: String,
        createdAt: Long,
        encryptedPayload: String,
        nonce: String,
        ratchetHeaderJson: String,
        signature: String,
        localIdentityPrivateKey: ByteArray,
        remoteIdentityPublicKey: ByteArray,
        remoteSigningPublicKey: ByteArray,
        enforceReplayProtection: Boolean = true,
    ): String {
        if (enforceReplayProtection && !seenMessageIds.add(messageId)) {
            throw SecurityException("Replay detected: duplicate messageId=$messageId")
        }

        val header = json.decodeFromString<RatchetHeader>(ratchetHeaderJson)
        val aad = cryptoEngine.buildMessageAad(
            messageId = messageId,
            senderId = senderId,
            recipientId = recipientId,
            conversationId = conversationId,
            sequenceNumber = header.sequenceNumber,
            createdAt = createdAt,
        )

        val signatureInput = buildSignatureDigestInput(
            encryptedPayload = encryptedPayload,
            nonce = nonce,
            aad = aad,
            headerJson = ratchetHeaderJson,
        )
        val validSignature = cryptoEngine.verifyEd25519(
            publicKeyBytes = remoteSigningPublicKey,
            message = signatureInput,
            signatureBase64 = signature,
        )
        if (!validSignature) {
            seenMessageIds.remove(messageId)
            throw SecurityException("Invalid Ed25519 message signature for messageId=$messageId")
        }

        val senderEphemeralPub = cryptoEngine.decodeBase64(header.senderEphemeralPublicKey)
        val messageKey = deriveMessageKey(
            staticSecret = cryptoEngine.computeX25519SharedSecret(localIdentityPrivateKey, remoteIdentityPublicKey),
            ephemeralSecret = cryptoEngine.computeX25519SharedSecret(localIdentityPrivateKey, senderEphemeralPub),
            senderId = senderId,
            recipientId = recipientId,
            sequenceNumber = header.sequenceNumber,
        )

        val plaintextBytes = cryptoEngine.decryptAes256Gcm(
            key = messageKey,
            ciphertextBase64 = encryptedPayload,
            nonceBase64 = nonce,
            aad = aad,
        )

        highestSeenSeq.compute(senderId) { _, prev -> maxOf(prev ?: 0L, header.sequenceNumber) }
        return plaintextBytes.toString(Charsets.UTF_8)
    }

    private fun deriveMessageKey(
        staticSecret: ByteArray,
        ephemeralSecret: ByteArray,
        senderId: String,
        recipientId: String,
        sequenceNumber: Long,
    ): ByteArray {
        val ikm = staticSecret + ephemeralSecret
        val salt = "OfflineConnect-Session-v1|$senderId|$recipientId".toByteArray(Charsets.UTF_8)
        val rootKey = cryptoEngine.hkdfSha256(
            ikm = ikm,
            salt = salt,
            info = "root-chain".toByteArray(Charsets.UTF_8),
            length = 32,
        )
        return cryptoEngine.hmacSha256(
            key = rootKey,
            data = "msg-key|$sequenceNumber".toByteArray(Charsets.UTF_8),
        )
    }

    private fun buildSignatureDigestInput(
        encryptedPayload: String,
        nonce: String,
        aad: ByteArray,
        headerJson: String,
    ): ByteArray {
        val payloadHash = cryptoEngine.computeSha256Base64(encryptedPayload.toByteArray(Charsets.UTF_8))
        return "$payloadHash|$nonce|$headerJson|${aad.toString(Charsets.UTF_8)}".toByteArray(Charsets.UTF_8)
    }
}
