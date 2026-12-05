package com.offlineconnect.core.offline

import com.offlineconnect.data.local.dao.MeshAndSyncDao
import com.offlineconnect.data.local.entity.NearbyPeerEntity
import com.offlineconnect.data.local.entity.OfflineTransportType
import com.offlineconnect.data.local.entity.PeerConnectionState
import com.offlineconnect.domain.identity.IdentityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OfflineTransportCoordinator @Inject constructor(
    private val nearbyTransport: NearbyConnectionsTransport,
    private val wifiDirectTransport: WifiDirectTransport,
    private val bleTransport: BleDiscoveryTransport,
    private val handshakeProtocol: PeerHandshakeProtocol,
    private val identityManager: IdentityManager,
    private val meshAndSyncDao: MeshAndSyncDao,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val verifiedPeerSessions = ConcurrentHashMap<String, PeerHandshakePacket>()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _allPeers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    val allPeers: StateFlow<List<DiscoveredPeer>> = _allPeers.asStateFlow()

    private val _incomingMeshPayloads = MutableSharedFlow<IncomingPacket>(extraBufferCapacity = 128)
    val incomingMeshPayloads: SharedFlow<IncomingPacket> = _incomingMeshPayloads.asSharedFlow()

    init {
        observeTransports()
    }

    fun startDiscoveryAndAdvertising() {
        scope.launch {
            val localUser = identityManager.getLocalUser()
            val displayName = localUser?.displayName ?: "Offline Connect"
            _isScanning.value = true
            nearbyTransport.startAdvertising(displayName)
            nearbyTransport.startDiscovery(displayName)
            wifiDirectTransport.startDiscovery(displayName)
            bleTransport.startAdvertising(displayName)
            bleTransport.startDiscovery(displayName)
        }
    }

    fun stopAll() {
        _isScanning.value = false
        nearbyTransport.stopAll()
        wifiDirectTransport.stopAll()
        bleTransport.stopAll()
    }

    suspend fun connectPeer(peer: DiscoveredPeer): Boolean {
        val connected = when (peer.transportType) {
            OfflineTransportType.NEARBY_CONNECTIONS -> nearbyTransport.connect(peer.peerId)
            OfflineTransportType.WIFI_DIRECT -> wifiDirectTransport.connect(peer.peerId)
            OfflineTransportType.BLE -> false
        }
        if (connected) {
            sendHandshake(peer.peerId, peer.transportType)
        }
        return connected
    }

    suspend fun disconnectPeer(peer: DiscoveredPeer) {
        verifiedPeerSessions.remove(peer.peerId)
        when (peer.transportType) {
            OfflineTransportType.NEARBY_CONNECTIONS -> nearbyTransport.disconnect(peer.peerId)
            OfflineTransportType.WIFI_DIRECT -> wifiDirectTransport.disconnect(peer.peerId)
            OfflineTransportType.BLE -> bleTransport.disconnect(peer.peerId)
        }
    }

    suspend fun sendPayload(peerId: String, transportType: OfflineTransportType, payload: ByteArray): Boolean {
        return when (transportType) {
            OfflineTransportType.NEARBY_CONNECTIONS -> nearbyTransport.sendPacket(peerId, payload)
            OfflineTransportType.WIFI_DIRECT -> wifiDirectTransport.sendPacket(peerId, payload)
            OfflineTransportType.BLE -> bleTransport.sendPacket(peerId, payload)
        }
    }

    fun getVerifiedPeer(peerId: String): PeerHandshakePacket? = verifiedPeerSessions[peerId]

    private suspend fun sendHandshake(peerId: String, transportType: OfflineTransportType) {
        val user = identityManager.getLocalUser() ?: return
        val device = identityManager.getCurrentDevice() ?: return
        val bytes = handshakeProtocol.createSignedHandshake(
            userId = user.userId,
            deviceId = device.deviceId,
            displayName = user.displayName,
            identityPublicKey = user.identityPublicKey,
            signingPublicKey = user.signingPublicKey,
            signingPrivateKey = identityManager.getLocalSigningPrivateKey(),
            supportsRelay = user.relayModeEnabled,
            nonce = UUID.randomUUID().toString(),
        )
        sendPayload(peerId, transportType, bytes)
    }

    private fun observeTransports() {
        scope.launch {
            combine(
                nearbyTransport.peers,
                wifiDirectTransport.peers,
                bleTransport.peers,
            ) { nearby, wifi, ble ->
                (nearby + wifi + ble).map { peer ->
                    val verified = verifiedPeerSessions[peer.peerId]
                    peer.copy(
                        userId = verified?.userId ?: peer.userId,
                        signingPublicKey = verified?.signingPublicKey ?: peer.signingPublicKey,
                        supportsRelay = verified?.supportsRelay ?: peer.supportsRelay,
                    )
                }
            }.collect { combined ->
                _allPeers.value = combined
                for (peer in combined) {
                    meshAndSyncDao.upsertNearbyPeer(
                        NearbyPeerEntity(
                            peerId = peer.peerId,
                            endpointId = peer.endpointId,
                            userId = peer.userId,
                            displayName = peer.displayName,
                            signingPublicKey = peer.signingPublicKey,
                            transportType = peer.transportType,
                            connectionState = peer.connectionState,
                            rssi = peer.rssi,
                            supportsRelay = peer.supportsRelay,
                            lastSeenAt = peer.lastSeenAt,
                        ),
                    )
                    if (peer.connectionState == PeerConnectionState.CONNECTED && !verifiedPeerSessions.containsKey(peer.peerId)) {
                        sendHandshake(peer.peerId, peer.transportType)
                    }
                }
            }
        }

        scope.launch {
            merge(
                nearbyTransport.incomingPackets,
                wifiDirectTransport.incomingPackets,
                bleTransport.incomingPackets,
            ).collect { packet ->
                val handshake = handshakeProtocol.verifyHandshake(packet.payload)
                if (handshake != null) {
                    verifiedPeerSessions[packet.fromPeerId] = handshake
                } else {
                    _incomingMeshPayloads.emit(packet)
                }
            }
        }
    }
}
