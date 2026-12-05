package com.offlineconnect.core.mesh

import com.google.common.truth.Truth.assertThat
import com.offlineconnect.core.crypto.CryptoEngine
import org.junit.Test

class MeshRoutingEngineTest {

    private val crypto = CryptoEngine()

    private class FakeResourceChecker(
        private val state: DevicePowerState = DevicePowerState(85, isCharging = false, isPowerSaveMode = false),
    ) : ResourcePolicyChecker {
        override fun getPowerState(): DevicePowerState = state
    }

    private fun createNode(
        userId: String,
        relayEnabled: Boolean,
        powerState: DevicePowerState = DevicePowerState(85, false, false),
        clock: () -> Long = { 1764930000000L },
    ): MeshRoutingEngine {
        val keys = crypto.generateEd25519KeyPair()
        return MeshRoutingEngine(
            localUserId = userId,
            localSigningPublicKey = keys.publicKeyBase64,
            localSigningPrivateKey = keys.privateKey,
            cryptoEngine = crypto,
            resourceChecker = FakeResourceChecker(powerState),
            policy = MeshRoutingPolicy(maxHops = 5, initialSprayCopies = 4, defaultTtlSeconds = 3600),
            clock = clock,
        ).apply { relayModeEnabled = relayEnabled }
    }

    @Test
    fun `multi-hop spray-and-wait delivers A to B to C to D and propagates ACK back to A`() {
        val nodeA = createNode("usr_A", relayEnabled = true)
        val nodeB = createNode("usr_B", relayEnabled = true)
        val nodeC = createNode("usr_C", relayEnabled = true)
        val nodeD = createNode("usr_D", relayEnabled = false)

        // 1. Node A creates encrypted envelope addressed to Node D (L=4)
        nodeA.createOutgoingMessageEnvelope(
            messageId = "msg-uuid-1001",
            recipientId = "usr_D",
            encryptedPayload = "opaque-aes-256-gcm-ciphertext",
            nonce = "nonce-12b",
            ratchetHeader = "{\"seq\":1}",
        )

        // 2. Node A meets Relay B -> Binary Spray sends L/2 = 2 copies, keeps 2
        val aToB = nodeA.planForwardsForPeer(MeshPeerInfo("peer_B", "usr_B", supportsRelay = true))
        assertThat(aToB).hasSize(1)
        assertThat(aToB[0].envelopeToSend.sprayCopies).isEqualTo(2)
        assertThat(aToB[0].envelopeToSend.hopCount).isEqualTo(1)

        val bOutcome = nodeB.onIncomingEnvelope(aToB[0].envelopeToSend, fromPeerId = "peer_A")
        assertThat(bOutcome).isInstanceOf(IncomingEnvelopeOutcome.StoredForRelay::class.java)

        // 3. Relay B meets Relay C -> Binary Spray sends 1 copy, keeps 1 (Wait phase)
        val bToC = nodeB.planForwardsForPeer(MeshPeerInfo("peer_C", "usr_C", supportsRelay = true))
        assertThat(bToC).hasSize(1)
        assertThat(bToC[0].envelopeToSend.sprayCopies).isEqualTo(1)
        assertThat(bToC[0].envelopeToSend.hopCount).isEqualTo(2)

        val cOutcome = nodeC.onIncomingEnvelope(bToC[0].envelopeToSend, fromPeerId = "peer_B")
        assertThat(cOutcome).isInstanceOf(IncomingEnvelopeOutcome.StoredForRelay::class.java)

        // 4. Relay C meets Destination D -> Direct delivery succeeds even with sprayCopies == 1
        val cToD = nodeC.planForwardsForPeer(MeshPeerInfo("peer_D", "usr_D", supportsRelay = false))
        assertThat(cToD).hasSize(1)
        assertThat(cToD[0].envelopeToSend.hopCount).isEqualTo(3)

        val dOutcome = nodeD.onIncomingEnvelope(cToD[0].envelopeToSend, fromPeerId = "peer_C")
        assertThat(dOutcome).isInstanceOf(IncomingEnvelopeOutcome.DeliveredLocally::class.java)
        val delivered = dOutcome as IncomingEnvelopeOutcome.DeliveredLocally
        assertThat(delivered.generatedAck).isNotNull()

        // 5. Propagate DELIVERY_ACK back from D -> C -> A
        val dToC = nodeD.planForwardsForPeer(MeshPeerInfo("peer_C", "usr_C", supportsRelay = true))
        assertThat(dToC).isNotEmpty()
        nodeC.onIncomingEnvelope(dToC[0].envelopeToSend, fromPeerId = "peer_D")

        val cToA = nodeC.planForwardsForPeer(MeshPeerInfo("peer_A", "usr_A", supportsRelay = true))
        assertThat(cToA).isNotEmpty()
        val aAckOutcome = nodeA.onIncomingEnvelope(cToA[0].envelopeToSend, fromPeerId = "peer_C")
        assertThat(aAckOutcome).isInstanceOf(IncomingEnvelopeOutcome.AckReceivedForLocalMessage::class.java)
        assertThat(nodeA.getQueuedCount()).isEqualTo(0)
    }

    @Test
    fun `relay rejects tampered envelope and respects battery and opt-in policies`() {
        val sender = createNode("usr_sender", relayEnabled = true)
        val relay = createNode("usr_relay", relayEnabled = true)
        val lowBatteryRelay = createNode(
            "usr_lowbat",
            relayEnabled = true,
            powerState = DevicePowerState(12, isCharging = false, isPowerSaveMode = false),
        )
        val optOutNode = createNode("usr_optout", relayEnabled = false)

        val env = sender.createOutgoingMessageEnvelope(
            messageId = "msg-uuid-2002",
            recipientId = "usr_dest",
            encryptedPayload = "authentic-ciphertext",
            nonce = "nonce-12b",
            ratchetHeader = "{}",
        )

        // Tampered payload must be dropped by Ed25519 integrity check
        val tampered = env.copy(encryptedPayload = "malicious-modified-ciphertext")
        val tamperResult = relay.onIncomingEnvelope(tampered, fromPeerId = "peer_sender")
        assertThat(tamperResult).isInstanceOf(IncomingEnvelopeOutcome.Dropped::class.java)

        // Low-battery device must refuse relay
        val lowBatResult = lowBatteryRelay.onIncomingEnvelope(env, fromPeerId = "peer_sender")
        assertThat(lowBatResult).isInstanceOf(IncomingEnvelopeOutcome.Dropped::class.java)

        // Opt-out device must refuse relay
        val optOutResult = optOutNode.onIncomingEnvelope(env, fromPeerId = "peer_sender")
        assertThat(optOutResult).isInstanceOf(IncomingEnvelopeOutcome.Dropped::class.java)
    }
}
