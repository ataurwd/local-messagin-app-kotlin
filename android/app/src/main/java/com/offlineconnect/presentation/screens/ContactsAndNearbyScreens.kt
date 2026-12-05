package com.offlineconnect.presentation.screens

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.offlineconnect.core.offline.DiscoveredPeer
import com.offlineconnect.data.local.entity.ContactEntity
import com.offlineconnect.data.local.entity.PeerConnectionState
import com.offlineconnect.data.local.entity.VerificationStatus
import com.offlineconnect.data.remote.RemoteUserDto

@Composable
fun ContactsScreen(
    contacts: List<ContactEntity>,
    remoteSearchResults: List<RemoteUserDto>,
    myQrPayload: String?,
    onSearchOnlineUsers: (String) -> Unit,
    onLoadQr: () -> Unit,
    onAddManualContact: (String, String, String?) -> Unit,
    onVerifyQrPayload: (String) -> Unit,
    onStartChat: (ContactEntity) -> Unit,
    onStartRemoteChat: (RemoteUserDto) -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }
    var showMyQrDialog by remember { mutableStateOf(false) }
    var showVerifyQrDialog by remember { mutableStateOf(false) }

    val filtered = remember(contacts, search) {
        if (search.isBlank()) contacts
        else contacts.filter {
            it.displayName.contains(search, true) ||
                (it.username ?: "").contains(search, true) ||
                it.contactUserId.contains(search, true)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Contacts", style = MaterialTheme.typography.headlineSmall)
            Row {
                IconButton(onClick = { onLoadQr(); showMyQrDialog = true }) {
                    Icon(Icons.Rounded.QrCode2, contentDescription = "My QR Code")
                }
                IconButton(onClick = { showVerifyQrDialog = true }) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = "Verify QR")
                }
                IconButton(onClick = { showAddDialog = true }) {
                    Icon(Icons.Rounded.PersonAdd, contentDescription = "Add Contact")
                }
            }
        }

        OutlinedTextField(
            value = search,
            onValueChange = {
                search = it
                onSearchOnlineUsers(it)
            },
            placeholder = { Text("Search existing users by @username or User ID") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (remoteSearchResults.isNotEmpty()) {
                item {
                    Text(
                        "Online Directory Results",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(remoteSearchResults, key = { "remote_${it.id}" }) { remote ->
                    Card(modifier = Modifier.fillMaxWidth().clickable { onStartRemoteChat(remote) }) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(remote.displayName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = remote.username?.let { "@$it • ${remote.id}" } ?: remote.id,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Button(onClick = { onStartRemoteChat(remote) }) { Text("Message") }
                        }
                    }
                }
            }

            items(filtered, key = { it.contactUserId }) { contact ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable { onStartChat(contact) },
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(contact.displayName, style = MaterialTheme.typography.titleMedium)
                                if (contact.verificationStatus == VerificationStatus.QR_VERIFIED) {
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        Icons.Rounded.VerifiedUser,
                                        contentDescription = "Verified",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Text(
                                text = contact.username?.let { "@$it • ${contact.contactUserId}" } ?: contact.contactUserId,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var userId by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        var username by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add Contact") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = userId, onValueChange = { userId = it }, label = { Text("User ID (usr_...)") })
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Display Name") })
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Username (optional)") })
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (userId.isNotBlank()) {
                            onAddManualContact(userId, name, username)
                            showAddDialog = false
                        }
                    },
                ) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("Cancel") } },
        )
    }

    if (showMyQrDialog) {
        val qrBitmap = remember(myQrPayload) { myQrPayload?.let { generateQrBitmap(it, 512) } }
        AlertDialog(
            onDismissRequest = { showMyQrDialog = false },
            title = { Text("My Identity QR") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (qrBitmap != null) {
                        Image(bitmap = qrBitmap, contentDescription = "Identity QR", modifier = Modifier.size(220.dp))
                    } else {
                        Text("Generating identity QR...")
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Scan on another device to verify your Ed25519 + X25519 public keys.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showMyQrDialog = false }) { Text("Done") } },
        )
    }

    if (showVerifyQrDialog) {
        var qrText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showVerifyQrDialog = false },
            title = { Text("Verify Contact QR Payload") },
            text = {
                OutlinedTextField(
                    value = qrText,
                    onValueChange = { qrText = it },
                    label = { Text("Scanned / Pasted QR JSON") },
                    maxLines = 5,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onVerifyQrPayload(qrText)
                        showVerifyQrDialog = false
                    },
                ) { Text("Verify & Save") }
            },
            dismissButton = { TextButton(onClick = { showVerifyQrDialog = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun NearbyScreen(
    peers: List<DiscoveredPeer>,
    isScanning: Boolean,
    onToggleScan: () -> Unit,
    onConnect: (DiscoveredPeer) -> Unit,
    onDisconnect: (DiscoveredPeer) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Nearby Devices", style = MaterialTheme.typography.headlineSmall)
            Button(onClick = onToggleScan) {
                Icon(Icons.Rounded.BluetoothSearching, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (isScanning) "Stop Scan" else "Scan")
            }
        }
        Spacer(Modifier.height(12.dp))

        if (peers.isEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (isScanning) {
                        "Scanning via Google Nearby Connections, Wi-Fi Direct, and BLE..."
                    } else {
                        "Tap Scan to discover nearby Offline Connect devices without Internet."
                    },
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(peers, key = { it.peerId }) { peer ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(peer.displayName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = buildString {
                                        append(peer.transportType.name)
                                        append(" • ")
                                        append(peer.connectionState.name)
                                        peer.rssi?.let { append(" • ${it} dBm") }
                                        if (peer.supportsRelay) append(" • Relay")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (peer.connectionState == PeerConnectionState.CONNECTED) {
                                OutlinedButton(onClick = { onDisconnect(peer) }) { Text("Disconnect") }
                            } else {
                                Button(onClick = { onConnect(peer) }) { Text("Connect") }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): ImageBitmap? {
    return runCatching {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                bmp.setPixel(x, y, if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE)
            }
        }
        bmp.asImageBitmap()
    }.getOrNull()
}
