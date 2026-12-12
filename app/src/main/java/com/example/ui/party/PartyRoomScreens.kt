package com.example.ui.party

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.core.common.QrCodeUtils
import com.example.core.model.DiscoveredParty
import com.example.core.model.PartyRoom
import com.example.core.model.WifiDirectPeer
import com.example.core.model.WifiDirectState
import com.example.network.client.GuestConnectionState
import com.example.network.hotspot.HotspotManager
import com.example.network.hotspot.HotspotState
import com.example.network.hotspot.WifiQuickConnectState
import com.example.network.protocol.PartyProtocol
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.SyncTopBar
import com.example.ui.theme.LocalSyncPartyDimens
import com.example.ui.theme.SyncError
import com.example.ui.theme.SyncSuccess
import com.example.ui.theme.SyncWarning
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.delay
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private fun requiredHostPartyPermissions(): Array<String> {
    val perms = mutableListOf<String>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        perms += Manifest.permission.NEARBY_WIFI_DEVICES
        perms += Manifest.permission.POST_NOTIFICATIONS
    } else {
        perms += Manifest.permission.ACCESS_FINE_LOCATION
        perms += Manifest.permission.ACCESS_COARSE_LOCATION
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        perms += Manifest.permission.BLUETOOTH_CONNECT
    }
    return perms.toTypedArray()
}

private fun coreHotspotPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.NEARBY_WIFI_DEVICES
    } else {
        Manifest.permission.ACCESS_FINE_LOCATION
    }

@Composable
fun CreatePartyScreen(
    defaultHostName: String,
    hotspotState: HotspotState,
    hotspotManager: HotspotManager,
    wifiDirectState: WifiDirectState,
    activeHostRoom: PartyRoom?,
    onBack: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onOpenHotspotSetup: () -> Unit,
    onStartLocalHotspot: () -> Unit,
    onStopLocalHotspot: () -> Unit,
    onStartWifiDirectGroup: () -> Unit,
    onStopWifiDirectGroup: () -> Unit,
    onLaunchParty: (roomName: String, requireApproval: Boolean, roomCode: String, hotspotSsid: String, hotspotPassword: String) -> Boolean,
    onCloseParty: () -> Unit,
    onOpenQrCode: () -> Unit,
    onOpenHostPlayer: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hostPermissions = remember { requiredHostPartyPermissions() }
    val hotspotPerm = remember { coreHotspotPermission() }

    fun hasCoreHotspotPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, hotspotPerm) == PackageManager.PERMISSION_GRANTED

    fun queryMissingPermissions(): List<String> = hostPermissions.filter { perm ->
        ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
    }

    var corePermissionGranted by remember { mutableStateOf(hasCoreHotspotPermission()) }
    var askedUpfrontOnce by remember { mutableStateOf(false) }
    var pendingLaunchAfterPermission by remember { mutableStateOf(false) }
    var showAdvancedOptions by remember { mutableStateOf(false) }

    var roomName by remember(defaultHostName) { mutableStateOf("$defaultHostName's Party") }
    var roomCode by remember { mutableStateOf(PartyProtocol.generateRoomCode()) }
    var requireApproval by remember { mutableStateOf(false) }
    var customHotspotSsid by remember { mutableStateOf(hotspotState.ssid) }
    var customHotspotPassword by remember { mutableStateOf(hotspotState.passphrase) }

    fun launchRoomAndShowQr() {
        val ok = onLaunchParty(
            roomName,
            requireApproval,
            roomCode,
            customHotspotSsid,
            customHotspotPassword
        )
        if (ok) onOpenQrCode()
    }

    var autoLocationPromptedOnce by remember { mutableStateOf(false) }

    val locationSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshNetwork()
        if (hasCoreHotspotPermission()) {
            onStartLocalHotspot()
        }
        if (pendingLaunchAfterPermission) {
            pendingLaunchAfterPermission = false
            launchRoomAndShowQr()
        }
    }

    /**
     * Starts Local-Only Hotspot directly (NO Wi-Fi toggle required on Host!).
     * Only pops up Location settings on Android 12 or lower if GPS toggle is OFF.
     */
    fun triggerAutoHotspotIfPermitted(allowLocationPopup: Boolean = true) {
        hotspotManager.refreshNetworkInterface()
        if (!hasCoreHotspotPermission()) return

        if (hotspotManager.needsLegacyLocationEnabled()) {
            if (allowLocationPopup && !autoLocationPromptedOnce) {
                autoLocationPromptedOnce = true
                runCatching { locationSettingsLauncher.launch(hotspotManager.createLocationSettingsIntent()) }
            }
            return
        }

        if (!hotspotState.isLocalOnlyHotspotActive &&
            !hotspotState.isStarting &&
            !(wifiDirectState.isGroupFormed && wifiDirectState.isGroupOwner)
        ) {
            onStartLocalHotspot()
        }
    }

    val multiPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val coreGranted = hasCoreHotspotPermission()
        corePermissionGranted = coreGranted
        onRefreshNetwork()
        if (coreGranted) {
            triggerAutoHotspotIfPermitted(allowLocationPopup = true)
            if (pendingLaunchAfterPermission && !hotspotManager.needsLegacyLocationEnabled()) {
                pendingLaunchAfterPermission = false
                launchRoomAndShowQr()
            }
        } else {
            pendingLaunchAfterPermission = false
        }
    }

    // Automatically refresh Hotspot / IP whenever returning from Phone Hotspot or Location Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                corePermissionGranted = hasCoreHotspotPermission()
                onRefreshNetwork()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(hotspotState.ssid, hotspotState.passphrase, wifiDirectState.groupNetworkName, wifiDirectState.groupPassphrase) {
        val detectedSsid = hotspotState.ssid.ifBlank { wifiDirectState.groupNetworkName }
        val detectedPass = hotspotState.passphrase.ifBlank { wifiDirectState.groupPassphrase }
        if (detectedSsid.isNotBlank()) customHotspotSsid = detectedSsid
        if (detectedPass.isNotBlank()) customHotspotPassword = detectedPass
    }

    // Popup-only upfront flow: prompt permissions automatically, and immediately start Hotspot whenever core permission is granted
    LaunchedEffect(Unit) {
        onRefreshNetwork()
        val missing = queryMissingPermissions()
        val coreGrantedNow = hasCoreHotspotPermission()
        corePermissionGranted = coreGrantedNow
        if (coreGrantedNow) {
            triggerAutoHotspotIfPermitted(allowLocationPopup = true)
        }
        if (missing.isNotEmpty() && !askedUpfrontOnce) {
            askedUpfrontOnce = true
            multiPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    val dimens = LocalSyncPartyDimens.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.party_create_title),
            subtitle = "1-tap party room & QuickShare QR",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(dimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
        ) {
            // Compact Live Hotspot Status Strip (honest active / starting / failed recovery)
            item {
                val hotspotReady = hotspotState.isLocalOnlyHotspotActive ||
                    (wifiDirectState.isGroupFormed && wifiDirectState.isGroupOwner) ||
                    hotspotState.localNetwork.isHotspotInterface
                val hotspotFailed = !hotspotReady && !hotspotState.isStarting && !hotspotState.lastErrorMessage.isNullOrBlank()
                val statusColor = when {
                    hotspotReady -> SyncSuccess
                    !corePermissionGranted || hotspotFailed -> SyncWarning
                    else -> MaterialTheme.colorScheme.secondary
                }
                val activeRadioLabel = when {
                    hotspotState.isLocalOnlyHotspotActive ->
                        "Local Hotspot ON (${hotspotState.ssid})"
                    wifiDirectState.isGroupFormed && wifiDirectState.isGroupOwner ->
                        "Wi-Fi Direct Hotspot ON (${wifiDirectState.groupNetworkName.ifBlank { wifiDirectState.groupOwnerIp }})"
                    hotspotState.localNetwork.isHotspotInterface ->
                        "Phone Hotspot ON (${hotspotState.localNetwork.ipAddress})"
                    !corePermissionGranted ->
                        "Nearby Wi-Fi / Location permission needed"
                    hotspotState.isStarting ->
                        "Starting Local Hotspot automatically…"
                    hotspotFailed ->
                        "Auto Hotspot blocked on this phone"
                    else ->
                        "Ready to start Hotspot"
                }
                val statusSubtitle = when {
                    hotspotState.isLocalOnlyHotspotActive -> {
                        val passText = hotspotState.passphrase.takeIf { it.isNotBlank() }?.let { "Pass: $it • " }.orEmpty()
                        "${passText}App-only Hotspot active (phone's quick-tile stays off)."
                    }
                    wifiDirectState.isGroupFormed && wifiDirectState.isGroupOwner -> {
                        val passText = wifiDirectState.groupPassphrase.takeIf { it.isNotBlank() }?.let { "Pass: $it • " }.orEmpty()
                        "${passText}Friends scan QR to join in 1 tap."
                    }
                    hotspotState.localNetwork.isHotspotInterface ->
                        "Phone Personal Hotspot detected — tap Launch Party Room."
                    !corePermissionGranted ->
                        "Tap Launch Party Room to allow the popup permission."
                    hotspotState.isStarting ->
                        "Creating local Hotspot & QuickShare QR…"
                    hotspotFailed ->
                        hotspotState.lastErrorMessage.orEmpty()
                    else ->
                        "Tap Launch Party Room — Hotspot & QuickShare QR start automatically."
                }
                StudioCard(
                    borderColor = statusColor.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_party_status_strip")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (hotspotState.isStarting && !hotspotReady) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = statusColor
                                )
                            } else {
                                Icon(
                                    imageVector = if (hotspotReady) Icons.Rounded.CheckCircle else Icons.Rounded.Security,
                                    contentDescription = null,
                                    tint = statusColor,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeRadioLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = statusColor
                                )
                                Text(
                                    text = statusSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (hotspotFailed) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        runCatching { context.startActivity(hotspotManager.createOpenHotspotSettingsIntent()) }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("create_party_open_phone_hotspot_btn"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Phone Hotspot", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (!hotspotManager.isLocationServiceEnabled()) {
                                    OutlinedButton(
                                        onClick = {
                                            runCatching { locationSettingsLauncher.launch(hotspotManager.createLocationSettingsIntent()) }
                                        },
                                        modifier = Modifier.weight(1f),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("Location", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = { onStartLocalHotspot() },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("create_party_retry_hotspot_btn"),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Retry", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Simple 1-Step Party Setup Card
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(dimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
                    ) {
                        OutlinedTextField(
                            value = roomName,
                            onValueChange = { roomName = it.take(36) },
                            label = { Text(stringResource(R.string.party_room_name)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("create_party_name_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = "Room Code",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = roomCode.chunked(3).joinToString(" "),
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            IconButton(
                                onClick = { roomCode = PartyProtocol.generateRoomCode() },
                                modifier = Modifier.testTag("regenerate_room_code_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Regenerate room code")
                            }
                        }

                        if (activeHostRoom == null) {
                            Button(
                                onClick = {
                                    val coreGrantedNow = hasCoreHotspotPermission()
                                    corePermissionGranted = coreGrantedNow
                                    if (!coreGrantedNow) {
                                        pendingLaunchAfterPermission = true
                                        multiPermissionLauncher.launch(arrayOf(hotspotPerm))
                                    } else if (hotspotManager.needsLegacyLocationEnabled()) {
                                        pendingLaunchAfterPermission = true
                                        runCatching {
                                            locationSettingsLauncher.launch(hotspotManager.createLocationSettingsIntent())
                                        }
                                    } else {
                                        launchRoomAndShowQr()
                                    }
                                },
                                enabled = PartyProtocol.isValidRoomCode(roomCode),
                                contentPadding = PaddingValues(horizontal = 10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(dimens.buttonHeight)
                                    .testTag("launch_party_server_button"),
                                shape = RoundedCornerShape(dimens.buttonCornerRadius)
                            ) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(dimens.iconSize + 2.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.party_start_server),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)) {
                                Button(
                                    onClick = onOpenHostPlayer,
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(dimens.buttonHeight)
                                        .testTag("open_host_player_after_create"),
                                    shape = RoundedCornerShape(dimens.buttonCornerRadius)
                                ) {
                                    Text("Open Host Music Console", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                                ) {
                                    OutlinedButton(
                                        onClick = onOpenQrCode,
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(dimens.buttonHeight),
                                        shape = RoundedCornerShape(dimens.buttonCornerRadius)
                                    ) {
                                        Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text("Show QR", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                    OutlinedButton(
                                        onClick = onCloseParty,
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(dimens.buttonHeight)
                                            .testTag("close_party_room_button"),
                                        shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SyncError)
                                    ) {
                                        Text(stringResource(R.string.party_close_room), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Collapsible Advanced Options (hidden by default so screen stays clean & beginner-friendly)
            item {
                StudioCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_party_advanced_toggle")
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAdvancedOptions = !showAdvancedOptions }
                                .padding(horizontal = dimens.cardPadding, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(dimens.iconSize)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Advanced Options",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Hotspot SSID/Pass, Wi-Fi Panel, Wi-Fi Direct, Approval",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = if (showAdvancedOptions) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (showAdvancedOptions) "Collapse advanced options" else "Expand advanced options"
                            )
                        }

                        AnimatedVisibility(visible = showAdvancedOptions) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = dimens.cardPadding, end = dimens.cardPadding, bottom = dimens.cardPadding),
                                verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
                            ) {
                                OutlinedTextField(
                                    value = roomCode,
                                    onValueChange = { input ->
                                        roomCode = input.filter { it.isDigit() }.take(6)
                                    },
                                    label = { Text("Custom 6-Digit Room Code") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("create_party_code_input")
                                )

                                OutlinedTextField(
                                    value = customHotspotSsid,
                                    onValueChange = { customHotspotSsid = it.take(32) },
                                    label = { Text("Custom Hotspot Name / SSID (Optional)") },
                                    placeholder = { Text("Auto-filled by 1-Click Hotspot") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("create_party_hotspot_ssid_input")
                                )

                                OutlinedTextField(
                                    value = customHotspotPassword,
                                    onValueChange = { customHotspotPassword = it.take(63) },
                                    label = { Text("Custom Hotspot Password (Optional)") },
                                    placeholder = { Text("Auto-filled by 1-Click Hotspot") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("create_party_hotspot_pass_input")
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.party_require_approval),
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = "Approve each guest manually before streaming.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = requireApproval,
                                        onCheckedChange = { requireApproval = it },
                                        modifier = Modifier.testTag("require_approval_switch")
                                    )
                                }

                                // QuickShare Radio Controls
                                QuickShareRadioControlsCard(
                                    hotspotState = hotspotState,
                                    hotspotManager = hotspotManager,
                                    showHotspotTrigger = true,
                                    onRefreshNetwork = onRefreshNetwork,
                                    onStartLocalHotspot = onStartLocalHotspot,
                                    onStopLocalHotspot = onStopLocalHotspot
                                )

                                // Local IP & System Hotspot Setup shortcut
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Router,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "IP: ${hotspotState.localNetwork.ipAddress} (${hotspotState.localNetwork.interfaceName})",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = onRefreshNetwork,
                                        modifier = Modifier.testTag("refresh_network_button")
                                    ) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh local IP")
                                    }
                                }

                                OutlinedButton(
                                    onClick = onOpenHotspotSetup,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("create_party_hotspot_setup_btn")
                                ) {
                                    Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Full Hotspot & Network Setup")
                                }

                                WifiDirectHostGroupCard(
                                    wifiDirectState = wifiDirectState,
                                    onStartHostGroup = onStartWifiDirectGroup,
                                    onStopHostGroup = onStopWifiDirectGroup
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun requiredGuestPartyPermissions(): Array<String> {
    val perms = mutableListOf(Manifest.permission.CAMERA)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        perms += Manifest.permission.NEARBY_WIFI_DEVICES
        perms += Manifest.permission.POST_NOTIFICATIONS
    } else {
        perms += Manifest.permission.ACCESS_FINE_LOCATION
        perms += Manifest.permission.ACCESS_COARSE_LOCATION
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        perms += Manifest.permission.BLUETOOTH_CONNECT
    }
    return perms.toTypedArray()
}

@Composable
fun JoinPartyScreen(
    discoveredParties: List<DiscoveredParty>,
    hotspotState: HotspotState,
    wifiQuickConnectState: WifiQuickConnectState,
    hotspotManager: HotspotManager,
    wifiDirectState: WifiDirectState,
    guestState: GuestConnectionState,
    pendingQrPayload: com.example.core.model.QrJoinPayload? = null,
    autoOpenScanner: Boolean = false,
    onBack: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onStartWifiDirectScan: () -> Unit,
    onStopWifiDirectScan: () -> Unit,
    onConnectWifiDirectPeer: (WifiDirectPeer) -> Unit,
    onDisconnectWifiDirect: () -> Unit,
    onJoinManual: (hostIp: String, roomCode: String) -> Unit,
    onJoinDiscovered: (DiscoveredParty) -> Unit,
    onQrScanned: (String) -> Boolean,
    onRetryPendingQrDirect: (silentIfUnreachable: Boolean) -> Unit = {},
    onRetryPendingQrQuickWifi: () -> Unit = {},
    onCopyFeedback: (String) -> Unit = {},
    onOpenListenerPlayer: () -> Unit,
    onDisconnect: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val dimens = LocalSyncPartyDimens.current
    val guestPermissions = remember { requiredGuestPartyPermissions() }
    val coreWifiPerm = remember { coreHotspotPermission() }

    fun queryMissingPermissions(): List<String> = guestPermissions.filter { perm ->
        ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
    }

    fun hasCoreJoinPermissions(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, coreWifiPerm) == PackageManager.PERMISSION_GRANTED

    var coreJoinGranted by remember { mutableStateOf(hasCoreJoinPermissions()) }
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var askedUpfrontOnce by remember { mutableStateOf(false) }
    var pendingScannerOpen by remember { mutableStateOf(autoOpenScanner) }
    var showMoreOptions by remember { mutableStateOf(false) }

    var hostIp by remember { mutableStateOf("") }
    var roomCode by remember { mutableStateOf("") }
    var showQrScanner by remember { mutableStateOf(false) }

    var showWifiEnableDialog by remember { mutableStateOf(false) }
    var autoJoinWifiPromptedOnce by remember { mutableStateOf(false) }

    fun finishJoinSetupAfterWifi() {
        onRefreshNetwork()
        val wifiOn = hotspotManager.queryWifiEnabled()
        if (wifiOn) {
            showWifiEnableDialog = false
            onStartDiscovery()
            if (pendingQrPayload != null && guestState !is GuestConnectionState.Connected && guestState !is GuestConnectionState.Connecting) {
                onRetryPendingQrDirect(true)
            }
            if (pendingScannerOpen && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                pendingScannerOpen = false
                showQrScanner = true
            }
        }
    }

    val joinWifiSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        finishJoinSetupAfterWifi()
    }

    fun ensureGuestWifiAutoOn(allowPopup: Boolean = true) {
        if (!hotspotManager.queryWifiEnabled()) {
            if (allowPopup && !autoJoinWifiPromptedOnce) {
                autoJoinWifiPromptedOnce = true
                showWifiEnableDialog = true
            }
            return
        }
        finishJoinSetupAfterWifi()
    }

    val multiPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        coreJoinGranted = hasCoreJoinPermissions()
        hasCameraPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        ensureGuestWifiAutoOn(allowPopup = true)
    }

    // Listen to live Wi-Fi state changes & ON_RESUME so turning Wi-Fi ON dismisses the popup immediately
    DisposableEffect(context, lifecycleOwner) {
        val wifiReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == WifiManager.WIFI_STATE_CHANGED_ACTION) {
                    val state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                    if (state == WifiManager.WIFI_STATE_ENABLED) {
                        finishJoinSetupAfterWifi()
                    } else if (state == WifiManager.WIFI_STATE_DISABLED) {
                        onRefreshNetwork()
                    }
                }
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                wifiReceiver,
                IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                coreJoinGranted = hasCoreJoinPermissions()
                hasCameraPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                finishJoinSetupAfterWifi()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            runCatching { context.unregisterReceiver(wifiReceiver) }
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
        }
    }

    LaunchedEffect(wifiDirectState.groupOwnerIp, wifiDirectState.isGroupFormed) {
        if (wifiDirectState.isGroupFormed && !wifiDirectState.isGroupOwner && wifiDirectState.groupOwnerIp.isNotBlank() && hostIp.isBlank()) {
            hostIp = wifiDirectState.groupOwnerIp
        }
    }

    // Ask mandatory Join permissions upfront, then show branded SyncParty Wi-Fi Center Popup if Wi-Fi is OFF
    LaunchedEffect(Unit) {
        onRefreshNetwork()
        val missing = queryMissingPermissions()
        coreJoinGranted = hasCoreJoinPermissions()
        hasCameraPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (missing.isNotEmpty() && !askedUpfrontOnce) {
            askedUpfrontOnce = true
            multiPermissionLauncher.launch(missing.toTypedArray())
        } else {
            ensureGuestWifiAutoOn(allowPopup = true)
        }
    }

    DisposableEffect(Unit) {
        onStartDiscovery()
        onDispose { onStopDiscovery() }
    }

    LaunchedEffect(guestState) {
        if (guestState is GuestConnectionState.Connected) {
            onOpenListenerPlayer()
        }
    }

    if (showWifiEnableDialog && !hotspotState.isWifiEnabled) {
        SyncPartyEnableWifiDialog(
            onEnableWifi = {
                showWifiEnableDialog = false
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    // Android 9 or lower: enable Wi-Fi directly in-app without leaving SyncParty
                    val fallback = hotspotManager.ensureWifiEnabledOrPanelIntent()
                    if (fallback != null) {
                        runCatching { joinWifiSettingsLauncher.launch(hotspotManager.createOpenWifiSettingsIntent()) }
                    } else {
                        finishJoinSetupAfterWifi()
                    }
                } else {
                    // Android 10+: open Phone's full Wi-Fi Settings cleanly (no bottom sheet)
                    runCatching {
                        joinWifiSettingsLauncher.launch(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
                    }
                }
            },
            onDismiss = {
                showWifiEnableDialog = false
                pendingScannerOpen = false
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.party_join_title),
            subtitle = "Quick Scan Host QR for 1-tap connect",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(dimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
        ) {
            // Compact Readiness Strip (tapping when Wi-Fi is OFF reopens SyncParty's branded Center Popup)
            item {
                val joinReady = coreJoinGranted && hotspotState.isWifiEnabled
                val statusColor = when {
                    joinReady -> SyncSuccess
                    else -> MaterialTheme.colorScheme.secondary
                }
                val statusTitle = when {
                    !coreJoinGranted -> "Allow permissions on the popup to scan & join"
                    !hotspotState.isWifiEnabled -> "Wi-Fi is OFF — Tap here to Enable Wi-Fi"
                    else -> "Ready — Auto-switches to Host Hotspot on QR scan"
                }
                StudioCard(
                    onClick = if (!hotspotState.isWifiEnabled) {
                        { showWifiEnableDialog = true }
                    } else {
                        null
                    },
                    borderColor = statusColor.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("join_party_status_strip")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (joinReady) Icons.Rounded.CheckCircle else Icons.Rounded.Wifi,
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = statusTitle,
                                style = MaterialTheme.typography.titleSmall,
                                color = statusColor
                            )
                            Text(
                                text = "Even if connected to another Wi-Fi, scanning Host QR switches automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Live Connection Status Banner
            if (guestState !is GuestConnectionState.Disconnected) {
                item {
                    val (label, color) = when (guestState) {
                        is GuestConnectionState.Connecting -> "Connecting to ${guestState.hostIp}…" to MaterialTheme.colorScheme.secondary
                        is GuestConnectionState.WaitingApproval -> "Waiting for ${guestState.hostName} to approve your device…" to SyncWarning
                        is GuestConnectionState.Connected -> "Connected to ${guestState.roomName}" to SyncSuccess
                        is GuestConnectionState.Error -> guestState.message to SyncError
                        GuestConnectionState.Disconnected -> "" to SyncSuccess
                    }
                    StudioCard(
                        borderColor = color.copy(alpha = 0.6f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (guestState is GuestConnectionState.Connecting || guestState is GuestConnectionState.WaitingApproval) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.5.dp,
                                    color = color
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                            }
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = color,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(onClick = onDisconnect, shape = RoundedCornerShape(10.dp)) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            }

            // QuickShare 1-Tap WifiNetworkSpecifier Status & Direct-Wi-Fi Fallback Banner
            if (wifiQuickConnectState !is WifiQuickConnectState.Idle) {
                item {
                    val (title, subtitle, color, showSpinner) = when (wifiQuickConnectState) {
                        is WifiQuickConnectState.ProbingCurrentWifi -> QuadStatus(
                            "Checking Current Wi-Fi…",
                            "Looking for ${wifiQuickConnectState.roomName} on your connected Wi-Fi first…",
                            MaterialTheme.colorScheme.secondary,
                            true
                        )
                        is WifiQuickConnectState.RequestingWifi -> QuadStatus(
                            "Connect to ${wifiQuickConnectState.ssid}",
                            "Tap Connect on the Android popup, or if already connected tap 'Join on Current Wi-Fi' below.",
                            MaterialTheme.colorScheme.primary,
                            true
                        )
                        is WifiQuickConnectState.Connected -> QuadStatus(
                            "Connected to ${wifiQuickConnectState.ssid}",
                            "Entering Party Room automatically…",
                            SyncSuccess,
                            false
                        )
                        is WifiQuickConnectState.Failed -> QuadStatus(
                            "Quick Wi-Fi Could Not Switch",
                            wifiQuickConnectState.message,
                            SyncError,
                            false
                        )
                        WifiQuickConnectState.Idle -> QuadStatus("", "", SyncSuccess, false)
                    }
                    StudioCard(
                        borderColor = color.copy(alpha = 0.65f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_wifi_connect_status_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (showSpinner) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.5.dp,
                                        color = color
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(title, style = MaterialTheme.typography.titleSmall, color = color)
                                    Text(
                                        subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(onClick = onDisconnect, shape = RoundedCornerShape(10.dp)) {
                                    Text("Reset")
                                }
                            }

                            if (pendingQrPayload != null &&
                                (wifiQuickConnectState is WifiQuickConnectState.Failed || wifiQuickConnectState is WifiQuickConnectState.RequestingWifi)
                            ) {
                                if (pendingQrPayload.ssid.isNotBlank()) {
                                    Text(
                                        text = "Host Wi-Fi: ${pendingQrPayload.ssid}" +
                                            if (pendingQrPayload.passphrase.isNotBlank()) "  •  Pass: ${pendingQrPayload.passphrase}" else "",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                                ) {
                                    Button(
                                        onClick = { onRetryPendingQrDirect(false) },
                                        shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(dimens.buttonHeight)
                                            .testTag("join_current_wifi_fallback_btn")
                                    ) {
                                        Text("Join Current Wi-Fi", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            if (pendingQrPayload.passphrase.isNotBlank()) {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                clipboard?.setPrimaryClip(ClipData.newPlainText("Host Wi-Fi Password", pendingQrPayload.passphrase))
                                                onCopyFeedback("Password copied! Connect to ${pendingQrPayload.ssid} & tap Back.")
                                            }
                                            runCatching {
                                                joinWifiSettingsLauncher.launch(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
                                            }
                                        },
                                        shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(dimens.buttonHeight)
                                            .testTag("open_wifi_settings_fallback_btn")
                                    ) {
                                        Text(
                                            text = if (pendingQrPayload.passphrase.isNotBlank()) "Copy Pass & Wi-Fi" else "Wi-Fi Settings",
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (wifiQuickConnectState is WifiQuickConnectState.Failed && pendingQrPayload.ssid.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = onRetryPendingQrQuickWifi,
                                        shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(dimens.buttonHeight)
                                            .testTag("retry_quick_wifi_btn")
                                    ) {
                                        Text("Retry Quick Wi-Fi Popup", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Primary Action: Quick Scan QR Card (1-Tap Auto-Connect)
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(dimens.cardPadding)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCodeScanner,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.party_scan_qr), style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "Scan the Host QR to connect to their Hotspot in 1 tap and enter the Party Room.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        if (showQrScanner && hasCameraPermission) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(dimens.scannerHeight)
                                    .clip(RoundedCornerShape(16.dp))
                            ) {
                                QrCameraPreview(
                                    onCodeDetected = { raw ->
                                        val accepted = onQrScanned(raw)
                                        if (accepted) {
                                            showQrScanner = false
                                        }
                                        accepted
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showQrScanner = false },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Close Scanner")
                            }
                        } else {
                            Button(
                                onClick = {
                                    val coreMissing = listOf(Manifest.permission.CAMERA, coreWifiPerm).filter { perm ->
                                        ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
                                    }
                                    coreJoinGranted = coreMissing.isEmpty()
                                    hasCameraPermission = Manifest.permission.CAMERA !in coreMissing
                                    if (coreMissing.isNotEmpty()) {
                                        pendingScannerOpen = true
                                        multiPermissionLauncher.launch(coreMissing.toTypedArray())
                                    } else if (!hotspotManager.queryWifiEnabled()) {
                                        pendingScannerOpen = true
                                        showWifiEnableDialog = true
                                    } else {
                                        showQrScanner = true
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(dimens.buttonHeight)
                                    .testTag("open_qr_scanner_button"),
                                shape = RoundedCornerShape(16.dp)
                            ) {
                                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Quick Scan QR (1-Tap Connect)",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Show Nearby Auto-Discovered Parties immediately whenever detected on local Wi-Fi
            if (discoveredParties.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.party_discovered_rooms),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        StatusPill(text = "${discoveredParties.size} FOUND", dotColor = SyncSuccess)
                    }
                }

                items(discoveredParties, key = { it.roomCode }) { party ->
                    StudioCard(
                        onClick = { onJoinDiscovered(party) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("discovered_party_${party.roomCode}")
                    ) {
                        Row(
                            modifier = Modifier.padding(dimens.cardPadding),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                                tint = SyncSuccess,
                                modifier = Modifier.size(26.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = party.roomName,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Host: ${party.hostName} • Code ${party.roomCode}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { onJoinDiscovered(party) },
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Join")
                            }
                        }
                    }
                }
            }

            // Collapsible More Join Options (Manual IP/Code, Wi-Fi Direct, Wi-Fi Panel)
            item {
                StudioCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("join_party_more_options_toggle")
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showMoreOptions = !showMoreOptions }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "More Join Options",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    text = "Manual IP & Code, Wi-Fi Direct P2P, Wi-Fi Panel",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (showMoreOptions) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (showMoreOptions) "Collapse join options" else "Expand join options"
                            )
                        }

                        AnimatedVisibility(visible = showMoreOptions) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                // Manual Room Code + Host IP Join
                                Text("Manual Local Connection", style = MaterialTheme.typography.titleSmall)
                                OutlinedTextField(
                                    value = hostIp,
                                    onValueChange = { hostIp = it.trim() },
                                    label = { Text(stringResource(R.string.party_host_ip)) },
                                    placeholder = { Text("e.g. 192.168.43.1") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("join_host_ip_input")
                                )
                                OutlinedTextField(
                                    value = roomCode,
                                    onValueChange = { roomCode = it.filter { ch -> ch.isDigit() }.take(6) },
                                    label = { Text("6-Digit Room Code") },
                                    placeholder = { Text("e.g. 482910") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("join_room_code_input")
                                )
                                Button(
                                    onClick = { onJoinManual(hostIp, roomCode) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(dimens.buttonHeight)
                                        .testTag("join_party_submit_button"),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text("Connect to Host")
                                }

                                // Instant Wi-Fi Direct (P2P) Peer Discovery
                                WifiDirectPeerDiscoveryCard(
                                    wifiDirectState = wifiDirectState,
                                    onStartScan = onStartWifiDirectScan,
                                    onStopScan = onStopWifiDirectScan,
                                    onConnectPeer = onConnectWifiDirectPeer,
                                    onDisconnectP2p = onDisconnectWifiDirect,
                                    onUseGroupOwnerIp = { ip -> hostIp = ip }
                                )

                                // QuickShare In-App Wi-Fi Panel & Bluetooth Request
                                QuickShareRadioControlsCard(
                                    hotspotState = hotspotState,
                                    hotspotManager = hotspotManager,
                                    showHotspotTrigger = false,
                                    onRefreshNetwork = onRefreshNetwork
                                )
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
private fun QrCameraPreview(onCodeDetected: (String) -> Boolean) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val reader = remember {
        MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                    DecodeHintType.TRY_HARDER to true,
                    DecodeHintType.CHARACTER_SET to "UTF-8"
                )
            )
        }
    }
    val acceptedOnce = remember { AtomicBoolean(false) }
    val lastAttemptMs = remember { AtomicLong(0L) }

    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                runCatching {
                    val cameraProvider = providerFuture.get()
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    @Suppress("DEPRECATION")
                    val analysis = ImageAnalysis.Builder()
                        .setTargetResolution(Size(1280, 720))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysis.setAnalyzer(executor) { imageProxy: ImageProxy ->
                        if (!acceptedOnce.get()) {
                            val now = System.currentTimeMillis()
                            if (now - lastAttemptMs.get() >= 220L) {
                                val text = decodeQrFromYuv(imageProxy, reader)
                                if (text != null) {
                                    lastAttemptMs.set(now + 1200L)
                                    ContextCompat.getMainExecutor(ctx).execute {
                                        if (!acceptedOnce.get() && onCodeDetected(text)) {
                                            acceptedOnce.set(true)
                                        }
                                    }
                                } else {
                                    lastAttemptMs.set(now)
                                }
                            }
                        }
                        imageProxy.close()
                    }

                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis
                    )
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        }
    )
}

private fun decodeQrFromYuv(image: ImageProxy, reader: MultiFormatReader): String? {
    return try {
        val plane = image.planes.firstOrNull() ?: return null
        val width = image.width
        val height = image.height
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val buffer = plane.buffer
        buffer.rewind()

        val yData = ByteArray(width * height)
        if (rowStride == width && pixelStride == 1 && buffer.remaining() >= width * height) {
            buffer.get(yData, 0, width * height)
        } else {
            val rowBuf = ByteArray(rowStride)
            for (row in 0 until height) {
                val remaining = buffer.remaining()
                if (remaining <= 0) break
                val toRead = minOf(rowStride, remaining)
                buffer.get(rowBuf, 0, toRead)
                if (pixelStride == 1) {
                    System.arraycopy(rowBuf, 0, yData, row * width, minOf(width, toRead))
                } else {
                    for (col in 0 until width) {
                        val idx = col * pixelStride
                        if (idx < toRead) {
                            yData[row * width + col] = rowBuf[idx]
                        }
                    }
                }
            }
        }

        val source = PlanarYUVLuminanceSource(
            yData,
            width,
            height,
            0,
            0,
            width,
            height,
            false
        )
        runCatching {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        }.getOrElse {
            reader.reset()
            reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source))).text
        }
    } catch (_: Exception) {
        null
    } finally {
        reader.reset()
    }
}

private data class QuadStatus(
    val title: String,
    val subtitle: String,
    val color: Color,
    val showSpinner: Boolean
)

@Composable
fun QrCodeScreen(
    activeHostRoom: PartyRoom?,
    connectedCount: Int,
    onBack: () -> Unit,
    onStartLocalHotspot: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onOpenHotspotSettings: () -> Unit,
    onOpenHostPlayer: () -> Unit,
    onOpenConnectedDevices: () -> Unit,
    onCopySuccess: (String) -> Unit
) {
    val context = LocalContext.current
    val hotspotPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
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

    // Keep refreshing Host IP automatically while it is still 127.0.0.1 so QR updates live once Hotspot/Wi-Fi is up
    LaunchedEffect(activeHostRoom?.hostIp) {
        if (activeHostRoom != null && activeHostRoom.hostIp == "127.0.0.1") {
            while (true) {
                onRefreshNetwork()
                delay(1500L)
            }
        }
    }

    val qrPayload = remember(activeHostRoom) {
        activeHostRoom?.let { QrCodeUtils.encodePayload(it) }
    }
    val qrBitmap = remember(qrPayload) {
        qrPayload?.let { QrCodeUtils.generateQrBitmap(it, 600) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.party_show_qr),
            subtitle = "Friends Quick Scan to 1-tap connect & join",
            onBack = onBack
        )

        if (activeHostRoom == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "No active Host Party Room. Create a Party first to generate a QR code.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp)
                )
            }
            return
        }

        val isLoopbackOnly = activeHostRoom.hostIp == "127.0.0.1" && activeHostRoom.hotspotSsid.isBlank()

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(dimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (isLoopbackOnly) {
                item {
                    StudioCard(
                        borderColor = SyncWarning.copy(alpha = 0.7f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("qr_no_network_warning_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Turn ON Hotspot or Wi-Fi so Friends Can Join",
                                style = MaterialTheme.typography.titleSmall,
                                color = SyncWarning
                            )
                            Text(
                                text = "Host IP is still 127.0.0.1. Start 1-Click Hotspot below (or turn on your phone's Personal Hotspot / Wi-Fi) and this QR will update automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        val granted = ContextCompat.checkSelfPermission(context, hotspotPermission) == PackageManager.PERMISSION_GRANTED
                                        if (granted) onStartLocalHotspot() else hotspotPermLauncher.launch(hotspotPermission)
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Start Hotspot", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = onOpenHotspotSettings,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text("Phone Hotspot", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }

            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(dimens.cardPadding),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        StatusPill(
                            text = when {
                                activeHostRoom.hotspotSsid.isNotBlank() ->
                                    "1-TAP QUICKSHARE QR • $connectedCount LISTENER(S)"
                                isLoopbackOnly ->
                                    "WAITING FOR HOTSPOT / WI-FI"
                                else ->
                                    "LIVE • $connectedCount LISTENER(S) CONNECTED"
                            },
                            dotColor = if (isLoopbackOnly) SyncWarning else SyncSuccess
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = activeHostRoom.roomName,
                            style = MaterialTheme.typography.headlineMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(dimens.sectionSpacing))

                        if (qrBitmap != null) {
                            Box(
                                modifier = Modifier
                                    .size(dimens.qrCodeSize)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(Color.White)
                                    .padding(12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap = qrBitmap.asImageBitmap(),
                                    contentDescription = "Party Room QR Code ${activeHostRoom.roomCode}",
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(dimens.sectionSpacing))
                        Text(
                            text = activeHostRoom.roomCode.chunked(3).joinToString(" "),
                            style = MaterialTheme.typography.displayMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Host IP: ${activeHostRoom.hostIp}:${activeHostRoom.controlPort}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (activeHostRoom.hotspotSsid.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "QR Encoded Hotspot: ${activeHostRoom.hotspotSsid}" +
                                    if (activeHostRoom.hotspotPassword.isNotBlank()) "\nPassword: ${activeHostRoom.hotspotPassword}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center
                            )
                        } else {
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = {
                                    val granted = ContextCompat.checkSelfPermission(context, hotspotPermission) == PackageManager.PERMISSION_GRANTED
                                    if (granted) onStartLocalHotspot() else hotspotPermLauncher.launch(hotspotPermission)
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("qr_start_hotspot_button")
                            ) {
                                Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Embed 1-Click Hotspot in QR", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(
                                    ClipData.newPlainText(
                                        "SyncParty Invite",
                                        "Room ${activeHostRoom.roomCode} @ ${activeHostRoom.hostIp}:${activeHostRoom.controlPort}"
                                    )
                                )
                                onCopySuccess("Copied Room Code & local IP to clipboard.")
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("copy_room_info_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Copy Code & IP")
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onOpenHostPlayer,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(dimens.buttonHeight)
                            .testTag("qr_open_host_player_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Open Host Player", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = onOpenConnectedDevices,
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(dimens.buttonHeight)
                            .testTag("qr_open_devices_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Devices ($connectedCount)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
fun HotspotSetupScreen(
    hotspotState: HotspotState,
    wifiDirectState: WifiDirectState,
    hotspotManager: HotspotManager,
    onBack: () -> Unit,
    onStartLocalHotspot: () -> Unit,
    onStopLocalHotspot: () -> Unit,
    onStartWifiDirectGroup: () -> Unit,
    onStopWifiDirectGroup: () -> Unit,
    onRefreshInterface: () -> Unit
) {
    val context = LocalContext.current
    val requiredPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.NEARBY_WIFI_DEVICES
    } else {
        Manifest.permission.ACCESS_FINE_LOCATION
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartLocalHotspot()
    }

    val dimens = LocalSyncPartyDimens.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.hotspot_title),
            subtitle = "Offline Star-Network Setup",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = dimens.contentMaxWidth),
            contentPadding = PaddingValues(dimens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
        ) {
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(dimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                    ) {
                        StatusPill(
                            text = if (hotspotState.isLocalOnlyHotspotActive) "LOCAL-ONLY HOTSPOT ACTIVE" else "READY FOR LOCAL CONNECTION",
                            dotColor = if (hotspotState.isLocalOnlyHotspotActive) SyncSuccess else MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Host IP: ${hotspotState.localNetwork.ipAddress}",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = "Interface: ${hotspotState.localNetwork.interfaceName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = hotspotState.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (hotspotState.isLocalOnlyHotspotActive) {
                            StudioCard(
                                containerColor = MaterialTheme.colorScheme.background,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(dimens.cardPadding)) {
                                    Text("SSID: ${hotspotState.ssid}", style = MaterialTheme.typography.labelLarge)
                                    Text("Passphrase: ${hotspotState.passphrase}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)) {
                            if (!hotspotState.isLocalOnlyHotspotActive) {
                                Button(
                                    onClick = {
                                        val granted = ContextCompat.checkSelfPermission(context, requiredPermission) == PackageManager.PERMISSION_GRANTED
                                        if (granted) onStartLocalHotspot() else permLauncher.launch(requiredPermission)
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(dimens.buttonHeight)
                                        .testTag("start_local_hotspot_button"),
                                    shape = RoundedCornerShape(dimens.buttonCornerRadius)
                                ) {
                                    Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text("Start Local Hotspot", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onStopLocalHotspot,
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(dimens.buttonHeight)
                                        .testTag("stop_local_hotspot_button"),
                                    shape = RoundedCornerShape(dimens.buttonCornerRadius)
                                ) {
                                    Text("Stop Hotspot", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            OutlinedButton(
                                onClick = onRefreshInterface,
                                shape = RoundedCornerShape(dimens.buttonCornerRadius),
                                modifier = Modifier
                                    .height(dimens.buttonHeight)
                                    .testTag("hotspot_refresh_ip_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh IP")
                            }
                        }
                    }
                }
            }

            item {
                WifiDirectHostGroupCard(
                    wifiDirectState = wifiDirectState,
                    onStartHostGroup = onStartWifiDirectGroup,
                    onStopHostGroup = onStopWifiDirectGroup
                )
            }

            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(dimens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(dimens.itemSpacing)
                    ) {
                        Text("Manual System Hotspot & Wi-Fi", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Some Android manufacturers restrict app-triggered hotspots. You can always enable your phone's built-in Personal Hotspot or connect all devices to the same Wi-Fi router.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(dimens.itemSpacing)) {
                            OutlinedButton(
                                onClick = {
                                    runCatching { context.startActivity(hotspotManager.createOpenHotspotSettingsIntent()) }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(dimens.buttonHeight)
                                    .testTag("open_system_hotspot_settings"),
                                shape = RoundedCornerShape(dimens.buttonCornerRadius)
                            ) {
                                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Hotspot Settings", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching { context.startActivity(hotspotManager.createOpenWifiSettingsIntent()) }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(dimens.buttonHeight)
                                    .testTag("open_system_wifi_settings"),
                                shape = RoundedCornerShape(dimens.buttonCornerRadius)
                            ) {
                                Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text("Wi-Fi Settings", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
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
private fun SyncPartyEnableWifiDialog(
    onEnableWifi: () -> Unit,
    onDismiss: () -> Unit
) {
    val dimens = LocalSyncPartyDimens.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = dimens.screenPadding * 1.5f)
                .widthIn(max = 380.dp)
                .testTag("syncparty_enable_wifi_dialog"),
            shape = RoundedCornerShape(dimens.cardCornerRadius + 4.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 8.dp,
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = dimens.cardPadding + 6.dp, vertical = dimens.cardPadding + 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(dimens.sectionSpacing)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                    border = BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.size(52.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Wifi,
                            contentDescription = "Wi-Fi icon",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Text(
                    text = "Turn ON Wi-Fi to Join Party",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = "SyncParty connects directly to the Host's offline Hotspot over Wi-Fi (no internet data needed). Turn Wi-Fi ON, then tap Back to return automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Button(
                    onClick = onEnableWifi,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(dimens.buttonHeight)
                        .testTag("dialog_enable_wifi_button"),
                    shape = RoundedCornerShape(dimens.buttonCornerRadius)
                ) {
                    Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(dimens.iconSize))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Enable Wi-Fi",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("dialog_dismiss_wifi_button")
                ) {
                    Text(
                        text = "Not Now",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

