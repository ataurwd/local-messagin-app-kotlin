package com.offlineconnect.core.offline

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import com.offlineconnect.data.local.entity.OfflineTransportType
import com.offlineconnect.data.local.entity.PeerConnectionState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Low-power Bluetooth LE discovery & RSSI signal monitor.
 * Used for low-energy peer presence detection and handoff to Nearby Connections / Wi-Fi Direct.
 */
@Singleton
class BleDiscoveryTransport @Inject constructor(
    @ApplicationContext private val context: Context,
) : OfflineTransport {

    override val transportType: OfflineTransportType = OfflineTransportType.BLE

    private val bluetoothAdapter by lazy {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    }
    private val discoveredMap = ConcurrentHashMap<String, DiscoveredPeer>()

    private val _peers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    override val peers: StateFlow<List<DiscoveredPeer>> = _peers.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<IncomingPacket>(extraBufferCapacity = 32)
    override val incomingPackets: SharedFlow<IncomingPacket> = _incomingPackets.asSharedFlow()

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val address = result.device?.address ?: return
            val name = runCatching { result.device.name }.getOrNull() ?: "BLE Peer ${address.takeLast(5)}"
            discoveredMap[address] = DiscoveredPeer(
                peerId = "ble_$address",
                endpointId = address,
                displayName = name,
                transportType = transportType,
                connectionState = PeerConnectionState.DISCOVERED,
                rssi = result.rssi,
                lastSeenAt = System.currentTimeMillis(),
            )
            _peers.value = discoveredMap.values.sortedByDescending { it.rssi ?: -100 }
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {}

    @SuppressLint("MissingPermission")
    override fun startDiscovery(localDisplayName: String) {
        val scanner = bluetoothAdapter?.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(OFFLINE_CONNECT_BLE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
            .build()
        runCatching { scanner.startScan(listOf(filter), settings, scanCallback) }
    }

    @SuppressLint("MissingPermission")
    override fun startAdvertising(localDisplayName: String) {
        val advertiser = bluetoothAdapter?.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(OFFLINE_CONNECT_BLE_UUID))
            .build()
        runCatching { advertiser.startAdvertising(settings, data, advertiseCallback) }
    }

    @SuppressLint("MissingPermission")
    override fun stopAll() {
        runCatching {
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
            bluetoothAdapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback)
        }
        discoveredMap.clear()
        _peers.value = emptyList()
    }

    override suspend fun connect(peerId: String): Boolean = false

    override suspend fun disconnect(peerId: String) = Unit

    override suspend fun sendPacket(peerId: String, payload: ByteArray): Boolean = false

    companion object {
        val OFFLINE_CONNECT_BLE_UUID: UUID =
            UUID.fromString("7F4E2C10-9B3A-4D51-A1E2-0FF11EC044EC")
    }
}
