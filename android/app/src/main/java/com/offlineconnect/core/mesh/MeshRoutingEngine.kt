package com.offlineconnect.core.mesh

import com.offlineconnect.core.crypto.CryptoEngine
import com.offlineconnect.data.local.entity.EnvelopeType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class MeshPeerInfo(
    val peerId: String,
    val userId: String,
    val supportsRelay: Boolean,
)

data class RelayActivityEvent(
    val timestamp: Long,
    val action: String,
    val detail: String,
)

data class StoredRelayItem(
    val envelope: MeshEnvelope,
    var remainingSprayCopies: Int,
    val receivedFromPeerId: String?,
    val forwardedToPeerIds: MutableSet<String> = mutableSetOf(),
    val sizeBytes: Int,
)

sealed interface IncomingEnvelopeOutcome {
    data class DeliveredLocally(val envelope: MeshEnvelope, val generatedAck: MeshEnvelope?) : IncomingEnvelopeOutcome
    data class AckReceivedForLocalMessage(val ackEnvelope: MeshEnvelope) : IncomingEnvelopeOutcome
    data class StoredForRelay(val envelope: MeshEnvelope) : IncomingEnvelopeOutcome
    data class Dropped(val reason: String) : IncomingEnvelopeOutcome
}

data class ForwardInstruction(
    val targetPeerId: String,
    val envelopeToSend: MeshEnvelope,
)

/**
 * Independent Store-and-Forward + Binary Spray-and-Wait Multi-Hop Mesh Routing Engine.
 *
 * Guarantees:
 * - Never decrypts payloads intended for other users
 * - Verifies Ed25519 immutableSignature before storing or forwarding
 * - Enforces TTL expiration, maxHops, duplicate suppression, and storage caps
 * - Uses Binary Spray-and-Wait (floor(L/2) forwarded, ceil(L/2) retained)
 * - Honors opt-in Relay Mode and battery-aware forwarding rules
 */
class MeshRoutingEngine(
    private val localUserId: String,
    private val localSigningPublicKey: String,
    private val localSigningPrivateKey: ByteArray,
    private val cryptoEngine: CryptoEngine,
    private val resourceChecker: ResourcePolicyChecker,
    val policy: MeshRoutingPolicy = MeshRoutingPolicy(),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val relayStore = ConcurrentHashMap<String, StoredRelayItem>()
    private val seenEnvelopeIds = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    var relayModeEnabled: Boolean = false

    private val _activityLog = MutableStateFlow<List<RelayActivityEvent>>(emptyList())
    val activityLog: StateFlow<List<RelayActivityEvent>> = _activityLog.asStateFlow()

    fun createOutgoingMessageEnvelope(
        messageId: String,
        recipientId: String,
        encryptedPayload: String,
        nonce: String,
        ratchetHeader: String,
        ttlSeconds: Long = policy.defaultTtlSeconds,
    ): MeshEnvelope {
        val now = clock()
        val envelope = MeshEnvelope(
            envelopeId = "env_${UUID.randomUUID().toString().replace("-", "").take(16)}",
            messageId = messageId,
            envelopeType = EnvelopeType.MESSAGE,
            senderId = localUserId,
            recipientId = recipientId,
            senderSigningPublicKey = localSigningPublicKey,
            encryptedPayload = encryptedPayload,
            nonce = nonce,
            ratchetHeader = ratchetHeader,
            createdAt = now,
            ttlSeconds = ttlSeconds,
            expiresAt = now + ttlSeconds * 1_000L,
            hopCount = 0,
            maxHops = policy.maxHops,
            sprayCopies = policy.initialSprayCopies,
        ).signWith(cryptoEngine, localSigningPrivateKey)

        enqueueLocal(envelope, receivedFromPeerId = null)
        recordActivity("ENQUEUED", "Message ${messageId.take(8)} queued (L=${envelope.sprayCopies})")
        return envelope
    }

    fun onIncomingEnvelope(envelope: MeshEnvelope, fromPeerId: String): IncomingEnvelopeOutcome {
        val now = clock()

        if (envelope.expiresAt <= now) {
            return IncomingEnvelopeOutcome.Dropped("Expired TTL")
        }

        if (envelope.hopCount > envelope.maxHops) {
            return IncomingEnvelopeOutcome.Dropped("Exceeded maxHops (${envelope.maxHops})")
        }

        if (!envelope.verifyIntegrity(cryptoEngine)) {
            recordActivity("REJECTED", "Tampered envelope ${envelope.envelopeId.take(8)} dropped")
            return IncomingEnvelopeOutcome.Dropped("Invalid Ed25519 signature")
        }

        if (!seenEnvelopeIds.add(envelope.envelopeId)) {
            return IncomingEnvelopeOutcome.Dropped("Duplicate envelope")
        }

        // Case 1: Envelope is addressed directly to this device's user
        if (envelope.recipientId == localUserId) {
            if (envelope.envelopeType == EnvelopeType.DELIVERY_ACK) {
                relayStore.values.removeIf { it.envelope.messageId == envelope.messageId }
                recordActivity("ACK_RECEIVED", "Delivery ACK confirmed for ${envelope.messageId.take(8)}")
                return IncomingEnvelopeOutcome.AckReceivedForLocalMessage(envelope)
            }

            // Generate signed DELIVERY_ACK to propagate back toward the original sender
            val ack = MeshEnvelope(
                envelopeId = "ack_${UUID.randomUUID().toString().replace("-", "").take(16)}",
                messageId = envelope.messageId,
                envelopeType = EnvelopeType.DELIVERY_ACK,
                senderId = localUserId,
                recipientId = envelope.senderId,
                senderSigningPublicKey = localSigningPublicKey,
                encryptedPayload = "ACK:${envelope.messageId}",
                nonce = "ack",
                ratchetHeader = "{}",
                createdAt = now,
                ttlSeconds = policy.defaultTtlSeconds,
                expiresAt = now + policy.defaultTtlSeconds * 1_000L,
                hopCount = 0,
                maxHops = policy.maxHops,
                sprayCopies = maxOf(2, policy.initialSprayCopies / 2),
            ).signWith(cryptoEngine, localSigningPrivateKey)

            enqueueLocal(ack, receivedFromPeerId = null)
            recordActivity("DELIVERED", "Delivered message ${envelope.messageId.take(8)} in ${envelope.hopCount} hop(s)")
            return IncomingEnvelopeOutcome.DeliveredLocally(envelope, ack)
        }

        // Case 2: Relay for another user — requires explicit Relay Mode opt-in & battery policy
        if (!relayModeEnabled) {
            return IncomingEnvelopeOutcome.Dropped("Relay mode disabled")
        }
        if (!resourceChecker.canRelay(policy)) {
            return IncomingEnvelopeOutcome.Dropped("Battery/power-save guardrail active")
        }

        // If an ACK passes through a relay, prune any stored message for that messageId
        if (envelope.envelopeType == EnvelopeType.DELIVERY_ACK) {
            relayStore.values.removeIf {
                it.envelope.messageId == envelope.messageId &&
                    it.envelope.envelopeType == EnvelopeType.MESSAGE
            }
        }

        enqueueLocal(envelope, receivedFromPeerId = fromPeerId)
        recordActivity("STORED_RELAY", "Stored ${envelope.envelopeType} ${envelope.messageId.take(8)} (hop ${envelope.hopCount})")
        return IncomingEnvelopeOutcome.StoredForRelay(envelope)
    }

    /**
     * Computes Spray-and-Wait forwarding instructions for a newly connected or available peer.
     */
    fun planForwardsForPeer(peer: MeshPeerInfo): List<ForwardInstruction> {
        pruneExpired()
        val now = clock()
        val instructions = mutableListOf<ForwardInstruction>()

        for (item in relayStore.values) {
            val env = item.envelope
            if (env.expiresAt <= now) continue
            if (item.receivedFromPeerId == peer.peerId) continue
            if (item.forwardedToPeerIds.contains(peer.peerId)) continue

            val isDirectRecipient = peer.userId == env.recipientId

            if (isDirectRecipient) {
                // Direct delivery always succeeds even in Wait phase (remainingSprayCopies == 1)
                val nextEnv = env.copy(
                    hopCount = env.hopCount + 1,
                    sprayCopies = 1,
                )
                instructions.add(ForwardInstruction(peer.peerId, nextEnv))
                item.forwardedToPeerIds.add(peer.peerId)
                recordActivity("DIRECT_DELIVER", "Direct handoff ${env.messageId.take(8)} -> ${peer.userId}")
                continue
            }

            // Relay forwarding requires peer relay capability, hop budget, and Spray copies > 1
            if (!peer.supportsRelay) continue
            if (env.hopCount + 1 >= env.maxHops) continue
            if (item.remainingSprayCopies <= 1) continue

            // Binary Spray-and-Wait split
            val copiesToSend = item.remainingSprayCopies / 2
            val copiesToKeep = item.remainingSprayCopies - copiesToSend
            item.remainingSprayCopies = copiesToKeep
            item.forwardedToPeerIds.add(peer.peerId)

            val forwardedEnvelope = env.copy(
                hopCount = env.hopCount + 1,
                sprayCopies = copiesToSend,
            )
            instructions.add(ForwardInstruction(peer.peerId, forwardedEnvelope))
            recordActivity(
                "SPRAY_FORWARD",
                "Sprayed $copiesToSend copy(s) of ${env.messageId.take(8)} to ${peer.userId} (hop ${forwardedEnvelope.hopCount})",
            )
        }

        return instructions
    }

    fun pruneExpired(): Int {
        val now = clock()
        var removed = 0
        val iter = relayStore.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value.envelope.expiresAt <= now) {
                iter.remove()
                removed++
            }
        }
        return removed
    }

    fun getQueuedCount(): Int = relayStore.size

    fun getTotalStorageBytes(): Long = relayStore.values.sumOf { it.sizeBytes.toLong() }

    private fun enqueueLocal(envelope: MeshEnvelope, receivedFromPeerId: String?) {
        val estimatedSize = envelope.encryptedPayload.length + envelope.ratchetHeader.length + 256
        enforceStorageQuota(estimatedSize)
        seenEnvelopeIds.add(envelope.envelopeId)
        relayStore[envelope.envelopeId] = StoredRelayItem(
            envelope = envelope,
            remainingSprayCopies = envelope.sprayCopies,
            receivedFromPeerId = receivedFromPeerId,
            sizeBytes = estimatedSize,
        )
    }

    private fun enforceStorageQuota(incomingBytes: Int) {
        while (getTotalStorageBytes() + incomingBytes > policy.maxRelayQueueBytes && relayStore.isNotEmpty()) {
            val oldest = relayStore.values.minByOrNull { it.envelope.createdAt } ?: break
            relayStore.remove(oldest.envelope.envelopeId)
        }
    }

    private fun recordActivity(action: String, detail: String) {
        val next = (listOf(RelayActivityEvent(clock(), action, detail)) + _activityLog.value).take(50)
        _activityLog.value = next
    }
}
