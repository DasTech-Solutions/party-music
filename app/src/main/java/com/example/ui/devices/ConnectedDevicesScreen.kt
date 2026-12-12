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
import androidx.compose.ui.text.style.TextOverflow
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
import com.example.ui.theme.LocalSyncPartyDimens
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
    val dimens = LocalSyncPartyDimens.current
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
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(dimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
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
                        modifier = Modifier.padding(dimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Dynamic Host Capacity",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            StatusPill(text = networkHealth.loadLevel.label, dotColor = loadColor)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                        ) {
                            MetricMini("Active Phones", "${networkHealth.activeClientCount}", Modifier.weight(1f))
                            MetricMini("LAN Rate", "${networkHealth.estimatedBandwidthKbps} kbps", Modifier.weight(1f))
                            MetricMini("App Heap", "${networkHealth.heapUsedMb}/${networkHealth.heapMaxMb} MB", Modifier.weight(1f))
                        }
                        val heapFraction = (networkHealth.heapUsedMb.toFloat() / networkHealth.heapMaxMb.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { heapFraction },
                            modifier = Modifier.fillMaxWidth(),
                            color = loadColor
                        )
                        if (!networkHealth.capacityWarning.isNullOrBlank()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = loadColor, modifier = Modifier.size(dimens.iconSize))
                                Spacer(modifier = Modifier.width(6.dp))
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
                                .padding(dimens.cardPadding + 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhoneAndroid,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(34.dp)
                            )
                            Spacer(modifier = Modifier.height(dimens.itemSpacing))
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
                                Spacer(modifier = Modifier.height(dimens.sectionSpacing))
                                Button(
                                    onClick = onOpenQrCode,
                                    shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                    modifier = Modifier.height(dimens.buttonHeight)
                                ) {
                                    Text("Show Invite QR", maxLines = 1, softWrap = false)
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
                        Column(modifier = Modifier.padding(dimens.cardPadding)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.PhoneAndroid,
                                    contentDescription = null,
                                    tint = if (device.approvalStatus == DeviceApprovalStatus.APPROVED) SyncSuccess else SyncWarning,
                                    modifier = Modifier.size(dimens.iconSize + 2.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(device.deviceName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        text = "${device.ipAddress} • RTT ${device.rttMs}ms • Buf ${device.bufferPercent}% • Drift ${device.driftMs}ms",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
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
                                Spacer(modifier = Modifier.height(dimens.itemSpacing))
                                Row(horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)) {
                                    Button(
                                        onClick = { onApproveDevice(device.deviceId) },
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(dimens.buttonHeight)
                                            .testTag("approve_device_${device.deviceId}"),
                                        shape = RoundedCornerShape(dimens.buttonCornerRadius)
                                    ) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text("Approve", maxLines = 1, softWrap = false)
                                    }
                                    OutlinedButton(
                                        onClick = { onRemoveDevice(device.deviceId) },
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(dimens.buttonHeight)
                                            .testTag("reject_device_${device.deviceId}"),
                                        shape = RoundedCornerShape(dimens.buttonCornerRadius)
                                    ) {
                                        Text("Reject", color = SyncError, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(dimens.bottomListSpacer)) }
        }
    }
}

@Composable
private fun MetricMini(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
