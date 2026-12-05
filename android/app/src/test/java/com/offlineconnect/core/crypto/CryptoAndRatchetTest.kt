package com.offlineconnect.core.crypto

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class CryptoAndRatchetTest {

    private val crypto = CryptoEngine()
    private val ratchet = SessionRatchetManager(crypto)

    @Test
    fun `ed25519 signing verifies valid signature and rejects tampered payload`() {
        val keyPair = crypto.generateEd25519KeyPair()
        val msg = "Offline Connect Mesh Envelope".toByteArray()

        val sig = crypto.signEd25519(keyPair.privateKey, msg)
        assertThat(crypto.verifyEd25519(keyPair.publicKey, msg, sig)).isTrue()
        assertThat(crypto.verifyEd25519(keyPair.publicKey, "Tampered".toByteArray(), sig)).isFalse()
    }

    @Test
    fun `e2ee session encrypts and decrypts with AAD and blocks replay`() {
        val aliceSign = crypto.generateEd25519KeyPair()
        val aliceId = crypto.generateX25519KeyPair()
        val bobId = crypto.generateX25519KeyPair()

        val now = 1764930000000L
        val packet = ratchet.encryptForPeer(
            messageId = "550e8400-e29b-41d4-a716-446655440000",
            conversationId = "conv_alice_bob",
            senderId = "usr_alice",
            recipientId = "usr_bob",
            createdAt = now,
            plaintext = "Hello from offline mesh!",
            localIdentityPrivateKey = aliceId.privateKey,
            localSigningPrivateKey = aliceSign.privateKey,
            remoteIdentityPublicKey = bobId.publicKey,
        )

        val decrypted = ratchet.decryptFromPeer(
            messageId = "550e8400-e29b-41d4-a716-446655440000",
            conversationId = "conv_alice_bob",
            senderId = "usr_alice",
            recipientId = "usr_bob",
            createdAt = now,
            encryptedPayload = packet.encryptedPayload,
            nonce = packet.nonce,
            ratchetHeaderJson = packet.ratchetHeaderJson,
            signature = packet.signature,
            localIdentityPrivateKey = bobId.privateKey,
            remoteIdentityPublicKey = aliceId.publicKey,
            remoteSigningPublicKey = aliceSign.publicKey,
        )

        assertThat(decrypted).isEqualTo("Hello from offline mesh!")

        // Replay of the exact same messageId must be rejected
        assertThrows(SecurityException::class.java) {
            ratchet.decryptFromPeer(
                messageId = "550e8400-e29b-41d4-a716-446655440000",
                conversationId = "conv_alice_bob",
                senderId = "usr_alice",
                recipientId = "usr_bob",
                createdAt = now,
                encryptedPayload = packet.encryptedPayload,
                nonce = packet.nonce,
                ratchetHeaderJson = packet.ratchetHeaderJson,
                signature = packet.signature,
                localIdentityPrivateKey = bobId.privateKey,
                remoteIdentityPublicKey = aliceId.publicKey,
                remoteSigningPublicKey = aliceSign.publicKey,
            )
        }
    }

    @Test
    fun `in-memory secret storage cipher wraps and unwraps private keys`() {
        val cipher = InMemorySecretStorageCipher()
        val secret = crypto.generateX25519KeyPair().privateKey
        val wrapped = cipher.encryptSecret("test_alias", secret)
        assertThat(cipher.decryptSecret("test_alias", wrapped)).isEqualTo(secret)
    }
}
