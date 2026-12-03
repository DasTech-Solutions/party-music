package com.example.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.ConnectedDevice
import com.example.core.model.DeviceApprovalStatus
import com.example.core.model.NetworkHealth
import com.example.core.model.NetworkLoadLevel
import com.example.core.model.PartyRoom
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.SyncTopBar
import com.example.ui.theme.SyncError
import com.example.ui.theme.SyncSuccess
import com.example.ui.theme.SyncWarning

@Composable
fun ConnectedDevicesScreen(
    activeHostRoom: PartyRoom?,
    devices: List<ConnectedDevice>,
    networkHealth: NetworkHealth,
    onBack: () -> Unit,
    onApproveDevice: (String) -> Unit,
    onRemoveDevice: (String) -> Unit,
    onOpenQrCode: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.party_connected_devices),
            subtitle = if (activeHostRoom != null) "Room ${activeHostRoom.roomCode} • Dynamic Capacity" else "No active Host session",
            onBack = onBack,
            trailing = {
                if (activeHostRoom != null) {
                    IconButton(onClick = onOpenQrCode, modifier = Modifier.testTag("devices_open_qr_button")) {
                        Icon(Icons.Rounded.QrCode2, contentDescription = "Show Party QR")
                    }
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Dynamic Network Capacity & Health Card (No artificial fixed limit)
            item {
                val loadColor = when (networkHealth.loadLevel) {
                    NetworkLoadLevel.OPTIMAL -> SyncSuccess
                    NetworkLoadLevel.MODERATE -> MaterialTheme.colorScheme.secondary
                    NetworkLoadLevel.HIGH -> SyncWarning
                    NetworkLoadLevel.OVERLOADED -> SyncError
                }
                StudioCard(
                    borderColor = loadColor.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Dynamic Host Capacity", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            StatusPill(text = networkHealth.loadLevel.label, dotColor = loadColor)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MetricMini("Active Phones", "${networkHealth.activeClientCount}")
                            MetricMini("LAN Throughput", "${networkHealth.estimatedBandwidthKbps} kbps")
                            MetricMini("App Heap", "${networkHealth.heapUsedMb}/${networkHealth.heapMaxMb} MB")
                        }
                        val heapFraction = (networkHealth.heapUsedMb.toFloat() / networkHealth.heapMaxMb.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { heapFraction },
                            modifier = Modifier.fillMaxWidth(),
                            color = loadColor
                        )
                        if (!networkHealth.capacityWarning.isNullOrBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = loadColor, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = networkHealth.capacityWarning,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = loadColor
                                )
                            }
                        } else {
                            Text(
                                text = "SyncParty scales dynamically with your phone's Hotspot hardware and Wi-Fi bandwidth without artificial app-level caps.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (devices.isEmpty()) {
                item {
                    StudioCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhoneAndroid,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(38.dp)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "No listeners connected yet",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Share your Party QR code or 6-digit Room Code with friends connected to your Hotspot or Wi-Fi.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (activeHostRoom != null) {
                                Spacer(modifier = Modifier.height(14.dp))
                                Button(onClick = onOpenQrCode, shape = RoundedCornerShape(12.dp)) {
                                    Text("Show Invite QR")
                                }
                            }
                        }
                    }
                }
            } else {
                items(devices, key = { it.deviceId }) { device ->
                    StudioCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("connected_device_${device.deviceId}")
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.PhoneAndroid,
                                    contentDescription = null,
                                    tint = if (device.approvalStatus == DeviceApprovalStatus.APPROVED) SyncSuccess else SyncWarning
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(device.deviceName, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = "${device.ipAddress} • RTT ${device.rttMs}ms • Buffer ${device.bufferPercent}% • Drift ${device.driftMs}ms",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (device.approvalStatus == DeviceApprovalStatus.APPROVED) {
                                    IconButton(
                                        onClick = { onRemoveDevice(device.deviceId) },
                                        modifier = Modifier.testTag("remove_device_${device.deviceId}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove ${device.deviceName}",
                                            tint = SyncError
                                        )
                                    }
                                }
                            }

                            if (device.approvalStatus == DeviceApprovalStatus.PENDING) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(
                                        onClick = { onApproveDevice(device.deviceId) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("approve_device_${device.deviceId}"),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Approve")
                                    }
                                    OutlinedButton(
                                        onClick = { onRemoveDevice(device.deviceId) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("reject_device_${device.deviceId}"),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text("Reject", color = SyncError)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricMini(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}
