package com.example.ui.party

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.core.common.QrCodeUtils
import com.example.core.model.DiscoveredParty
import com.example.core.model.PartyRoom
import com.example.network.client.GuestConnectionState
import com.example.network.hotspot.HotspotManager
import com.example.network.hotspot.HotspotState
import com.example.network.protocol.PartyProtocol
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.SyncTopBar
import com.example.ui.theme.SyncError
import com.example.ui.theme.SyncSuccess
import com.example.ui.theme.SyncWarning
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors

@Composable
fun CreatePartyScreen(
    defaultHostName: String,
    hotspotState: HotspotState,
    activeHostRoom: PartyRoom?,
    onBack: () -> Unit,
    onRefreshNetwork: () -> Unit,
    onOpenHotspotSetup: () -> Unit,
    onLaunchParty: (roomName: String, requireApproval: Boolean, roomCode: String) -> Boolean,
    onCloseParty: () -> Unit,
    onOpenQrCode: () -> Unit,
    onOpenHostPlayer: () -> Unit
) {
    var roomName by remember(defaultHostName) { mutableStateOf("$defaultHostName's Party") }
    var roomCode by remember { mutableStateOf(PartyProtocol.generateRoomCode()) }
    var requireApproval by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefreshNetwork()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.party_create_title),
            subtitle = "Host a local Wi-Fi streaming server",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Network readiness card
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Router,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Local Network Interface", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "${hotspotState.localNetwork.ipAddress} (${hotspotState.localNetwork.interfaceName})",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            IconButton(
                                onClick = onRefreshNetwork,
                                modifier = Modifier.testTag("refresh_network_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh local IP")
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        if (hotspotState.isLocalOnlyHotspotActive) {
                            StatusPill(
                                text = "HOTSPOT READY: ${hotspotState.ssid}",
                                dotColor = SyncSuccess
                            )
                        } else {
                            Text(
                                text = "Tip: Enable your phone's Hotspot or connect all phones to the same local Wi-Fi router so listeners can join.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onOpenHotspotSetup,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("create_party_hotspot_setup_btn")
                            ) {
                                Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Configure Hotspot / Wi-Fi")
                            }
                        }
                    }
                }
            }

            // Room Config Card
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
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
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = roomCode,
                                onValueChange = { input ->
                                    roomCode = input.filter { it.isDigit() }.take(6)
                                },
                                label = { Text("6-Digit Room Code") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("create_party_code_input")
                            )
                            OutlinedButton(
                                onClick = { roomCode = PartyProtocol.generateRoomCode() },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(54.dp)
                                    .testTag("regenerate_room_code_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Regenerate room code")
                            }
                        }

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
                                    text = "Approve or reject each listener manually before streaming audio.",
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
                    }
                }
            }

            // Launch / Manage Buttons
            item {
                if (activeHostRoom == null) {
                    Button(
                        onClick = {
                            val ok = onLaunchParty(roomName, requireApproval, roomCode)
                            if (ok) onOpenQrCode()
                        },
                        enabled = PartyProtocol.isValidRoomCode(roomCode),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("launch_party_server_button"),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.party_start_server),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = onOpenHostPlayer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("open_host_player_after_create"),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text("Open Host Music Console")
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenQrCode,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Party QR")
                            }
                            OutlinedButton(
                                onClick = onCloseParty,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("close_party_room_button"),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = SyncError)
                            ) {
                                Text(stringResource(R.string.party_close_room))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun JoinPartyScreen(
    discoveredParties: List<DiscoveredParty>,
    guestState: GuestConnectionState,
    onBack: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onJoinManual: (hostIp: String, roomCode: String) -> Unit,
    onJoinDiscovered: (DiscoveredParty) -> Unit,
    onQrScanned: (String) -> Boolean,
    onOpenListenerPlayer: () -> Unit,
    onDisconnect: () -> Unit
) {
    var hostIp by remember { mutableStateOf("") }
    var roomCode by remember { mutableStateOf("") }
    var showQrScanner by remember { mutableStateOf(false) }

    val context = LocalContext.current
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (granted) showQrScanner = true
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SyncTopBar(
            title = stringResource(R.string.party_join_title),
            subtitle = "Join a Host over local Wi-Fi or Hotspot",
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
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

            // QR Code CameraX Scanner Card
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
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
                                    text = "Point at the Host phone's QR screen to auto-fill IP, token, and room code.",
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
                                    .height(230.dp)
                                    .clip(RoundedCornerShape(16.dp))
                            ) {
                                QrCameraPreview(
                                    onCodeDetected = { raw ->
                                        if (onQrScanned(raw)) {
                                            showQrScanner = false
                                        }
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showQrScanner = false },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Close Scanner")
                            }
                        } else {
                            Button(
                                onClick = {
                                    if (hasCameraPermission) {
                                        showQrScanner = true
                                    } else {
                                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("open_qr_scanner_button"),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Open Live QR Scanner")
                            }
                        }
                    }
                }
            }

            // Nearby LAN Discovered Parties
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.party_discovered_rooms),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(text = "LAN SCANNING", dotColor = MaterialTheme.colorScheme.secondary)
                }
            }

            if (discoveredParties.isEmpty()) {
                item {
                    StudioCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "No SyncParty Host beacons detected on this Wi-Fi yet. Make sure you connected to the Host's Hotspot or Wi-Fi network, or enter the Host IP below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(discoveredParties, key = { it.roomCode }) { party ->
                    StudioCard(
                        onClick = { onJoinDiscovered(party) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("discovered_party_${party.roomCode}")
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                                tint = SyncSuccess,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(party.roomName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "Host: ${party.hostName} • Code ${party.roomCode} • ${party.hostIp}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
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

            // Manual Room Code + Host IP Join
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Manual Local Connection", style = MaterialTheme.typography.titleMedium)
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
                                .height(50.dp)
                                .testTag("join_party_submit_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Connect to Host")
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(60.dp)) }
        }
    }
}

@Composable
private fun QrCameraPreview(onCodeDetected: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val reader = remember { MultiFormatReader() }
    var decodedOnce by remember { mutableStateOf(false) }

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
                        .setTargetResolution(Size(720, 720))
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysis.setAnalyzer(executor) { imageProxy: ImageProxy ->
                        if (!decodedOnce) {
                            val text = decodeQrFromYuv(imageProxy, reader)
                            if (text != null) {
                                decodedOnce = true
                                ContextCompat.getMainExecutor(ctx).execute {
                                    onCodeDetected(text)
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
        val buffer = plane.buffer
        val data = ByteArray(buffer.remaining())
        buffer.get(data)
        val source = PlanarYUVLuminanceSource(
            data,
            plane.rowStride,
            image.height,
            0,
            0,
            image.width,
            image.height,
            false
        )
        val bitmap = BinaryBitmap(HybridBinarizer(source))
        reader.decode(bitmap).text
    } catch (_: Exception) {
        null
    } finally {
        reader.reset()
    }
}

@Composable
fun QrCodeScreen(
    activeHostRoom: PartyRoom?,
    connectedCount: Int,
    onBack: () -> Unit,
    onOpenHostPlayer: () -> Unit,
    onOpenConnectedDevices: () -> Unit,
    onCopySuccess: (String) -> Unit
) {
    val context = LocalContext.current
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
            subtitle = "Friends scan this to join your local room",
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

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        StatusPill(
                            text = "LIVE • $connectedCount LISTENER(S) CONNECTED",
                            dotColor = SyncSuccess
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(activeHostRoom.roomName, style = MaterialTheme.typography.headlineMedium)
                        Spacer(modifier = Modifier.height(16.dp))

                        if (qrBitmap != null) {
                            Box(
                                modifier = Modifier
                                    .size(240.dp)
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

                        Spacer(modifier = Modifier.height(18.dp))
                        Text(
                            text = activeHostRoom.roomCode.chunked(3).joinToString(" "),
                            style = MaterialTheme.typography.displayMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Host Endpoint: ${activeHostRoom.hostIp}:${activeHostRoom.controlPort}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (activeHostRoom.hotspotSsid.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Hotspot SSID: ${activeHostRoom.hotspotSsid}" +
                                    if (activeHostRoom.hotspotPassword.isNotBlank()) "  •  Pass: ${activeHostRoom.hotspotPassword}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center
                            )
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
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onOpenHostPlayer,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .testTag("qr_open_host_player_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Open Host Player")
                    }
                    OutlinedButton(
                        onClick = onOpenConnectedDevices,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .testTag("qr_open_devices_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Devices ($connectedCount)")
                    }
                }
            }
        }
    }
}

@Composable
fun HotspotSetupScreen(
    hotspotState: HotspotState,
    hotspotManager: HotspotManager,
    onBack: () -> Unit,
    onStartLocalHotspot: () -> Unit,
    onStopLocalHotspot: () -> Unit,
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
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StatusPill(
                            text = if (hotspotState.isLocalOnlyHotspotActive) "LOCAL-ONLY HOTSPOT ACTIVE" else "READY FOR LOCAL CONNECTION",
                            dotColor = if (hotspotState.isLocalOnlyHotspotActive) SyncSuccess else MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = "Host IP: ${hotspotState.localNetwork.ipAddress}",
                            style = MaterialTheme.typography.headlineMedium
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
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("SSID: ${hotspotState.ssid}", style = MaterialTheme.typography.labelLarge)
                                    Text("Passphrase: ${hotspotState.passphrase}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (!hotspotState.isLocalOnlyHotspotActive) {
                                Button(
                                    onClick = {
                                        val granted = ContextCompat.checkSelfPermission(context, requiredPermission) == PackageManager.PERMISSION_GRANTED
                                        if (granted) onStartLocalHotspot() else permLauncher.launch(requiredPermission)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("start_local_hotspot_button"),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Icon(Icons.Rounded.WifiTethering, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Start Local Hotspot")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onStopLocalHotspot,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("stop_local_hotspot_button"),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text("Stop Hotspot")
                                }
                            }
                            OutlinedButton(
                                onClick = onRefreshInterface,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.testTag("hotspot_refresh_ip_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh IP")
                            }
                        }
                    }
                }
            }

            item {
                StudioCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Manual System Hotspot & Wi-Fi", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Some Android manufacturers restrict app-triggered hotspots. You can always enable your phone's built-in Personal Hotspot or connect all devices to the same Wi-Fi router.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = {
                                    runCatching { context.startActivity(hotspotManager.createOpenHotspotSettingsIntent()) }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("open_system_hotspot_settings"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Hotspot Settings")
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching { context.startActivity(hotspotManager.createOpenWifiSettingsIntent()) }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("open_system_wifi_settings"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Wi-Fi Settings")
                            }
                        }
                    }
                }
            }
        }
    }
}
