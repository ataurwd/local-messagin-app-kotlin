package com.offlineconnect.core.offline

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import com.offlineconnect.data.local.entity.OfflineTransportType
import com.offlineconnect.data.local.entity.PeerConnectionState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Android Wi-Fi Direct transport for high-throughput direct P2P offline communication.
 */
@Singleton
class WifiDirectTransport @Inject constructor(
    @ApplicationContext private val context: Context,
) : OfflineTransport {

    override val transportType: OfflineTransportType = OfflineTransportType.WIFI_DIRECT

    private val manager: WifiP2pManager? by lazy {
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    }
    private var channel: WifiP2pManager.Channel? = null
    private val peerHostAddresses = ConcurrentHashMap<String, String>()

    private val _peers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    override val peers: StateFlow<List<DiscoveredPeer>> = _peers.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<IncomingPacket>(extraBufferCapacity = 64)
    override val incomingPackets: SharedFlow<IncomingPacket> = _incomingPackets.asSharedFlow()

    @SuppressLint("MissingPermission")
    override fun startDiscovery(localDisplayName: String) {
        val mgr = manager ?: return
        if (channel == null) {
            channel = mgr.initialize(context, context.mainLooper, null)
        }
        val ch = channel ?: return
        runCatching {
            mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    mgr.requestPeers(ch) { peerList ->
                        val discovered = peerList.deviceList.map { device ->
                            DiscoveredPeer(
                                peerId = "p2p_${device.deviceAddress}",
                                endpointId = device.deviceAddress,
                                displayName = device.deviceName.ifBlank { device.deviceAddress },
                                transportType = transportType,
                                connectionState = PeerConnectionState.DISCOVERED,
                            )
                        }
                        _peers.value = discovered
                    }
                }

                override fun onFailure(reasonCode: Int) = Unit
            })
        }
    }

    override fun startAdvertising(localDisplayName: String) {
        startDiscovery(localDisplayName)
    }

    override fun stopAll() {
        val mgr = manager ?: return
        val ch = channel ?: return
        runCatching { mgr.stopPeerDiscovery(ch, null) }
        _peers.value = emptyList()
    }

    @SuppressLint("MissingPermission")
    override suspend fun connect(peerId: String): Boolean {
        val mgr = manager ?: return false
        val ch = channel ?: return false
        val macAddress = peerId.removePrefix("p2p_")
        val config = WifiP2pConfig().apply { deviceAddress = macAddress }
        return runCatching {
            mgr.connect(ch, config, null)
            true
        }.getOrDefault(false)
    }

    override suspend fun disconnect(peerId: String) {
        val mgr = manager ?: return
        val ch = channel ?: return
        runCatching { mgr.removeGroup(ch, null) }
        peerHostAddresses.remove(peerId)
    }

    override suspend fun sendPacket(peerId: String, payload: ByteArray): Boolean =
        withContext(Dispatchers.IO) {
            val host = peerHostAddresses[peerId] ?: return@withContext false
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, P2P_PORT), 5_000)
                    DataOutputStream(socket.getOutputStream()).use { out ->
                        out.writeInt(payload.size)
                        out.write(payload)
                        out.flush()
                    }
                }
                true
            }.getOrDefault(false)
        }

    fun registerPeerHostAddress(peerId: String, hostAddress: String) {
        peerHostAddresses[peerId] = hostAddress
    }

    companion object {
        const val P2P_PORT = 8988
    }
}
