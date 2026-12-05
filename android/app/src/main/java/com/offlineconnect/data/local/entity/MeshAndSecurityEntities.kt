package com.offlineconnect.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "relay_queue",
    indices = [
        Index("messageId"),
        Index("recipientId"),
        Index("expiresAt"),
    ],
)
data class RelayQueueEntity(
    @PrimaryKey val envelopeId: String,
    val messageId: String,
    val senderId: String,
    val recipientId: String,
    val serializedEnvelope: String,
    val envelopeType: EnvelopeType = EnvelopeType.MESSAGE,
    val hopCount: Int = 0,
    val maxHops: Int = 6,
    val remainingSprayCopies: Int = 4,
    val ttlSeconds: Long = 86_400L,
    val expiresAt: Long,
    val receivedFromPeerId: String? = null,
    val forwardedToPeerIdsJson: String = "[]",
    val sizeBytes: Int = 0,
    val priority: Int = 0,
    val createdAt: Long,
)

@Entity(
    tableName = "nearby_peers",
    indices = [Index("userId"), Index("connectionState"), Index("lastSeenAt")],
)
data class NearbyPeerEntity(
    @PrimaryKey val peerId: String,
    val endpointId: String? = null,
    val userId: String? = null,
    val displayName: String,
    val signingPublicKey: String? = null,
    val transportType: OfflineTransportType,
    val connectionState: PeerConnectionState = PeerConnectionState.DISCOVERED,
    val rssi: Int? = null,
    val supportsRelay: Boolean = false,
    val lastSeenAt: Long,
)

@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val syncKey: String,
    val lastSyncedTimestamp: Long = 0L,
    val cursorToken: String? = null,
    val status: String = "IDLE",
    val updatedAt: Long,
)

@Entity(
    tableName = "encryption_key_metadata",
    indices = [Index("userId"), Index("keyType"), Index("keystoreAlias")],
)
data class EncryptionKeyMetadataEntity(
    @PrimaryKey val keyId: String,
    val userId: String,
    val keyType: EncryptionKeyType,
    val keystoreAlias: String,
    val publicKeyBase64: String,
    val keyVersion: Int = 1,
    val isActive: Boolean = true,
    val createdAt: Long,
    val rotatedAt: Long? = null,
    val expiresAt: Long? = null,
)
