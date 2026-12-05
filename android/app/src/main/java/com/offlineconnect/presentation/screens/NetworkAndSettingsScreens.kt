package com.offlineconnect.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.offlineconnect.core.offline.DiscoveredPeer
import com.offlineconnect.data.local.entity.LocalUserEntity
import com.offlineconnect.data.local.entity.PeerConnectionState
import com.offlineconnect.data.local.entity.RelayQueueEntity
import com.offlineconnect.presentation.theme.ThemePreference

@Composable
fun NetworkScreen(
    isOnline: Boolean,
    isSocketConnected: Boolean,
    localUser: LocalUserEntity?,
    nearbyPeers: List<DiscoveredPeer>,
    relayQueue: List<RelayQueueEntity>,
) {
    val connectedPeers = nearbyPeers.count { it.connectionState == PeerConnectionState.CONNECTED }
    val activeRelays = nearbyPeers.count { it.connectionState == PeerConnectionState.CONNECTED && it.supportsRelay }
    val modeLabel = when {
        isOnline && connectedPeers > 0 -> "Hybrid (Online + Mesh)"
        isOnline -> "Online Messaging"
        connectedPeers > 0 -> "Offline Direct / Mesh"
        else -> "Offline Store-and-Forward"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Network & Mesh Diagnostics", style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Current Mode", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(modeLabel, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                HorizontalDivider()
                MetricRow("Internet Connectivity", if (isOnline) "Connected" else "Unavailable")
                MetricRow("Real-time Socket.IO", if (isSocketConnected) "Connected" else "Disconnected")
                MetricRow("Connected Nearby Peers", "$connectedPeers / ${nearbyPeers.size} discovered")
                MetricRow("Active Relay Nodes", "$activeRelays")
                MetricRow("Pending Relay Envelopes", "${relayQueue.size}")
                MetricRow("Device Relay Participation", if (localUser?.relayModeEnabled == true) "Enabled" else "Disabled (Opt-In)")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Mesh Routing Policy", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Binary Spray-and-Wait (L=4 copies, Max Hops=6, TTL=24h). Relay nodes verify Ed25519 envelope signatures and cannot decrypt payload contents.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun SettingsScreen(
    localUser: LocalUserEntity?,
    themePreference: ThemePreference,
    onRelayModeChanged: (Boolean) -> Unit,
    onThemeChanged: (ThemePreference) -> Unit,
    onLogout: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Hybrid Identity", style = MaterialTheme.typography.titleMedium)
                MetricRow("Display Name", localUser?.displayName ?: "—")
                MetricRow("Permanent User ID", localUser?.userId ?: "—")
                MetricRow("Account Status", localUser?.registrationStatus?.name ?: "LOCAL_ONLY")
                Spacer(Modifier.height(4.dp))
                Text("Key Fingerprint (Ed25519 + X25519)", style = MaterialTheme.typography.labelMedium)
                Text(localUser?.keyFingerprint ?: "—", style = MaterialTheme.typography.bodySmall)
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Mesh Relay Mode", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Store and forward encrypted envelopes for nearby peers. Automatically pauses below 20% battery.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = localUser?.relayModeEnabled == true,
                    onCheckedChange = onRelayModeChanged,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Appearance", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemePreference.entries.forEach { pref ->
                        FilterChip(
                            selected = themePreference == pref,
                            onClick = { onThemeChanged(pref) },
                            label = { Text(pref.name.lowercase().replaceFirstChar { it.uppercase() }) },
                        )
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Battery & Background Sync", style = MaterialTheme.typography.titleMedium)
                Text(
                    "For reliable offline mesh relaying, exclude Offline Connect from aggressive OEM battery restrictions in Android System Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        OutlinedButton(
            onClick = onLogout,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Switch Account / Logout")
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}
