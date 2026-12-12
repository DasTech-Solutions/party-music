package com.example.network.p2p

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.NetworkInfo
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.core.common.DiagnosticLogger
import com.example.core.model.PartyRoom
import com.example.core.model.WifiDirectPeer
import com.example.core.model.WifiDirectPeerStatus
import com.example.core.model.WifiDirectState
import com.example.network.protocol.PartyProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Real Android Wi-Fi Direct (P2P) peer & DNS-SD service discovery manager.
 * Enables nearby Android phones to discover and connect directly to each other
 * without any pre-existing Wi-Fi router or internet connection.
 */
class WifiDirectP2pManager(private val context: Context) {

    data class DiscoveredServiceRecord(
        val roomCode: String,
        val roomName: String,
        val hostName: String,
        val controlPort: Int
    )

    private val appContext = context.applicationContext
    private val p2pManager: WifiP2pManager? =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? = null
    private var isReceiverRegistered = false
    private var activeServiceInfo: WifiP2pDnsSdServiceInfo? = null
    private var activeServiceRequest: WifiP2pDnsSdServiceRequest? = null

    private val serviceRecordsByAddress = ConcurrentHashMap<String, DiscoveredServiceRecord>()
    private val latestRawPeers = ConcurrentHashMap<String, WifiDirectPeer>()

    @Volatile
    private var onGroupOwnerReadyCallback: ((hostIp: String, ssid: String, passphrase: String) -> Unit)? = null

    @Volatile
    private var onPeerConnectedCallback: ((groupOwnerIp: String, connectedPeer: WifiDirectPeer?) -> Unit)? = null

    private val _state = MutableStateFlow(
        WifiDirectState(
            isSupported = isWifiDirectSupported(),
            statusMessage = if (isWifiDirectSupported()) {
                "Ready — Tap Scan to discover nearby phones via Wi-Fi Direct (no router needed)"
            } else {
                "Wi-Fi Direct hardware is not available on this device"
            }
        )
    )
    val state: StateFlow<WifiDirectState> = _state.asStateFlow()

    fun setCallbacks(
        onGroupOwnerReady: (hostIp: String, ssid: String, passphrase: String) -> Unit,
        onPeerConnected: (groupOwnerIp: String, connectedPeer: WifiDirectPeer?) -> Unit
    ) {
        onGroupOwnerReadyCallback = onGroupOwnerReady
        onPeerConnectedCallback = onPeerConnected
    }

    fun isWifiDirectSupported(): Boolean {
        return p2pManager != null &&
            appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)
    }

    fun hasRequiredPermission(): Boolean = hasRequiredP2pPermission(appContext)

    private val p2pIntentFilter = IntentFilter().apply {
        addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
    }

    private val broadcastReceiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val p2pState = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    val enabled = p2pState == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    _state.value = _state.value.copy(
                        isP2pEnabled = enabled,
                        statusMessage = if (enabled) {
                            if (_state.value.isDiscovering) "Scanning for nearby Wi-Fi Direct peers…"
                            else "Wi-Fi Direct ready — no router required"
                        } else {
                            "Turn on Wi-Fi to use Wi-Fi Direct peer discovery"
                        }
                    )
                    DiagnosticLogger.info("WifiDirect", "Wi-Fi P2P state changed: enabled=$enabled")
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    if (!hasRequiredPermission()) return
                    val ch = channel ?: return
                    p2pManager?.requestPeers(ch, peerListListener)
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val ch = channel ?: return
                    val manager = p2pManager ?: return
                    val networkInfo: NetworkInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO, NetworkInfo::class.java)
                    } else {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO)
                    }
                    if (networkInfo?.isConnected == true) {
                        manager.requestConnectionInfo(ch, connectionInfoListener)
                        if (hasRequiredPermission()) {
                            manager.requestGroupInfo(ch, groupInfoListener)
                        }
                    } else {
                        val wasFormed = _state.value.isGroupFormed
                        _state.value = _state.value.copy(
                            isGroupFormed = false,
                            isGroupOwner = false,
                            groupOwnerIp = "",
                            groupNetworkName = "",
                            groupPassphrase = "",
                            connectedPeerAddress = null,
                            connectedPeerName = null,
                            statusMessage = if (wasFormed) {
                                "Wi-Fi Direct link disconnected"
                            } else {
                                _state.value.statusMessage
                            }
                        )
                    }
                }

                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> {
                    // Device metadata updated by system
                }
            }
        }
    }

    private val peerListListener = WifiP2pManager.PeerListListener { peerList: WifiP2pDeviceList ->
        latestRawPeers.clear()
        peerList.deviceList.forEach { device ->
            val mapped = mapWifiP2pDevice(device)
            latestRawPeers[mapped.deviceAddress] = mapped
        }
        publishMergedPeers()
        DiagnosticLogger.info("WifiDirect", "Discovered ${latestRawPeers.size} Wi-Fi Direct peer(s)")
    }

    private val connectionInfoListener = WifiP2pManager.ConnectionInfoListener { info: WifiP2pInfo ->
        val ownerIp = info.groupOwnerAddress?.hostAddress.orEmpty()
        if (!info.groupFormed) {
            _state.value = _state.value.copy(
                isGroupFormed = false,
                isGroupOwner = false,
                groupOwnerIp = ""
            )
            return@ConnectionInfoListener
        }

        val current = _state.value
        val connectedPeer = current.peers.firstOrNull {
            it.status == WifiDirectPeerStatus.CONNECTED ||
                it.deviceAddress == current.connectedPeerAddress ||
                it.isSyncPartyHost
        }

        _state.value = current.copy(
            isGroupFormed = true,
            isGroupOwner = info.isGroupOwner,
            groupOwnerIp = ownerIp,
            isDiscovering = false,
            statusMessage = if (info.isGroupOwner) {
                "Wi-Fi Direct Group Owner active at $ownerIp"
            } else {
                "Connected to Wi-Fi Direct Host at $ownerIp"
            }
        )

        DiagnosticLogger.info(
            "WifiDirect",
            "P2P group formed: isOwner=${info.isGroupOwner}, ownerIp=$ownerIp"
        )

        if (info.isGroupOwner && ownerIp.isNotBlank()) {
            val ssid = _state.value.groupNetworkName
            val pass = _state.value.groupPassphrase
            if (ssid.isBlank()) {
                val ch = channel
                if (ch != null && hasRequiredPermission()) {
                    runCatching { p2pManager?.requestGroupInfo(ch, groupInfoListener) }
                }
            }
            onGroupOwnerReadyCallback?.invoke(ownerIp, ssid, pass)
        } else if (!info.isGroupOwner && ownerIp.isNotBlank()) {
            onPeerConnectedCallback?.invoke(ownerIp, connectedPeer)
        }
    }

    private val groupInfoListener = WifiP2pManager.GroupInfoListener { group: WifiP2pGroup? ->
        if (group == null) return@GroupInfoListener
        val ssid = group.networkName.orEmpty()
        val pass = group.passphrase.orEmpty()
        val ownerName = group.owner?.deviceName.orEmpty()
        val ownerAddr = group.owner?.deviceAddress
        val current = _state.value
        val effectiveOwnerIp = current.groupOwnerIp.ifBlank { if (group.isGroupOwner) "192.168.49.1" else "" }

        _state.value = current.copy(
            isGroupFormed = true,
            isGroupOwner = group.isGroupOwner,
            groupOwnerIp = effectiveOwnerIp,
            groupNetworkName = ssid,
            groupPassphrase = pass,
            connectedPeerAddress = if (!group.isGroupOwner) ownerAddr else current.connectedPeerAddress,
            connectedPeerName = if (!group.isGroupOwner && ownerName.isNotBlank()) ownerName else current.connectedPeerName
        )

        if (group.isGroupOwner && effectiveOwnerIp.isNotBlank()) {
            onGroupOwnerReadyCallback?.invoke(effectiveOwnerIp, ssid, pass)
        }
    }

    private fun ensureInitialized(): Boolean {
        val manager = p2pManager ?: run {
            _state.value = _state.value.copy(
                isSupported = false,
                statusMessage = "Wi-Fi Direct is unavailable on this device"
            )
            return false
        }
        if (channel == null) {
            channel = manager.initialize(appContext, Looper.getMainLooper()) {
                DiagnosticLogger.warn("WifiDirect", "Wi-Fi Direct channel disconnected")
                channel = null
                _state.value = _state.value.copy(
                    isDiscovering = false,
                    isGroupFormed = false,
                    statusMessage = "Wi-Fi Direct channel reset. Tap Scan to retry."
                )
            }
        }
        if (!isReceiverRegistered) {
            runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    broadcastReceiver,
                    p2pIntentFilter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                isReceiverRegistered = true
            }.onFailure { err ->
                DiagnosticLogger.error("WifiDirect", "Receiver registration failed: ${err.message}")
            }
        }
        return channel != null
    }

    /**
     * Starts instant Wi-Fi Direct peer discovery plus DNS-SD SyncParty service discovery.
     * Works with zero Wi-Fi router or internet connection.
     */
    @SuppressLint("MissingPermission")
    fun startPeerDiscovery(onError: (String) -> Unit = {}) {
        if (!hasRequiredPermission()) {
            val msg = "Nearby Wi-Fi permission is required for Wi-Fi Direct peer discovery."
            _state.value = _state.value.copy(statusMessage = msg)
            onError(msg)
            return
        }
        if (!ensureInitialized()) {
            onError("Wi-Fi Direct is not supported on this device.")
            return
        }
        val manager = p2pManager ?: return
        val ch = channel ?: return

        registerDnsSdDiscoveryListeners(manager, ch)

        try {
            manager.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _state.value = _state.value.copy(
                        isDiscovering = true,
                        isP2pEnabled = true,
                        statusMessage = "Scanning for nearby Wi-Fi Direct phones…"
                    )
                    DiagnosticLogger.info("WifiDirect", "Peer discovery initiated")
                    startServiceDiscovery(manager, ch)
                    // Also request any cached peers immediately
                    runCatching { manager.requestPeers(ch, peerListListener) }
                }

                override fun onFailure(reason: Int) {
                    val friendly = mapFailureReason(reason)
                    _state.value = _state.value.copy(
                        isDiscovering = false,
                        statusMessage = friendly
                    )
                    DiagnosticLogger.warn("WifiDirect", "discoverPeers failed: $friendly")
                    onError(friendly)
                }
            })
        } catch (se: SecurityException) {
            val msg = "Missing Nearby Wi-Fi permission for Wi-Fi Direct."
            _state.value = _state.value.copy(isDiscovering = false, statusMessage = msg)
            onError(msg)
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerDnsSdDiscoveryListeners(manager: WifiP2pManager, ch: WifiP2pManager.Channel) {
        val txtListener = WifiP2pManager.DnsSdTxtRecordListener { _, txtRecord, srcDevice ->
            val parsed = parseTxtRecord(txtRecord) ?: return@DnsSdTxtRecordListener
            serviceRecordsByAddress[srcDevice.deviceAddress] = parsed
            latestRawPeers.putIfAbsent(srcDevice.deviceAddress, mapWifiP2pDevice(srcDevice))
            publishMergedPeers()
            DiagnosticLogger.info(
                "WifiDirect",
                "Found SyncParty P2P service '${parsed.roomName}' (${parsed.roomCode}) on ${srcDevice.deviceName}"
            )
        }

        val serviceListener = WifiP2pManager.DnsSdServiceResponseListener { _, _, srcDevice ->
            latestRawPeers.putIfAbsent(srcDevice.deviceAddress, mapWifiP2pDevice(srcDevice))
            publishMergedPeers()
        }

        runCatching {
            manager.setDnsSdResponseListeners(ch, serviceListener, txtListener)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startServiceDiscovery(manager: WifiP2pManager, ch: WifiP2pManager.Channel) {
        runCatching {
            activeServiceRequest?.let { req ->
                manager.removeServiceRequest(ch, req, null)
            }
            val request = WifiP2pDnsSdServiceRequest.newInstance(SERVICE_TYPE)
            activeServiceRequest = request
            manager.addServiceRequest(ch, request, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    runCatching {
                        manager.discoverServices(ch, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                DiagnosticLogger.info("WifiDirect", "DNS-SD SyncParty service discovery active")
                            }

                            override fun onFailure(reason: Int) {
                                DiagnosticLogger.warn(
                                    "WifiDirect",
                                    "DNS-SD discoverServices fallback (${mapFailureReason(reason)})"
                                )
                            }
                        })
                    }
                }

                override fun onFailure(reason: Int) {
                    DiagnosticLogger.warn("WifiDirect", "addServiceRequest failed: ${mapFailureReason(reason)}")
                }
            })
        }
    }

    fun stopPeerDiscovery() {
        val manager = p2pManager ?: return
        val ch = channel ?: return
        runCatching {
            manager.stopPeerDiscovery(ch, null)
            activeServiceRequest?.let { req ->
                manager.removeServiceRequest(ch, req, null)
            }
            activeServiceRequest = null
        }
        _state.value = _state.value.copy(
            isDiscovering = false,
            statusMessage = if (_state.value.isGroupFormed) {
                _state.value.statusMessage
            } else {
                "Wi-Fi Direct scan paused"
            }
        )
    }

    /**
     * Initiates a direct P2P connection to a discovered peer device.
     */
    @SuppressLint("MissingPermission")
    fun connectToPeer(
        peer: WifiDirectPeer,
        onInitiated: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!hasRequiredPermission()) {
            val msg = "Nearby Wi-Fi permission is required to connect via Wi-Fi Direct."
            _state.value = _state.value.copy(statusMessage = msg)
            onError(msg)
            return
        }
        if (!ensureInitialized()) {
            onError("Wi-Fi Direct is unavailable.")
            return
        }
        val manager = p2pManager ?: return
        val ch = channel ?: return

        val config = WifiP2pConfig().apply {
            deviceAddress = peer.deviceAddress
            wps.setup = WpsInfo.PBC
            // Prefer joining an existing Host Group Owner rather than taking over ownership
            groupOwnerIntent = 0
        }

        _state.value = _state.value.copy(
            connectedPeerAddress = peer.deviceAddress,
            connectedPeerName = peer.partyRoomName ?: peer.deviceName,
            statusMessage = "Connecting to ${peer.partyRoomName ?: peer.deviceName} via Wi-Fi Direct…"
        )

        try {
            manager.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    DiagnosticLogger.info("WifiDirect", "Connection request sent to ${peer.deviceName} (${peer.deviceAddress})")
                    onInitiated()
                }

                override fun onFailure(reason: Int) {
                    val friendly = "Wi-Fi Direct connect failed: ${mapFailureReason(reason)}"
                    _state.value = _state.value.copy(
                        connectedPeerAddress = null,
                        connectedPeerName = null,
                        statusMessage = friendly
                    )
                    DiagnosticLogger.warn("WifiDirect", friendly)
                    onError(friendly)
                }
            })
        } catch (se: SecurityException) {
            val msg = "Permission denied while connecting via Wi-Fi Direct."
            _state.value = _state.value.copy(statusMessage = msg)
            onError(msg)
        }
    }

    /**
     * Creates a Wi-Fi Direct Group making this phone the Group Owner (no router needed).
     * Optionally advertises a live SyncParty room via DNS-SD TXT records.
     */
    @SuppressLint("MissingPermission")
    fun createHostGroup(
        room: PartyRoom? = null,
        onCreated: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        if (!hasRequiredPermission()) {
            val msg = "Nearby Wi-Fi permission is required to start a Wi-Fi Direct Group."
            _state.value = _state.value.copy(statusMessage = msg)
            onError(msg)
            return
        }
        if (!ensureInitialized()) {
            onError("Wi-Fi Direct is not supported on this device.")
            return
        }
        val manager = p2pManager ?: return
        val ch = channel ?: return

        if (room != null) {
            advertiseSyncPartyRoom(room)
        }

        try {
            manager.createGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _state.value = _state.value.copy(
                        isP2pEnabled = true,
                        statusMessage = "Starting Wi-Fi Direct Group Owner…"
                    )
                    DiagnosticLogger.info("WifiDirect", "createGroup succeeded; awaiting group info")
                    runCatching {
                        manager.requestConnectionInfo(ch, connectionInfoListener)
                        manager.requestGroupInfo(ch, groupInfoListener)
                    }
                    onCreated()
                }

                override fun onFailure(reason: Int) {
                    val friendly = if (reason == WifiP2pManager.BUSY) {
                        "Wi-Fi Direct Group may already be active. Refreshing connection info…"
                    } else {
                        "Could not start Wi-Fi Direct Group: ${mapFailureReason(reason)}"
                    }
                    _state.value = _state.value.copy(statusMessage = friendly)
                    DiagnosticLogger.warn("WifiDirect", friendly)
                    if (reason == WifiP2pManager.BUSY) {
                        runCatching {
                            manager.requestConnectionInfo(ch, connectionInfoListener)
                            manager.requestGroupInfo(ch, groupInfoListener)
                        }
                    } else {
                        onError(friendly)
                    }
                }
            })
        } catch (se: SecurityException) {
            val msg = "Missing Nearby Wi-Fi permission for Wi-Fi Direct group."
            _state.value = _state.value.copy(statusMessage = msg)
            onError(msg)
        }
    }

    /**
     * Advertises an active Host PartyRoom over Wi-Fi Direct DNS-SD so nearby guests
     * see the room name and 6-digit code before even connecting.
     */
    @SuppressLint("MissingPermission")
    fun advertiseSyncPartyRoom(room: PartyRoom) {
        if (!hasRequiredPermission() || !ensureInitialized()) return
        val manager = p2pManager ?: return
        val ch = channel ?: return

        runCatching {
            activeServiceInfo?.let { prev -> manager.removeLocalService(ch, prev, null) }
            val txtMap = buildTxtRecord(room)
            val serviceInfo = WifiP2pDnsSdServiceInfo.newInstance(
                "SyncParty_${room.roomCode}",
                SERVICE_TYPE,
                txtMap
            )
            activeServiceInfo = serviceInfo
            manager.addLocalService(ch, serviceInfo, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    _state.value = _state.value.copy(isAdvertisingService = true)
                    DiagnosticLogger.info("WifiDirect", "Advertising SyncParty DNS-SD service for room ${room.roomCode}")
                }

                override fun onFailure(reason: Int) {
                    _state.value = _state.value.copy(isAdvertisingService = false)
                    DiagnosticLogger.warn("WifiDirect", "addLocalService failed: ${mapFailureReason(reason)}")
                }
            })
        }
    }

    fun stopAdvertisingService() {
        val manager = p2pManager ?: return
        val ch = channel ?: return
        runCatching {
            activeServiceInfo?.let { info -> manager.removeLocalService(ch, info, null) }
            activeServiceInfo = null
        }
        _state.value = _state.value.copy(isAdvertisingService = false)
    }

    fun disconnectAndRemoveGroup() {
        val manager = p2pManager
        val ch = channel
        if (manager != null && ch != null) {
            runCatching { manager.cancelConnect(ch, null) }
            runCatching { manager.removeGroup(ch, null) }
            runCatching { manager.stopPeerDiscovery(ch, null) }
            runCatching { manager.clearLocalServices(ch, null) }
            runCatching { manager.clearServiceRequests(ch, null) }
        }
        activeServiceInfo = null
        activeServiceRequest = null
        latestRawPeers.clear()
        serviceRecordsByAddress.clear()

        _state.value = _state.value.copy(
            isDiscovering = false,
            isAdvertisingService = false,
            isGroupFormed = false,
            isGroupOwner = false,
            groupOwnerIp = "",
            groupNetworkName = "",
            groupPassphrase = "",
            connectedPeerAddress = null,
            connectedPeerName = null,
            peers = emptyList(),
            statusMessage = "Wi-Fi Direct disconnected"
        )
        DiagnosticLogger.info("WifiDirect", "Cleaned up Wi-Fi Direct group and discovery state")
    }

    fun release() {
        disconnectAndRemoveGroup()
        if (isReceiverRegistered) {
            runCatching { appContext.unregisterReceiver(broadcastReceiver) }
            isReceiverRegistered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            runCatching { channel?.close() }
        }
        channel = null
    }

    private fun publishMergedPeers() {
        val merged = mergePeersWithServices(
            rawPeers = latestRawPeers.values.toList(),
            servicesByAddress = serviceRecordsByAddress
        )
        _state.value = _state.value.copy(
            peers = merged,
            statusMessage = if (merged.isEmpty()) {
                if (_state.value.isDiscovering) "Scanning for nearby Wi-Fi Direct phones…"
                else _state.value.statusMessage
            } else {
                val hosts = merged.count { it.isSyncPartyHost }
                if (hosts > 0) {
                    "Found ${merged.size} nearby peer(s) ($hosts hosting SyncParty)"
                } else {
                    "Found ${merged.size} nearby Wi-Fi Direct phone(s)"
                }
            }
        )
    }

    private fun mapWifiP2pDevice(device: WifiP2pDevice): WifiDirectPeer {
        return WifiDirectPeer(
            deviceAddress = device.deviceAddress.orEmpty(),
            deviceName = device.deviceName.orEmpty().ifBlank { "Nearby Android Device" },
            status = mapDeviceStatus(device.status),
            isGroupOwner = device.isGroupOwner,
            primaryDeviceType = device.primaryDeviceType.orEmpty()
        )
    }

    companion object {
        const val SERVICE_TYPE = "_syncparty._tcp"

        fun requiredPermissionName(): String {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.NEARBY_WIFI_DEVICES
            } else {
                Manifest.permission.ACCESS_FINE_LOCATION
            }
        }

        fun hasRequiredP2pPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                requiredPermissionName()
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun mapDeviceStatus(statusCode: Int): WifiDirectPeerStatus {
            return when (statusCode) {
                WifiP2pDevice.AVAILABLE -> WifiDirectPeerStatus.AVAILABLE
                WifiP2pDevice.INVITED -> WifiDirectPeerStatus.INVITED
                WifiP2pDevice.CONNECTED -> WifiDirectPeerStatus.CONNECTED
                WifiP2pDevice.FAILED -> WifiDirectPeerStatus.FAILED
                else -> WifiDirectPeerStatus.UNAVAILABLE
            }
        }

        fun mapFailureReason(reason: Int): String {
            return when (reason) {
                WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct is not supported on this device."
                WifiP2pManager.BUSY -> "Wi-Fi radio is busy. Wait a moment and tap Scan again."
                WifiP2pManager.NO_SERVICE_REQUESTS -> "No active Wi-Fi Direct service requests."
                else -> "Wi-Fi Direct unavailable. Make sure Wi-Fi is turned ON (no router needed)."
            }
        }

        fun buildTxtRecord(room: PartyRoom): Map<String, String> {
            return mapOf(
                "code" to room.roomCode,
                "name" to room.roomName.take(32),
                "host" to room.hostName.take(24),
                "cPort" to room.controlPort.toString()
            )
        }

        fun parseTxtRecord(record: Map<String, String>): DiscoveredServiceRecord? {
            val code = record["code"]?.trim().orEmpty()
            if (!PartyProtocol.isValidRoomCode(code)) return null
            val name = record["name"]?.trim().orEmpty().ifBlank { "SyncParty Room" }
            val host = record["host"]?.trim().orEmpty().ifBlank { "Host" }
            val port = record["cPort"]?.toIntOrNull() ?: PartyProtocol.DEFAULT_CONTROL_PORT
            return DiscoveredServiceRecord(
                roomCode = code,
                roomName = name,
                hostName = host,
                controlPort = port
            )
        }

        fun mergePeersWithServices(
            rawPeers: List<WifiDirectPeer>,
            servicesByAddress: Map<String, DiscoveredServiceRecord>
        ): List<WifiDirectPeer> {
            return rawPeers
                .map { peer ->
                    val svc = servicesByAddress[peer.deviceAddress]
                    if (svc != null) {
                        peer.copy(
                            partyRoomCode = svc.roomCode,
                            partyRoomName = svc.roomName,
                            partyHostName = svc.hostName,
                            controlPort = svc.controlPort
                        )
                    } else {
                        peer
                    }
                }
                .sortedWith(
                    compareByDescending<WifiDirectPeer> { it.isSyncPartyHost }
                        .thenByDescending { it.status == WifiDirectPeerStatus.CONNECTED }
                        .thenByDescending { it.isGroupOwner }
                        .thenBy { it.deviceName.lowercase() }
                )
        }
    }
}
