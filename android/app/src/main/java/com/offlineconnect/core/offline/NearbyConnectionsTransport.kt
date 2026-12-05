package com.offlineconnect.core.offline

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.offlineconnect.data.local.entity.OfflineTransportType
import com.offlineconnect.data.local.entity.PeerConnectionState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NearbyConnectionsTransport @Inject constructor(
    @ApplicationContext private val context: Context,
) : OfflineTransport {

    override val transportType: OfflineTransportType = OfflineTransportType.NEARBY_CONNECTIONS

    private val client by lazy { Nearby.getConnectionsClient(context) }
    private val peerMap = ConcurrentHashMap<String, DiscoveredPeer>()

    private val _peers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    override val peers: StateFlow<List<DiscoveredPeer>> = _peers.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<IncomingPacket>(extraBufferCapacity = 128)
    override val incomingPackets: SharedFlow<IncomingPacket> = _incomingPackets.asSharedFlow()

    private var localName: String = "Offline Connect"

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            _incomingPackets.tryEmit(
                IncomingPacket(
                    fromPeerId = endpointId,
                    transportType = transportType,
                    payload = bytes,
                ),
            )
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    private val connectionLifecycleCallback = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            updatePeer(endpointId, info.endpointName, PeerConnectionState.PAIRING)
            // Accept link-layer connection; cryptographic Ed25519 handshake validates identity immediately after
            client.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
            val state = if (resolution.status.isSuccess) {
                PeerConnectionState.CONNECTED
            } else {
                PeerConnectionState.DISCONNECTED
            }
            val current = peerMap[endpointId]
            updatePeer(endpointId, current?.displayName ?: endpointId, state)
        }

        override fun onDisconnected(endpointId: String) {
            val current = peerMap[endpointId]
            updatePeer(endpointId, current?.displayName ?: endpointId, PeerConnectionState.DISCONNECTED)
        }
    }

    private val discoveryCallback = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            updatePeer(endpointId, info.endpointName, PeerConnectionState.DISCOVERED)
        }

        override fun onEndpointLost(endpointId: String) {
            peerMap.remove(endpointId)
            publishPeers()
        }
    }

    override fun startDiscovery(localDisplayName: String) {
        localName = localDisplayName
        val options = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        runCatching {
            client.startDiscovery(SERVICE_ID, discoveryCallback, options)
        }
    }

    override fun startAdvertising(localDisplayName: String) {
        localName = localDisplayName
        val options = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        runCatching {
            client.startAdvertising(localDisplayName, SERVICE_ID, connectionLifecycleCallback, options)
        }
    }

    override fun stopAll() {
        runCatching {
            client.stopDiscovery()
            client.stopAdvertising()
            client.stopAllEndpoints()
        }
        peerMap.clear()
        publishPeers()
    }

    override suspend fun connect(peerId: String): Boolean {
        return runCatching {
            client.requestConnection(localName, peerId, connectionLifecycleCallback)
            true
        }.getOrDefault(false)
    }

    override suspend fun disconnect(peerId: String) {
        runCatching { client.disconnectFromEndpoint(peerId) }
        val current = peerMap[peerId]
        if (current != null) {
            updatePeer(peerId, current.displayName, PeerConnectionState.DISCONNECTED)
        }
    }

    override suspend fun sendPacket(peerId: String, payload: ByteArray): Boolean {
        return runCatching {
            client.sendPayload(peerId, Payload.fromBytes(payload))
            true
        }.getOrDefault(false)
    }

    private fun updatePeer(endpointId: String, displayName: String, state: PeerConnectionState) {
        val existing = peerMap[endpointId]
        peerMap[endpointId] = (existing ?: DiscoveredPeer(
            peerId = endpointId,
            endpointId = endpointId,
            displayName = displayName,
            transportType = transportType,
            connectionState = state,
        )).copy(
            displayName = displayName,
            connectionState = state,
            lastSeenAt = System.currentTimeMillis(),
        )
        publishPeers()
    }

    private fun publishPeers() {
        _peers.update { peerMap.values.sortedByDescending { it.lastSeenAt } }
    }

    companion object {
        const val SERVICE_ID = "com.offlineconnect.mesh.v1"
    }
}
