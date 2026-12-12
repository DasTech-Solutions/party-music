package com.example.ui.party

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.WifiDirectPeer
import com.example.core.model.WifiDirectPeerStatus
import com.example.core.model.WifiDirectState
import com.example.network.p2p.WifiDirectP2pManager
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.text.style.TextOverflow
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.theme.LocalSyncPartyDimens
import com.example.ui.theme.SyncError
import com.example.ui.theme.SyncSuccess
import com.example.ui.theme.SyncWarning

@Composable
fun WifiDirectPeerDiscoveryCard(
    wifiDirectState: WifiDirectState,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectPeer: (WifiDirectPeer) -> Unit,
    onDisconnectP2p: () -> Unit,
    onUseGroupOwnerIp: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val requiredPerm = WifiDirectP2pManager.requiredPermissionName()
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartScan()
    }

    val dimens = LocalSyncPartyDimens.current

    StudioCard(
        borderColor = when {
            wifiDirectState.isGroupFormed -> SyncSuccess.copy(alpha = 0.65f)
            wifiDirectState.isDiscovering -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
            else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        },
        modifier = modifier
            .fillMaxWidth()
            .testTag("wifi_direct_discovery_card")
    ) {
        Column(
            modifier = Modifier.padding(dimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Radar,
                    contentDescription = null,
                    tint = if (wifiDirectState.isGroupFormed) SyncSuccess else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(dimens.iconSize + 2.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.party_wifi_direct_title),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.party_wifi_direct_sub),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                StatusPill(
                    text = when {
                        wifiDirectState.isGroupFormed -> "P2P LINKED"
                        wifiDirectState.isDiscovering -> "P2P SCAN"
                        else -> "NO ROUTER"
                    },
                    dotColor = when {
                        wifiDirectState.isGroupFormed -> SyncSuccess
                        wifiDirectState.isDiscovering -> MaterialTheme.colorScheme.secondary
                        else -> SyncWarning
                    }
                )
            }

            Text(
                text = wifiDirectState.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Active P2P Group Link Banner (Guest side)
            if (wifiDirectState.isGroupFormed && wifiDirectState.groupOwnerIp.isNotBlank()) {
                StudioCard(
                    containerColor = MaterialTheme.colorScheme.background,
                    borderColor = SyncSuccess.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Direct Link Active",
                                style = MaterialTheme.typography.labelLarge,
                                color = SyncSuccess
                            )
                            Text(
                                text = "Host IP: ${wifiDirectState.groupOwnerIp}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (!wifiDirectState.isGroupOwner) {
                            OutlinedButton(
                                onClick = { onUseGroupOwnerIp(wifiDirectState.groupOwnerIp) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("p2p_use_host_ip_button")
                            ) {
                                Text("Use IP")
                            }
                        }
                    }
                }
            }

            // Scan / Disconnect Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (wifiDirectState.isDiscovering) {
                    OutlinedButton(
                        onClick = onStopScan,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("p2p_stop_scan_button")
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.party_wifi_direct_stop_scan))
                    }
                } else {
                    Button(
                        onClick = {
                            if (WifiDirectP2pManager.hasRequiredP2pPermission(context)) {
                                onStartScan()
                            } else {
                                permissionLauncher.launch(requiredPerm)
                            }
                        },
                        enabled = wifiDirectState.isSupported,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("p2p_start_scan_button")
                    ) {
                        Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.party_wifi_direct_scan))
                    }
                }

                if (wifiDirectState.isGroupFormed) {
                    OutlinedButton(
                        onClick = onDisconnectP2p,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SyncError),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("p2p_disconnect_button")
                    ) {
                        Icon(Icons.Rounded.LinkOff, contentDescription = "Disconnect Wi-Fi Direct", modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Discovered Nearby Peers List
            if (wifiDirectState.peers.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    wifiDirectState.peers.forEach { peer ->
                        WifiDirectPeerRow(
                            peer = peer,
                            onConnect = {
                                if (WifiDirectP2pManager.hasRequiredP2pPermission(context)) {
                                    onConnectPeer(peer)
                                } else {
                                    permissionLauncher.launch(requiredPerm)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WifiDirectPeerRow(
    peer: WifiDirectPeer,
    onConnect: () -> Unit
) {
    StudioCard(
        onClick = onConnect,
        containerColor = MaterialTheme.colorScheme.background,
        borderColor = if (peer.isSyncPartyHost) {
            SyncSuccess.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("p2p_peer_${peer.deviceAddress}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (peer.isSyncPartyHost) Icons.Rounded.Wifi else Icons.Rounded.Smartphone,
                contentDescription = null,
                tint = when {
                    peer.status == WifiDirectPeerStatus.CONNECTED || peer.isSyncPartyHost -> SyncSuccess
                    else -> MaterialTheme.colorScheme.secondary
                },
                modifier = Modifier.size(26.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = peer.partyRoomName ?: peer.deviceName,
                    style = MaterialTheme.typography.titleSmall
                )
                val subtitle = buildString {
                    if (peer.isSyncPartyHost) {
                        append("SyncParty Code ${peer.partyRoomCode}")
                        if (!peer.partyHostName.isNullOrBlank()) append(" • ${peer.partyHostName}")
                    } else {
                        append(peer.status.label)
                        if (peer.isGroupOwner) append(" • Group Owner")
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (peer.isSyncPartyHost) SyncSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = onConnect,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("p2p_connect_${peer.deviceAddress}")
            ) {
                Text(
                    text = when {
                        peer.status == WifiDirectPeerStatus.CONNECTED -> "Linked"
                        peer.isSyncPartyHost -> "Join"
                        else -> "Connect"
                    }
                )
            }
        }
    }
}

@Composable
fun WifiDirectHostGroupCard(
    wifiDirectState: WifiDirectState,
    onStartHostGroup: () -> Unit,
    onStopHostGroup: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val requiredPerm = WifiDirectP2pManager.requiredPermissionName()
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartHostGroup()
    }

    val dimens = LocalSyncPartyDimens.current

    StudioCard(
        borderColor = if (wifiDirectState.isGroupFormed && wifiDirectState.isGroupOwner) {
            SyncSuccess.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        },
        modifier = modifier
            .fillMaxWidth()
            .testTag("wifi_direct_host_card")
    ) {
        Column(
            modifier = Modifier.padding(dimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Devices,
                    contentDescription = null,
                    tint = if (wifiDirectState.isGroupFormed && wifiDirectState.isGroupOwner) {
                        SyncSuccess
                    } else {
                        MaterialTheme.colorScheme.secondary
                    },
                    modifier = Modifier.size(dimens.iconSize + 2.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Wi-Fi Direct Host (No Router)",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Let nearby phones discover and join this phone directly over P2P.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                StatusPill(
                    text = if (wifiDirectState.isGroupFormed && wifiDirectState.isGroupOwner) "P2P LIVE" else "DIRECT P2P",
                    dotColor = if (wifiDirectState.isGroupFormed && wifiDirectState.isGroupOwner) SyncSuccess else MaterialTheme.colorScheme.secondary
                )
            }

            if (wifiDirectState.isGroupFormed && wifiDirectState.isGroupOwner) {
                StudioCard(
                    containerColor = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Group Owner IP: ${wifiDirectState.groupOwnerIp.ifBlank { "192.168.49.1" }}",
                            style = MaterialTheme.typography.labelLarge,
                            color = SyncSuccess
                        )
                        if (wifiDirectState.groupNetworkName.isNotBlank()) {
                            Text(
                                text = "Direct SSID: ${wifiDirectState.groupNetworkName}",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        if (wifiDirectState.groupPassphrase.isNotBlank()) {
                            Text(
                                text = "Passphrase: ${wifiDirectState.groupPassphrase}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onStopHostGroup,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = SyncError),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("stop_p2p_group_button")
                ) {
                    Text(stringResource(R.string.party_wifi_direct_stop_group))
                }
            } else {
                OutlinedButton(
                    onClick = {
                        if (WifiDirectP2pManager.hasRequiredP2pPermission(context)) {
                            onStartHostGroup()
                        } else {
                            permissionLauncher.launch(requiredPerm)
                        }
                    },
                    enabled = wifiDirectState.isSupported,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("start_p2p_group_button")
                ) {
                    Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.party_wifi_direct_start_group))
                }
            }
        }
    }
}
