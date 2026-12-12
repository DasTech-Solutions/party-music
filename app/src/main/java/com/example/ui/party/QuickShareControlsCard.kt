package com.example.ui.party

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.network.hotspot.HotspotManager
import com.example.network.hotspot.HotspotState
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.theme.LocalSyncPartyDimens
import com.example.ui.theme.SyncError
import com.example.ui.theme.SyncSuccess

/**
 * QuickShare-Style Wi-Fi, Bluetooth & 1-Click Hotspot control strip:
 * - In-App Wi-Fi Control Panel (Settings.Panel.ACTION_WIFI on Android 10+, direct toggle on Android 9)
 * - In-App Bluetooth Enable dialog (BluetoothAdapter.ACTION_REQUEST_ENABLE)
 * - 1-Click Hotspot / Tethering launcher for Hosts
 */
@Composable
fun QuickShareRadioControlsCard(
    hotspotState: HotspotState,
    hotspotManager: HotspotManager,
    showHotspotTrigger: Boolean,
    onRefreshNetwork: () -> Unit,
    onStartLocalHotspot: () -> Unit = {},
    onStopLocalHotspot: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    val wifiPanelLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshNetwork()
    }

    val btEnableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshNetwork()
    }

    val btPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runCatching { btEnableLauncher.launch(hotspotManager.createBluetoothEnableIntent()) }
        }
    }

    val hotspotPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.NEARBY_WIFI_DEVICES
    } else {
        Manifest.permission.ACCESS_FINE_LOCATION
    }
    val hotspotPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartLocalHotspot()
    }

    val dimens = LocalSyncPartyDimens.current
    StudioCard(
        borderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f),
        modifier = modifier
            .fillMaxWidth()
            .testTag("quickshare_radio_controls_card")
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
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(dimens.iconSize)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.quickshare_controls_title),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Toggle radios in-app without leaving SyncParty",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                StatusPill(
                    text = if (hotspotState.isWifiEnabled || hotspotState.isLocalOnlyHotspotActive) "READY" else "ENABLE",
                    dotColor = if (hotspotState.isWifiEnabled || hotspotState.isLocalOnlyHotspotActive) SyncSuccess else MaterialTheme.colorScheme.secondary
                )
            }

            // Row 1: In-App Wi-Fi Panel + In-App Bluetooth Request
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
            ) {
                FilledTonalButton(
                    onClick = {
                        val panelIntent = hotspotManager.toggleOrCreateWifiPanelIntent()
                        if (panelIntent != null) {
                            runCatching { wifiPanelLauncher.launch(panelIntent) }
                                .onFailure {
                                    runCatching { context.startActivity(hotspotManager.createOpenWifiSettingsIntent()) }
                                }
                        } else {
                            onRefreshNetwork()
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("quickshare_wifi_panel_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = if (hotspotState.isWifiEnabled) SyncSuccess else MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (hotspotState.isWifiEnabled) "Wi-Fi ON" else stringResource(R.string.quickshare_wifi_panel),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = {
                        if (hotspotManager.requiresBluetoothConnectPermission() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            btPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                        } else {
                            runCatching { btEnableLauncher.launch(hotspotManager.createBluetoothEnableIntent()) }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("quickshare_bluetooth_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bluetooth,
                        contentDescription = null,
                        tint = if (hotspotState.isBluetoothEnabled) SyncSuccess else MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (hotspotState.isBluetoothEnabled) "BT ON" else stringResource(R.string.quickshare_bluetooth),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Row 2: 1-Click Hotspot Launcher & Direct Tethering Trigger (Host screen)
            if (showHotspotTrigger) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!hotspotState.isLocalOnlyHotspotActive) {
                        Button(
                            onClick = {
                                val granted = ContextCompat.checkSelfPermission(context, hotspotPerm) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    onStartLocalHotspot()
                                } else {
                                    hotspotPermLauncher.launch(hotspotPerm)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.25f)
                                .heightIn(min = 48.dp)
                                .testTag("quickshare_one_click_hotspot_button")
                        ) {
                            Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.quickshare_hotspot_trigger),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = onStopLocalHotspot,
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = SyncError),
                            modifier = Modifier
                                .weight(1.25f)
                                .heightIn(min = 48.dp)
                                .testTag("quickshare_stop_hotspot_button")
                        ) {
                            Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Stop Hotspot", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            runCatching { context.startActivity(hotspotManager.createOpenHotspotSettingsIntent()) }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("quickshare_tether_settings_button")
                    ) {
                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.quickshare_tether_settings),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
