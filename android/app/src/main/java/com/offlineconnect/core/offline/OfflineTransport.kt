package com.offlineconnect.core.offline

import com.offlineconnect.core.crypto.CryptoEngine
import com.offlineconnect.data.local.entity.OfflineTransportType
import com.offlineconnect.data.local.entity.PeerConnectionState
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class DiscoveredPeer(
    val peerId: String,
    val endpointId: String,
    val displayName: String,
    val transportType: OfflineTransportType,
    val connectionState: PeerConnectionState,
    val userId: String? = null,
    val signingPublicKey: String? = null,
    val rssi: Int? = null,
    val supportsRelay: Boolean = false,
    val lastSeenAt: Long = System.currentTimeMillis(),
)

data class IncomingPacket(
    val fromPeerId: String,
    val transportType: OfflineTransportType,
    val payload: ByteArray,
    val receivedAt: Long = System.currentTimeMillis(),
)

interface OfflineTransport {
    val transportType: OfflineTransportType
    val peers: StateFlow<List<DiscoveredPeer>>
    val incomingPackets: SharedFlow<IncomingPacket>

    fun startDiscovery(localDisplayName: String)
    fun startAdvertising(localDisplayName: String)
    fun stopAll()
    suspend fun connect(peerId: String): Boolean
    suspend fun disconnect(peerId: String)
    suspend fun sendPacket(peerId: String, payload: ByteArray): Boolean
}

@Serializable
data class PeerHandshakePacket(
    val type: String = "HANDSHAKE",
    val userId: String,
    val deviceId: String,
    val displayName: String,
    val identityPublicKey: String,
    val signingPublicKey: String,
    val supportsRelay: Boolean,
    val nonce: String,
    val timestamp: Long,
    val signature: String,
)

@Singleton
class PeerHandshakeProtocol @Inject constructor(
    private val cryptoEngine: CryptoEngine,
    private val json: Json,
) {
    fun createSignedHandshake(
        userId: String,
        deviceId: String,
        displayName: String,
        identityPublicKey: String,
        signingPublicKey: String,
        signingPrivateKey: ByteArray,
        supportsRelay: Boolean,
        nonce: String,
    ): ByteArray {
        val now = System.currentTimeMillis()
        val canonical = canonicalBytes(userId, deviceId, identityPublicKey, signingPublicKey, supportsRelay, nonce, now)
        val signature = cryptoEngine.signEd25519(signingPrivateKey, canonical)
        val packet = PeerHandshakePacket(
            userId = userId,
            deviceId = deviceId,
            displayName = displayName,
            identityPublicKey = identityPublicKey,
            signingPublicKey = signingPublicKey,
            supportsRelay = supportsRelay,
            nonce = nonce,
            timestamp = now,
            signature = signature,
        )
        return json.encodeToString(packet).toByteArray(Charsets.UTF_8)
    }

    fun verifyHandshake(rawBytes: ByteArray): PeerHandshakePacket? {
        return runCatching {
            val packet = json.decodeFromString<PeerHandshakePacket>(rawBytes.toString(Charsets.UTF_8))
            if (packet.type != "HANDSHAKE") return null
            val canonical = canonicalBytes(
                packet.userId,
                packet.deviceId,
                packet.identityPublicKey,
                packet.signingPublicKey,
                packet.supportsRelay,
                packet.nonce,
                packet.timestamp,
            )
            val valid = cryptoEngine.verifyEd25519(
                publicKeyBytes = cryptoEngine.decodeBase64(packet.signingPublicKey),
                message = canonical,
                signatureBase64 = packet.signature,
            )
            if (valid) packet else null
        }.getOrNull()
    }

    private fun canonicalBytes(
        userId: String,
        deviceId: String,
        identityPublicKey: String,
        signingPublicKey: String,
        supportsRelay: Boolean,
        nonce: String,
        timestamp: Long,
    ): ByteArray = "$userId|$deviceId|$identityPublicKey|$signingPublicKey|$supportsRelay|$nonce|$timestamp"
        .toByteArray(Charsets.UTF_8)
}
