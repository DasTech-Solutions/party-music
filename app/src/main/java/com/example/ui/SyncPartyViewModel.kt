package com.example.ui

import android.app.Activity
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.SyncPartyAppContainer
import app.syncparty.dts.ads.manager.AdState
import com.google.android.gms.ads.nativead.NativeAd
import com.example.core.common.DiagnosticLogger
import com.example.core.common.QrCodeUtils
import com.example.core.database.RecentPartyEntity
import com.example.core.model.AppSettings
import com.example.core.model.AudioQuality
import com.example.core.model.ConnectedDevice
import com.example.core.model.ConnectionMethod
import com.example.core.model.DiagnosticLogEntry
import com.example.core.model.DiscoveredParty
import com.example.core.model.NetworkHealth
import com.example.core.model.PartyRole
import com.example.core.model.PartyRoom
import com.example.core.model.PlaybackState
import com.example.core.model.Playlist
import com.example.core.model.QrJoinPayload
import com.example.core.model.RepeatMode
import com.example.core.model.SyncDiagnostics
import com.example.core.model.ThemeMode
import com.example.core.model.Track
import com.example.core.model.WifiDirectPeer
import com.example.core.model.WifiDirectState
import com.example.network.client.GuestConnectionState
import com.example.network.client.GuestPartyClient
import com.example.network.client.GuestSongShareUploader
import com.example.network.client.GuestSongUploadState
import com.example.network.hotspot.HotspotState
import com.example.network.hotspot.WifiQuickConnectState
import com.example.network.protocol.PartyProtocol
import com.example.online.OnlineModuleState
import com.example.online.RadioBrowserRepository
import com.example.online.RadioCatalogState
import com.example.online.RadioCategory
import com.example.online.RadioStation
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SyncPartyViewModel(
    private val container: SyncPartyAppContainer
) : ViewModel() {

    val settings: StateFlow<AppSettings> = container.settingsRepository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppSettings()
    )

    val allTracks: StateFlow<List<Track>> = container.musicLibraryRepository.allTracks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val recentTracks: StateFlow<List<Track>> = container.musicLibraryRepository.recentTracks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val playlists: StateFlow<List<Playlist>> = container.musicLibraryRepository.playlists.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val recentParties: StateFlow<List<RecentPartyEntity>> =
        container.musicLibraryRepository.recentParties.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val hotspotState: StateFlow<HotspotState> = container.hotspotManager.state
    val wifiQuickConnectState: StateFlow<WifiQuickConnectState> = container.hotspotManager.quickConnectState
    val wifiDirectState: StateFlow<WifiDirectState> = container.wifiDirectManager.state
    val discoveredParties: StateFlow<List<DiscoveredParty>> = container.discoveryManager.discoveredParties
    val connectedDevices: StateFlow<List<ConnectedDevice>> = container.hostPartyServer.connectedDevices
    val sharedGuestTracks: StateFlow<List<Track>> = container.hostPartyServer.sharedGuestTracks
    val networkHealth: StateFlow<NetworkHealth> = container.hostPartyServer.networkHealth
    val guestConnectionState: StateFlow<GuestConnectionState> = container.guestPartyClient.connectionState
    val playbackState: StateFlow<PlaybackState> = container.playerEngine.playbackState
    val localVolume: StateFlow<Float> = container.playerEngine.localVolume
    val onlineState: StateFlow<OnlineModuleState> = container.onlineMusicManager.state
    val adState: StateFlow<AdState> = container.adManager.adState
    val nativeAd: StateFlow<NativeAd?> = container.adManager.nativeAd
    val isInterstitialReady: StateFlow<Boolean> = container.adManager.isInterstitialReady
    val adErrorMessage: StateFlow<String?> = container.adManager.lastErrorMessage
    val diagnosticLogs: StateFlow<List<DiagnosticLogEntry>> = DiagnosticLogger.logs

    val bannerAdUnitId: String
        get() = container.adManager.bannerAdUnitId

    val isUsingTestAds: Boolean
        get() = container.adManager.isUsingTestAds

    private val _partyRole = MutableStateFlow(PartyRole.NONE)
    val partyRole: StateFlow<PartyRole> = _partyRole.asStateFlow()

    private val _activeHostRoom = MutableStateFlow<PartyRoom?>(null)
    val activeHostRoom: StateFlow<PartyRoom?> = _activeHostRoom.asStateFlow()

    private val _userBannerMessage = MutableStateFlow<String?>(null)
    val userBannerMessage: StateFlow<String?> = _userBannerMessage.asStateFlow()

    private val _cacheSizeBytes = MutableStateFlow(0L)
    val cacheSizeBytes: StateFlow<Long> = _cacheSizeBytes.asStateFlow()

    private val _syncDiagnostics = MutableStateFlow(SyncDiagnostics())
    val syncDiagnostics: StateFlow<SyncDiagnostics> = _syncDiagnostics.asStateFlow()

    private val _guestUploadState = MutableStateFlow<GuestSongUploadState>(GuestSongUploadState.Idle)
    val guestUploadState: StateFlow<GuestSongUploadState> = _guestUploadState.asStateFlow()

    private val _selectedRadioCategory = MutableStateFlow(RadioCategory.BENGALI)
    val selectedRadioCategory: StateFlow<RadioCategory> = _selectedRadioCategory.asStateFlow()

    private val _radioSearchQuery = MutableStateFlow("")
    val radioSearchQuery: StateFlow<String> = _radioSearchQuery.asStateFlow()

    private val _radioCatalogState = MutableStateFlow<RadioCatalogState>(RadioCatalogState.Idle)
    val radioCatalogState: StateFlow<RadioCatalogState> = _radioCatalogState.asStateFlow()

    private val _pendingQrPayload = MutableStateFlow<QrJoinPayload?>(null)
    val pendingQrPayload: StateFlow<QrJoinPayload?> = _pendingQrPayload.asStateFlow()

    private var radioFetchJob: Job? = null
    private var qrJoinJob: Job? = null

    /**
     * Passive, non-intrusive ads (Anchored Adaptive Banner & In-Feed Native Cards):
     * Shown whenever internet is available on real devices, and collapsed cleanly to 0dp when offline.
     * Never blocks audio playback or local Wi-Fi party sync.
     */
    val isPassiveAdsEligible: StateFlow<Boolean> = onlineState.combine(playbackState) { online, _ ->
        online.isInternetAvailable && container.adManager.isRuntimeSupported
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = false
    )

    val isAdsEligible: StateFlow<Boolean> = combine(
        onlineState,
        playbackState,
        _partyRole
    ) { online, playback, role ->
        online.isInternetAvailable &&
            role == PartyRole.NONE &&
            !playback.isPlaying &&
            container.adManager.isRuntimeSupported
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = false
    )

    val isSetupAndInviteAdsEligible: StateFlow<Boolean> = combine(
        onlineState,
        playbackState,
        _partyRole
    ) { online, playback, role ->
        online.isInternetAvailable &&
            role != PartyRole.LISTENER &&
            !playback.isPlaying &&
            container.adManager.isRuntimeSupported
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = false
    )

    init {
        wireGuestClientCallbacks()
        wireWifiDirectCallbacks()
        wireGuestTrackShareCallback()
        observeHotspotUpdatesForActiveRoom()
        wirePlayerTrackEnd()
        startDiagnosticsTicker()
        observeAdIsolationContext()
        refreshCacheSize()
    }

    private fun wireGuestTrackShareCallback() {
        container.hostPartyServer.setOnGuestTrackReceivedListener { track, senderName ->
            showMessage("Song received from $senderName: ${track.title}")
        }
    }

    private fun observeHotspotUpdatesForActiveRoom() {
        viewModelScope.launch {
            container.hotspotManager.state.collect { hs ->
                val current = _activeHostRoom.value ?: return@collect
                if (_partyRole.value != PartyRole.HOST) return@collect

                val newSsid = hs.ssid.ifBlank { current.hotspotSsid }
                val newPass = hs.passphrase.ifBlank { current.hotspotPassword }
                val newSec = if (hs.isLocalOnlyHotspotActive) hs.securityType else current.hotspotSecurityType
                val candidateIp = hs.localNetwork.ipAddress
                val newIp = if (
                    candidateIp.isNotBlank() &&
                    candidateIp != "127.0.0.1" &&
                    (hs.isLocalOnlyHotspotActive || hs.localNetwork.isHotspotInterface || current.hostIp == "127.0.0.1")
                ) {
                    candidateIp
                } else {
                    current.hostIp
                }

                val allLocalIps = container.hotspotManager.detectAllLocalIpv4Addresses()
                val newSecondaryIp = allLocalIps.firstOrNull { it != newIp }.orEmpty()

                if (newSsid != current.hotspotSsid ||
                    newPass != current.hotspotPassword ||
                    newSec != current.hotspotSecurityType ||
                    newIp != current.hostIp ||
                    newSecondaryIp != current.secondaryHostIp
                ) {
                    val updated = current.copy(
                        hostIp = newIp,
                        secondaryHostIp = newSecondaryIp,
                        hotspotSsid = newSsid,
                        hotspotPassword = newPass,
                        hotspotSecurityType = newSec
                    )
                    _activeHostRoom.value = updated
                    container.hostPartyServer.updateRoomMetadata(updated)
                    if (container.wifiDirectManager.hasRequiredPermission()) {
                        container.wifiDirectManager.advertiseSyncPartyRoom(updated)
                    }
                }
            }
        }
    }

    private fun wireWifiDirectCallbacks() {
        container.wifiDirectManager.setCallbacks(
            onGroupOwnerReady = { hostIp, ssid, passphrase ->
                container.hotspotManager.refreshNetworkInterface()
                val current = _activeHostRoom.value
                if (current != null) {
                    val updated = current.copy(
                        hostIp = hostIp.ifBlank { current.hostIp },
                        hotspotSsid = ssid.ifBlank { current.hotspotSsid },
                        hotspotPassword = passphrase.ifBlank { current.hotspotPassword }
                    )
                    _activeHostRoom.value = updated
                    container.hostPartyServer.updateRoomMetadata(updated)
                    container.wifiDirectManager.advertiseSyncPartyRoom(updated)
                }
                showMessage("Wi-Fi Direct Group ready at $hostIp (no router needed)")
            },
            onPeerConnected = { groupOwnerIp, connectedPeer ->
                container.discoveryManager.startListening()
                val roomCode = connectedPeer?.partyRoomCode
                if (!roomCode.isNullOrBlank()) {
                    showMessage("Wi-Fi Direct linked — Joining ${connectedPeer.partyRoomName ?: "SyncParty"}…")
                    joinPartyManual(
                        hostIp = groupOwnerIp,
                        roomCode = roomCode,
                        controlPort = connectedPeer.controlPort ?: PartyProtocol.DEFAULT_CONTROL_PORT
                    )
                } else {
                    showMessage("Connected via Wi-Fi Direct ($groupOwnerIp). Select room or enter 6-digit code.")
                }
            }
        )
    }

    private fun wireGuestClientCallbacks() {
        container.guestPartyClient.setOnMessageReceived { msg, connected ->
            container.clientAudioReceiver.onMessageReceived(msg, connected) { bufferPct, posMs, driftMs, isReady ->
                container.guestPartyClient.sendTelemetry(bufferPct, posMs, driftMs, isReady)
            }
        }
        container.guestPartyClient.setCallbacks(
            onSync = { cmd ->
                container.playerEngine.applyRemoteSyncCommand(cmd) { bufferPct, posMs, driftMs, isReady ->
                    container.guestPartyClient.sendTelemetry(bufferPct, posMs, driftMs, isReady)
                }
            },
            onMasterVolume = { vol ->
                container.playerEngine.setLocalSpeakerVolume(vol)
            },
            onStop = {
                container.playerEngine.stopAndClear()
            }
        )
    }

    private fun wirePlayerTrackEnd() {
        container.playerEngine.setOnTrackEnded {
            if (_partyRole.value == PartyRole.HOST || _partyRole.value == PartyRole.NONE) {
                val state = playbackState.value
                when (state.repeatMode) {
                    RepeatMode.ONE -> {
                        state.currentTrack?.let { playHostTrack(it, state.queue) }
                    }
                    RepeatMode.ALL, RepeatMode.OFF -> {
                        skipNext(wrapAtEnd = state.repeatMode == RepeatMode.ALL)
                    }
                }
            }
        }
    }

    private fun observeAdIsolationContext() {
        viewModelScope.launch {
            combine(playbackState, _partyRole, onlineState) { playback, role, online ->
                val suppressFullScreen = role != PartyRole.NONE || playback.isPlaying
                val hasInternet = online.isInternetAvailable
                suppressFullScreen to hasInternet
            }.collect { (suppressFullScreen, hasInternet) ->
                // When offline, isolate SDK completely; when online, suppress ONLY intrusive full-screen ads during music/party
                container.adManager.setOfflinePartyModeState(!hasInternet)
                container.adManager.setFullScreenAdsSuppressed(suppressFullScreen)
                if (hasInternet && container.adManager.isRuntimeSupported) {
                    container.adManager.initializeIfAllowed {
                        container.adManager.loadNativeAd()
                        if (!suppressFullScreen) {
                            container.adManager.loadInterstitialAd()
                            container.adManager.loadAppOpenAd()
                        }
                    }
                }
            }
        }
    }

    private fun startDiagnosticsTicker() {
        viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                val role = _partyRole.value
                val playback = playbackState.value
                val guestState = guestConnectionState.value
                val health = networkHealth.value
                val clock = container.clockSyncEngine

                val stateLabel = when (role) {
                    PartyRole.HOST -> "Hosting Room ${_activeHostRoom.value?.roomCode ?: ""}"
                    PartyRole.LISTENER -> when (guestState) {
                        is GuestConnectionState.Connected -> "Synced to ${guestState.hostName}"
                        is GuestConnectionState.Connecting -> "Connecting to ${guestState.hostIp}…"
                        is GuestConnectionState.WaitingApproval -> "Waiting for Host approval…"
                        is GuestConnectionState.Error -> guestState.message
                        GuestConnectionState.Disconnected -> "Disconnected"
                    }
                    PartyRole.NONE -> "Standby — Offline Local Mode"
                }

                _syncDiagnostics.value = SyncDiagnostics(
                    role = role,
                    hostPlaybackPositionMs = if (role == PartyRole.HOST) playback.positionMs
                    else playback.positionMs + container.playerEngine.latestDriftMs,
                    clientPlaybackPositionMs = playback.positionMs,
                    clockOffsetMs = if (role == PartyRole.LISTENER) clock.estimatedOffsetMs else 0L,
                    networkLatencyRttMs = if (role == PartyRole.LISTENER) clock.medianRttMs
                    else connectedDevices.value.map { it.rttMs }.average().takeIf { !it.isNaN() }?.toLong() ?: 0L,
                    jitterMs = clock.jitterMs,
                    bufferLevelPercent = container.playerEngine.currentBufferPercent,
                    estimatedSyncErrorMs = container.playerEngine.latestDriftMs,
                    driftCorrectionsApplied = container.playerEngine.driftCorrectionsApplied,
                    packetsSent = container.hostPartyServer.packetsSentCount,
                    packetsReceived = container.guestPartyClient.packetsReceivedCount,
                    activeStreamBitrateKbps = health.estimatedBandwidthKbps,
                    connectionStateText = stateLabel
                )
            }
        }
    }

    fun clearBannerMessage() {
        _userBannerMessage.value = null
    }

    fun showMessage(message: String) {
        _userBannerMessage.value = message
    }

    // --- Onboarding & Settings ---
    fun completeOnboarding() {
        viewModelScope.launch {
            container.settingsRepository.setOnboardingCompleted(true)
        }
    }

    fun updateThemeMode(mode: ThemeMode) = viewModelScope.launch {
        container.settingsRepository.setThemeMode(mode)
    }

    fun updateAudioQuality(quality: AudioQuality) = viewModelScope.launch {
        container.settingsRepository.setAudioQuality(quality)
    }

    fun updateConnectionMethod(method: ConnectionMethod) = viewModelScope.launch {
        container.settingsRepository.setConnectionMethod(method)
    }

    fun updateDeviceName(name: String) = viewModelScope.launch {
        container.settingsRepository.setDeviceName(name)
    }

    fun updateAutoReconnect(enabled: Boolean) = viewModelScope.launch {
        container.settingsRepository.setAutoReconnect(enabled)
    }

    fun updateBackgroundPlayback(enabled: Boolean) = viewModelScope.launch {
        container.settingsRepository.setBackgroundPlayback(enabled)
    }

    fun updateAudioBufferMs(ms: Int) = viewModelScope.launch {
        container.settingsRepository.setAudioBufferMs(ms)
    }

    fun updateNotificationsEnabled(enabled: Boolean) = viewModelScope.launch {
        container.settingsRepository.setNotificationsEnabled(enabled)
    }

    fun refreshCacheSize() = viewModelScope.launch {
        _cacheSizeBytes.value = container.musicLibraryRepository.getLocalCacheSizeBytes()
    }

    fun clearLocalCache() = viewModelScope.launch {
        val freed = container.musicLibraryRepository.clearLocalCache()
        _cacheSizeBytes.value = container.musicLibraryRepository.getLocalCacheSizeBytes()
        showMessage("Cleared ${freed / 1024} KB of temporary local cache.")
    }

    // --- Hotspot & Discovery ---
    fun refreshNetworkInterface() {
        container.hotspotManager.refreshNetworkInterface()
    }

    fun startLocalHotspot() {
        ensureHostHotspotOrWifiDirectActive(silentIfAlreadyActive = false)
    }

    /**
     * Automatically activates Local-Only Hotspot once permission is granted, and seamlessly
     * falls back to creating a Wi-Fi Direct Group Owner AP (DIRECT-xx + Password + 192.168.49.1)
     * if Local-Only Hotspot is unavailable on this device/OEM.
     */
    fun ensureHostHotspotOrWifiDirectActive(silentIfAlreadyActive: Boolean = true) {
        val net = container.hotspotManager.refreshNetworkInterface()
        val hs = hotspotState.value
        val p2p = wifiDirectState.value

        if (hs.isStarting) return

        if (hs.isLocalOnlyHotspotActive || (p2p.isGroupFormed && p2p.isGroupOwner)) {
            if (!silentIfAlreadyActive) {
                val activeName = hs.ssid.ifBlank { p2p.groupNetworkName }
                showMessage("Hotspot / Wi-Fi Direct already active ($activeName)")
            }
            return
        }

        // If phone's System Personal Hotspot is already ON, use it directly
        if (net.isHotspotInterface && net.ipAddress != "127.0.0.1") {
            if (!silentIfAlreadyActive) {
                showMessage("Phone Hotspot active at ${net.ipAddress}")
            }
            return
        }

        if (!container.hotspotManager.hasLocalHotspotPermission()) {
            if (!silentIfAlreadyActive) {
                showMessage("Allow Nearby Wi-Fi / Location permission first to turn ON Hotspot.")
            }
            return
        }

        container.hotspotManager.startLocalOnlyHotspot(
            onStarted = { ssid, _ ->
                showMessage("Local Hotspot ON: $ssid")
            },
            onError = { hotspotErr ->
                // If System Hotspot is already ON (ERROR_INCOMPATIBLE_MODE), keep using it
                val refreshed = container.hotspotManager.refreshNetworkInterface()
                if (refreshed.isHotspotInterface && refreshed.ipAddress != "127.0.0.1") {
                    showMessage("Using active Phone Hotspot (${refreshed.ipAddress})")
                    return@startLocalOnlyHotspot
                }
                // Automatic fallback: Wi-Fi Direct Group Owner AP works whenever Wi-Fi is ON
                if (container.hotspotManager.queryWifiEnabled() &&
                    container.wifiDirectManager.isWifiDirectSupported() &&
                    container.wifiDirectManager.hasRequiredPermission()
                ) {
                    container.wifiDirectManager.createHostGroup(
                        room = _activeHostRoom.value,
                        onCreated = {
                            showMessage("Wi-Fi Direct Hotspot ON — ready for 1-tap QR join!")
                        },
                        onError = {
                            showMessage(hotspotErr)
                        }
                    )
                } else {
                    showMessage(hotspotErr)
                }
            }
        )
    }

    fun stopLocalHotspot() {
        container.hotspotManager.stopLocalOnlyHotspot()
        showMessage("Local-Only Hotspot stopped.")
    }

    fun startDiscoveryScan() {
        container.discoveryManager.startListening()
        if (container.wifiDirectManager.hasRequiredPermission()) {
            container.wifiDirectManager.startPeerDiscovery()
        }
    }

    fun stopDiscoveryScan() {
        container.discoveryManager.stopListening()
        container.wifiDirectManager.stopPeerDiscovery()
    }

    fun startWifiDirectDiscovery() {
        container.wifiDirectManager.startPeerDiscovery(
            onError = { err -> showMessage(err) }
        )
    }

    fun stopWifiDirectDiscovery() {
        container.wifiDirectManager.stopPeerDiscovery()
    }

    fun connectToWifiDirectPeer(peer: WifiDirectPeer) {
        container.wifiDirectManager.connectToPeer(
            peer = peer,
            onInitiated = {
                showMessage("Connecting to ${peer.partyRoomName ?: peer.deviceName} via Wi-Fi Direct…")
            },
            onError = { err -> showMessage(err) }
        )
    }

    fun startWifiDirectHostGroup() {
        container.wifiDirectManager.createHostGroup(
            room = _activeHostRoom.value,
            onCreated = {
                showMessage("Starting Wi-Fi Direct Group (no router required)…")
            },
            onError = { err -> showMessage(err) }
        )
    }

    fun stopWifiDirectGroup() {
        container.wifiDirectManager.disconnectAndRemoveGroup()
        showMessage("Wi-Fi Direct Group stopped.")
    }

    // --- Host Party Lifecycle ---
    fun createPartyRoom(
        roomName: String,
        requireApproval: Boolean,
        customRoomCode: String? = null,
        customHotspotSsid: String = "",
        customHotspotPassword: String = ""
    ): Boolean {
        leaveOrCloseParty()

        val netInfo = container.hotspotManager.refreshNetworkInterface()
        val hs = hotspotState.value
        val p2p = wifiDirectState.value
        val effectiveIp = if (p2p.isGroupFormed && p2p.isGroupOwner && p2p.groupOwnerIp.isNotBlank()) {
            p2p.groupOwnerIp
        } else {
            netInfo.ipAddress
        }
        val allLocalIps = container.hotspotManager.detectAllLocalIpv4Addresses()
        val secondaryIp = allLocalIps.firstOrNull { it != effectiveIp }.orEmpty()
        val effectiveSsid = customHotspotSsid.trim().ifBlank { hs.ssid.ifBlank { p2p.groupNetworkName } }
        val effectivePass = customHotspotPassword.ifBlank { hs.passphrase.ifBlank { p2p.groupPassphrase } }
        val code = customRoomCode?.takeIf { PartyProtocol.isValidRoomCode(it) }
            ?: PartyProtocol.generateRoomCode()
        val roomDraft = PartyRoom(
            roomCode = code,
            roomName = roomName.trim().ifBlank { "${settings.value.deviceName}'s Party" },
            hostName = settings.value.deviceName,
            hostIp = effectiveIp,
            secondaryHostIp = secondaryIp,
            controlPort = PartyProtocol.DEFAULT_CONTROL_PORT,
            streamPort = PartyProtocol.DEFAULT_STREAM_PORT,
            udpSyncPort = PartyProtocol.DEFAULT_UDP_SYNC_PORT,
            sessionToken = PartyProtocol.generateSessionToken(),
            hotspotSsid = effectiveSsid,
            hotspotPassword = effectivePass,
            hotspotSecurityType = hs.securityType,
            requireApproval = requireApproval
        )

        val result = container.hostPartyServer.start(roomDraft)
        return result.fold(
            onSuccess = { startedRoom ->
                _activeHostRoom.value = startedRoom
                _partyRole.value = PartyRole.HOST
                container.playerEngine.acquirePartyPowerLocks()
                container.discoveryManager.startBroadcasting(
                    roomProvider = { _activeHostRoom.value },
                    clientCountProvider = { connectedDevices.value.size }
                )
                if (container.wifiDirectManager.hasRequiredPermission()) {
                    container.wifiDirectManager.advertiseSyncPartyRoom(startedRoom)
                }
                // Auto-launch Local-Only Hotspot (with automatic Wi-Fi Direct AP fallback)
                if (effectiveSsid.isBlank() &&
                    !hs.isLocalOnlyHotspotActive &&
                    !(p2p.isGroupFormed && p2p.isGroupOwner) &&
                    container.hotspotManager.hasLocalHotspotPermission()
                ) {
                    ensureHostHotspotOrWifiDirectActive(silentIfAlreadyActive = true)
                }
                viewModelScope.launch {
                    container.musicLibraryRepository.saveRecentParty(
                        roomCode = startedRoom.roomCode,
                        roomName = startedRoom.roomName,
                        hostIp = startedRoom.hostIp,
                        role = "HOST"
                    )
                }
                showMessage("Party Room ${startedRoom.roomCode} is live on ${startedRoom.hostIp}")
                true
            },
            onFailure = { err ->
                showMessage("Could not launch local party server: ${err.message}")
                false
            }
        )
    }

    fun approveDevice(deviceId: String) = container.hostPartyServer.approveDevice(deviceId)

    fun removeDevice(deviceId: String) = container.hostPartyServer.rejectOrRemoveDevice(deviceId)

    // --- Guest Join Lifecycle ---
    fun joinPartyManual(
        hostIp: String,
        roomCode: String,
        controlPort: Int = PartyProtocol.DEFAULT_CONTROL_PORT,
        sessionToken: String = "",
        keepQuickWifi: Boolean = false,
        fallbackHostIps: List<String> = emptyList()
    ) {
        val cleanIp = hostIp.trim()
        val cleanCode = roomCode.trim()
        if (!PartyProtocol.isValidRoomCode(cleanCode)) {
            showMessage("Please enter a valid 6-digit Room Code.")
            return
        }

        // Bind to active Wi-Fi/Hotspot network so sockets never leak over 4G/5G Mobile Data
        val activeWifiNet = container.hotspotManager.bindProcessToActiveWifi()
        val autoGatewayIp = container.hotspotManager.detectWifiGatewayIp(activeWifiNet)
        val mergedFallbacks = buildList {
            addAll(fallbackHostIps)
            if (!autoGatewayIp.isNullOrBlank()) add(autoGatewayIp)
        }.filter { it.isNotBlank() && it != cleanIp }.distinct()

        val effectivePrimaryIp = if (cleanIp.isNotBlank() && cleanIp != "127.0.0.1") {
            cleanIp
        } else {
            mergedFallbacks.firstOrNull().orEmpty()
        }

        if (effectivePrimaryIp.isBlank()) {
            showMessage("Host IP not found. Connect to the Host's Hotspot or Wi-Fi and enter the Host IP.")
            return
        }

        leaveOrCloseParty(releaseQuickWifi = !keepQuickWifi, clearPendingQr = false)
        container.hotspotManager.bindProcessToActiveWifi()
        container.playerEngine.acquirePartyPowerLocks()
        _partyRole.value = PartyRole.LISTENER
        container.guestPartyClient.connect(
            hostIp = effectivePrimaryIp,
            controlPort = controlPort,
            roomCode = cleanCode,
            sessionToken = sessionToken,
            deviceName = settings.value.deviceName,
            autoReconnect = settings.value.autoReconnect,
            fallbackHostIps = mergedFallbacks
        )
        viewModelScope.launch {
            container.musicLibraryRepository.saveRecentParty(
                roomCode = cleanCode,
                roomName = "Party $cleanCode",
                hostIp = effectivePrimaryIp,
                role = "LISTENER"
            )
        }
    }

    fun joinPartyFromDiscovered(party: DiscoveredParty) {
        joinPartyManual(
            hostIp = party.hostIp,
            roomCode = party.roomCode,
            controlPort = party.controlPort,
            sessionToken = ""
        )
    }

    private fun buildCandidateIpsForQr(parsed: QrJoinPayload, gatewayIp: String?): List<String> {
        val discoveredIp = discoveredParties.value
            .firstOrNull { it.roomCode == parsed.roomCode }
            ?.hostIp
        return listOfNotNull(
            discoveredIp,
            parsed.hostIp,
            parsed.secondaryHostIp,
            gatewayIp
        ).map { it.trim() }
            .filter { it.isNotBlank() && it != "127.0.0.1" && it != "0.0.0.0" }
            .distinct()
    }

    /**
     * 3-Stage Smart QR Auto-Join:
     * 1) Immediately probes all candidate Host IPs (including secondary home Wi-Fi IP, UDP discovered IP,
     *    and current Wi-Fi gateway IP) in parallel on the ALREADY-CONNECTED Wi-Fi (~30–850ms).
     *    If reachable -> joins instantly with ZERO Wi-Fi switching popup!
     * 2) If not reachable on current Wi-Fi and QR has a Hotspot SSID -> launches Android WifiNetworkSpecifier
     *    (Quick Wi-Fi 1-Tap Switch) with automatic WPA3->WPA2 fallback.
     * 3) If Quick Wi-Fi fails on a strict OEM phone -> runs one final current-Wi-Fi probe and keeps
     *    `pendingQrPayload` ready for 1-tap "Join on Current Wi-Fi" or automatic join upon returning
     *    from phone Wi-Fi Settings!
     */
    fun joinPartyFromQr(rawQrText: String): QrJoinPayload? {
        val parsed = QrCodeUtils.decodePayload(rawQrText)
        if (parsed == null) {
            showMessage("QR code is not a valid SyncParty room invite.")
            return null
        }

        _pendingQrPayload.value = parsed
        qrJoinJob?.cancel()
        qrJoinJob = viewModelScope.launch {
            container.hotspotManager.setQuickConnectProbing(parsed.roomName)
            val activeWifi = container.hotspotManager.bindProcessToActiveWifi()
            val currentGatewayIp = container.hotspotManager.detectWifiGatewayIp(activeWifi)
            val initialCandidates = buildCandidateIpsForQr(parsed, currentGatewayIp)

            // Stage 1: Fast parallel direct probe on current Wi-Fi (works when already on Host Hotspot OR same Wi-Fi router!)
            val reachableNow = GuestPartyClient.probeReachableHostIp(
                candidateIps = initialCandidates,
                port = parsed.controlPort,
                wifiNetwork = activeWifi,
                timeoutMs = 850
            )
            if (reachableNow != null) {
                container.hotspotManager.clearQuickConnectStatus()
                showMessage("Found ${parsed.roomName} on current Wi-Fi — Joining…")
                joinPartyManual(
                    hostIp = reachableNow,
                    roomCode = parsed.roomCode,
                    controlPort = parsed.controlPort,
                    sessionToken = parsed.sessionToken,
                    keepQuickWifi = false,
                    fallbackHostIps = initialCandidates.filter { it != reachableNow }
                )
                return@launch
            }

            // Stage 2: Not reachable on current Wi-Fi -> use Quick Wi-Fi (WifiNetworkSpecifier) if SSID is present
            if (parsed.ssid.isNotBlank()) {
                triggerQuickWifiSwitchForQr(parsed)
            } else {
                container.hotspotManager.clearQuickConnectStatus()
                val primary = initialCandidates.firstOrNull() ?: parsed.hostIp
                joinPartyManual(
                    hostIp = primary,
                    roomCode = parsed.roomCode,
                    controlPort = parsed.controlPort,
                    sessionToken = parsed.sessionToken,
                    fallbackHostIps = initialCandidates.filter { it != primary }
                )
            }
        }
        return parsed
    }

    private fun triggerQuickWifiSwitchForQr(parsed: QrJoinPayload) {
        showMessage("Tap Connect on the Wi-Fi popup to join ${parsed.ssid}…")
        container.hotspotManager.connectToHotspotWifi(
            ssid = parsed.ssid,
            passphrase = parsed.passphrase,
            securityType = parsed.securityType,
            roomName = parsed.roomName,
            onConnected = { gatewayIp ->
                showMessage("Connected to ${parsed.ssid} — Joining ${parsed.roomName}…")
                val candidates = buildList {
                    if (!gatewayIp.isNullOrBlank()) add(gatewayIp)
                    addAll(buildCandidateIpsForQr(parsed, gatewayIp))
                }.distinct()
                val primaryIp = candidates.firstOrNull() ?: parsed.hostIp
                joinPartyManual(
                    hostIp = primaryIp,
                    roomCode = parsed.roomCode,
                    controlPort = parsed.controlPort,
                    sessionToken = parsed.sessionToken,
                    keepQuickWifi = true,
                    fallbackHostIps = candidates.filter { it != primaryIp }
                )
            },
            onFailed = { err ->
                // Stage 3: Last-chance check on current Wi-Fi in case the phone is already on the Host's network
                viewModelScope.launch {
                    val activeWifi = container.hotspotManager.bindProcessToActiveWifi()
                    val gw = container.hotspotManager.detectWifiGatewayIp(activeWifi)
                    val candidates = buildCandidateIpsForQr(parsed, gw)
                    val reachable = GuestPartyClient.probeReachableHostIp(
                        candidateIps = candidates,
                        port = parsed.controlPort,
                        wifiNetwork = activeWifi,
                        timeoutMs = 700
                    )
                    if (reachable != null) {
                        container.hotspotManager.clearQuickConnectStatus()
                        showMessage("Connected via current Wi-Fi — Joining ${parsed.roomName}…")
                        joinPartyManual(
                            hostIp = reachable,
                            roomCode = parsed.roomCode,
                            controlPort = parsed.controlPort,
                            sessionToken = parsed.sessionToken,
                            keepQuickWifi = false,
                            fallbackHostIps = candidates.filter { it != reachable }
                        )
                    } else {
                        showMessage(err)
                    }
                }
            }
        )
    }

    /**
     * Retries joining the last scanned QR directly over the currently connected Wi-Fi / Hotspot.
     * Also invoked automatically on JoinPartyScreen ON_RESUME when the user returns from Wi-Fi Settings!
     */
    fun retryPendingQrDirectJoin(silentIfUnreachable: Boolean = false) {
        val parsed = _pendingQrPayload.value ?: return
        if (guestConnectionState.value is GuestConnectionState.Connected ||
            guestConnectionState.value is GuestConnectionState.Connecting
        ) {
            return
        }
        qrJoinJob?.cancel()
        qrJoinJob = viewModelScope.launch {
            val activeWifi = container.hotspotManager.bindProcessToActiveWifi()
            val gw = container.hotspotManager.detectWifiGatewayIp(activeWifi)
            val candidates = buildCandidateIpsForQr(parsed, gw)
            val reachable = GuestPartyClient.probeReachableHostIp(
                candidateIps = candidates,
                port = parsed.controlPort,
                wifiNetwork = activeWifi,
                timeoutMs = 950
            )
            if (reachable != null) {
                container.hotspotManager.clearQuickConnectStatus()
                showMessage("Host detected on Wi-Fi — Joining ${parsed.roomName}…")
                joinPartyManual(
                    hostIp = reachable,
                    roomCode = parsed.roomCode,
                    controlPort = parsed.controlPort,
                    sessionToken = parsed.sessionToken,
                    keepQuickWifi = false,
                    fallbackHostIps = candidates.filter { it != reachable }
                )
            } else if (!silentIfUnreachable) {
                container.hotspotManager.clearQuickConnectStatus()
                val primary = candidates.firstOrNull() ?: parsed.hostIp
                joinPartyManual(
                    hostIp = primary,
                    roomCode = parsed.roomCode,
                    controlPort = parsed.controlPort,
                    sessionToken = parsed.sessionToken,
                    keepQuickWifi = false,
                    fallbackHostIps = candidates.filter { it != primary }
                )
            }
        }
    }

    fun retryPendingQrQuickWifi() {
        val parsed = _pendingQrPayload.value ?: return
        if (parsed.ssid.isNotBlank()) {
            triggerQuickWifiSwitchForQr(parsed)
        } else {
            retryPendingQrDirectJoin(silentIfUnreachable = false)
        }
    }

    fun leaveOrCloseParty(releaseQuickWifi: Boolean = true, clearPendingQr: Boolean = true) {
        qrJoinJob?.cancel()
        qrJoinJob = null
        if (clearPendingQr) {
            _pendingQrPayload.value = null
        }
        container.discoveryManager.stopBroadcasting()
        container.wifiDirectManager.stopAdvertisingService()
        container.hostPartyServer.stop()
        container.guestPartyClient.disconnect()
        if (releaseQuickWifi) {
            container.hotspotManager.disconnectQuickWifi()
        }
        container.playerEngine.stopAndClear()
        container.playerEngine.clearGuestTrackCache()
        container.playerEngine.releasePartyPowerLocks()
        _activeHostRoom.value = null
        _partyRole.value = PartyRole.NONE
        _guestUploadState.value = GuestSongUploadState.Idle
        container.adManager.setOfflinePartyModeState(false)
        refreshCacheSize()
    }

    fun uploadSongToHost(uri: Uri) {
        val connected = guestConnectionState.value as? GuestConnectionState.Connected
        if (connected == null) {
            showMessage("Join a Party Room first before sending a song.")
            return
        }
        if (_guestUploadState.value is GuestSongUploadState.Uploading) {
            showMessage("Already sending a song to Host…")
            return
        }
        viewModelScope.launch {
            val wifiNet = container.hotspotManager.bindProcessToActiveWifi()
            val result = GuestSongShareUploader.uploadSongToHost(
                context = container.appContext,
                uri = uri,
                connection = connected,
                senderName = settings.value.deviceName,
                wifiNetwork = wifiNet,
                onProgress = { title, progress ->
                    _guestUploadState.value = GuestSongUploadState.Uploading(title, progress)
                }
            )
            result.fold(
                onSuccess = { title ->
                    _guestUploadState.value = GuestSongUploadState.Uploaded(title)
                    showMessage("Sent '$title' to Host! Host can now play it for everyone.")
                },
                onFailure = { err ->
                    val msg = err.message ?: "Could not send song to Host."
                    _guestUploadState.value = GuestSongUploadState.Failed(msg)
                    showMessage(msg)
                }
            )
        }
    }

    fun resetGuestUploadState() {
        _guestUploadState.value = GuestSongUploadState.Idle
    }

    fun playSharedGuestTrack(track: Track) {
        val queue = sharedGuestTracks.value + allTracks.value
        playHostTrack(track, queue)
    }

    // --- Local Music Library & Playlists ---
    fun importAudioUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val count = container.musicLibraryRepository.importDocumentUris(uris)
            if (count > 0) {
                showMessage("Imported $count audio track(s) into Local Library.")
            } else {
                showMessage("Selected file(s) could not be read as supported audio.")
            }
        }
    }

    fun scanMediaStoreAudio() {
        viewModelScope.launch {
            val count = container.musicLibraryRepository.scanDeviceMediaStore()
            if (count > 0) {
                showMessage("Indexed $count local audio file(s) from device storage.")
            } else {
                showMessage("No music files found in MediaStore. Use 'Add Audio Files' to pick MP3/M4A/WAV directly.")
            }
        }
    }

    fun removeTrack(trackId: String) = viewModelScope.launch {
        container.musicLibraryRepository.removeTrack(trackId)
    }

    fun createPlaylist(name: String, description: String) {
        if (name.isBlank()) {
            showMessage("Enter a playlist name.")
            return
        }
        viewModelScope.launch {
            container.musicLibraryRepository.createPlaylist(name, description)
            showMessage("Playlist '$name' created.")
        }
    }

    fun deletePlaylist(playlistId: Long) = viewModelScope.launch {
        container.musicLibraryRepository.deletePlaylist(playlistId)
    }

    fun addTrackToPlaylist(playlistId: Long, trackId: String) = viewModelScope.launch {
        container.musicLibraryRepository.addTrackToPlaylist(playlistId, trackId)
        showMessage("Added track to playlist.")
    }

    fun removeTrackFromPlaylist(playlistId: Long, trackId: String) = viewModelScope.launch {
        container.musicLibraryRepository.removeTrackFromPlaylist(playlistId, trackId)
    }

    fun observePlaylistTracks(playlistId: Long): Flow<List<Track>> =
        container.musicLibraryRepository.observePlaylistTracks(playlistId)

    // --- Authoritative Host Playback Controls ---
    fun playHostTrack(track: Track, queue: List<Track> = allTracks.value) {
        if (_partyRole.value == PartyRole.LISTENER) {
            showMessage("Host controls playback in Listener Mode.")
            return
        }
        val effectiveQueue = if (queue.any { it.id == track.id }) queue else listOf(track) + queue
        val index = effectiveQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        val leadMs = settings.value.audioBufferMs.toLong()

        if (!track.id.startsWith("radio_")) {
            viewModelScope.launch {
                container.musicLibraryRepository.markTrackPlayed(track.id)
            }
        }

        val hostPlaybackUriOverride = if (_partyRole.value == PartyRole.HOST) {
            container.hostPartyServer.prepareTrackForHostPlayback(track)
        } else {
            null
        }

        container.playerEngine.playHostTrack(
            track = track,
            queue = effectiveQueue,
            queueIndex = index,
            scheduleLeadMs = leadMs,
            playbackUriOverride = hostPlaybackUriOverride
        ) { anchorPos, scheduledHostTime, isPlaying ->
            if (_partyRole.value == PartyRole.HOST) {
                container.hostPartyServer.updateActiveTrackAndBroadcastSync(
                    track = track,
                    anchorTrackPosMs = anchorPos,
                    scheduledHostTimeMs = scheduledHostTime,
                    isPlaying = isPlaying
                )
            }
        }

        // After current track finishes initial burst, notify Guests to pre-cache the next queue track
        if (_partyRole.value == PartyRole.HOST && effectiveQueue.size > 1 && !track.id.startsWith("radio_")) {
            val nextTrack = effectiveQueue[(index + 1) % effectiveQueue.size]
            if (nextTrack.id != track.id && !nextTrack.id.startsWith("radio_")) {
                viewModelScope.launch {
                    delay(2_500L)
                    if (_partyRole.value == PartyRole.HOST && playbackState.value.currentTrack?.id == track.id) {
                        container.hostPartyServer.registerUpcomingTrackAndBroadcastPrefetch(nextTrack)
                    }
                }
            }
        }
    }

    fun toggleHostPlayPause() {
        if (_partyRole.value == PartyRole.LISTENER) return
        val currentTrack = playbackState.value.currentTrack ?: run {
            val fallbackQueue = sharedGuestTracks.value + allTracks.value
            fallbackQueue.firstOrNull()?.let { playHostTrack(it, fallbackQueue) }
            return
        }
        container.playerEngine.toggleHostPlayPause(
            scheduleLeadMs = settings.value.audioBufferMs.toLong().coerceAtMost(450L)
        ) { anchorPos, scheduledHostTime, isPlaying ->
            if (_partyRole.value == PartyRole.HOST) {
                container.hostPartyServer.updateActiveTrackAndBroadcastSync(
                    track = currentTrack,
                    anchorTrackPosMs = anchorPos,
                    scheduledHostTimeMs = scheduledHostTime,
                    isPlaying = isPlaying
                )
            }
        }
    }

    fun seekHostTo(positionMs: Long) {
        if (_partyRole.value == PartyRole.LISTENER) return
        val currentTrack = playbackState.value.currentTrack ?: return
        container.playerEngine.seekHostTo(
            positionMs = positionMs,
            scheduleLeadMs = 350L
        ) { anchorPos, scheduledHostTime, isPlaying ->
            if (_partyRole.value == PartyRole.HOST) {
                container.hostPartyServer.updateActiveTrackAndBroadcastSync(
                    track = currentTrack,
                    anchorTrackPosMs = anchorPos,
                    scheduledHostTimeMs = scheduledHostTime,
                    isPlaying = isPlaying
                )
            }
        }
    }

    fun skipNext(wrapAtEnd: Boolean = true) {
        if (_partyRole.value == PartyRole.LISTENER) return
        val state = playbackState.value
        val queue = state.queue.ifEmpty { sharedGuestTracks.value + allTracks.value }
        if (queue.isEmpty()) return

        val nextIdx = if (state.shuffleEnabled && queue.size > 1) {
            queue.indices.filter { it != state.queueIndex }.random()
        } else {
            val candidate = state.queueIndex + 1
            if (candidate < queue.size) candidate else if (wrapAtEnd) 0 else return
        }
        playHostTrack(queue[nextIdx], queue)
    }

    fun skipPrevious() {
        if (_partyRole.value == PartyRole.LISTENER) return
        val state = playbackState.value
        val queue = state.queue.ifEmpty { sharedGuestTracks.value + allTracks.value }
        if (queue.isEmpty()) return

        if (state.positionMs > 4000L) {
            seekHostTo(0L)
            return
        }
        val prevIdx = if (state.queueIndex > 0) state.queueIndex - 1 else queue.lastIndex
        playHostTrack(queue[prevIdx], queue)
    }

    fun toggleShuffle() = container.playerEngine.toggleShuffle()

    fun cycleRepeatMode() = container.playerEngine.cycleRepeatMode()

    fun setLocalVolume(normalized: Float) = container.playerEngine.setLocalSpeakerVolume(normalized)

    fun setMasterVolume(normalized: Float) {
        container.playerEngine.setLocalSpeakerVolume(normalized)
        if (_partyRole.value == PartyRole.HOST) {
            container.hostPartyServer.broadcastMasterVolume(normalized)
        }
    }

    fun forceGuestResync() {
        container.playerEngine.forceGuestResync()
        showMessage("Re-synchronized to Host monotonic timeline.")
    }

    // --- Free Live Online Radio & Isolated Ads ---
    fun updateRadioSearchQuery(query: String) {
        _radioSearchQuery.value = query
    }

    fun loadRadioCategory(category: RadioCategory = _selectedRadioCategory.value) {
        _selectedRadioCategory.value = category
        _radioSearchQuery.value = ""
        radioFetchJob?.cancel()
        radioFetchJob = viewModelScope.launch {
            _radioCatalogState.value = RadioCatalogState.Loading
            container.onlineMusicManager.refreshConnectivity()
            val result = RadioBrowserRepository.fetchStationsByCategory(category)
            _radioCatalogState.value = result.fold(
                onSuccess = { RadioCatalogState.Loaded(it) },
                onFailure = { err ->
                    RadioCatalogState.Error(
                        err.message ?: "Could not load live radio stations. Check internet connection."
                    )
                }
            )
        }
    }

    fun searchRadioStations(query: String = _radioSearchQuery.value) {
        val trimmed = query.trim()
        _radioSearchQuery.value = trimmed
        if (trimmed.isEmpty()) {
            loadRadioCategory(_selectedRadioCategory.value)
            return
        }
        radioFetchJob?.cancel()
        radioFetchJob = viewModelScope.launch {
            _radioCatalogState.value = RadioCatalogState.Loading
            container.onlineMusicManager.refreshConnectivity()
            val result = RadioBrowserRepository.searchStations(trimmed)
            _radioCatalogState.value = result.fold(
                onSuccess = { RadioCatalogState.Loaded(it) },
                onFailure = { err ->
                    RadioCatalogState.Error(
                        err.message ?: "Radio search failed. Check internet connection."
                    )
                }
            )
        }
    }

    fun playRadioStation(station: RadioStation) {
        if (_partyRole.value == PartyRole.LISTENER) {
            showMessage("Only the Party Host can switch Live Radio stations.")
            return
        }
        val radioTrack = station.toPartyTrack()
        playHostTrack(radioTrack, listOf(radioTrack))
        val suffix = if (_partyRole.value == PartyRole.HOST) " (Live to Party)" else ""
        showMessage("Playing Radio: ${station.name}$suffix")
    }

    fun refreshOnlineStatus() {
        container.onlineMusicManager.refreshConnectivity()
        if (_radioCatalogState.value is RadioCatalogState.Idle || _radioCatalogState.value is RadioCatalogState.Error) {
            loadRadioCategory(_selectedRadioCategory.value)
        }
        if (isAdsEligible.value) {
            container.adManager.loadNativeAd()
            container.adManager.loadInterstitialAd()
        }
    }

    fun loadBannerAd() {
        container.adManager.loadBannerAd()
    }

    fun onBannerLoadResult(success: Boolean, errorMessage: String? = null) {
        container.adManager.onBannerLoadResult(success, errorMessage)
    }

    fun loadNativeAd(forceReload: Boolean = false) {
        container.adManager.loadNativeAd(forceReload = forceReload)
    }

    fun refreshNativeAdIfStale() {
        if (isPassiveAdsEligible.value) {
            container.adManager.refreshNativeAdIfStale()
        }
    }

    fun loadInterstitialAd() {
        container.adManager.loadInterstitialAd()
    }

    fun showInterstitialIfReady(
        activity: Activity?,
        bypassCooldown: Boolean = false,
        onComplete: () -> Unit = {}
    ): Boolean {
        return container.adManager.showInterstitialIfReady(
            activity = activity,
            bypassCooldown = bypassCooldown,
            onComplete = onComplete
        )
    }

    fun onNaturalBrowseTransition(activity: Activity?, onComplete: () -> Unit = {}) {
        refreshNativeAdIfStale()
        if (isAdsEligible.value) {
            container.adManager.showNaturalTransitionInterstitial(
                activity = activity,
                onComplete = onComplete
            )
        } else {
            onComplete()
        }
    }

    fun clearDiagnosticLogs() = DiagnosticLogger.clear()

    override fun onCleared() {
        super.onCleared()
        container.discoveryManager.stopListening()
        container.discoveryManager.stopBroadcasting()
        container.wifiDirectManager.release()
        container.hostPartyServer.stop()
        container.guestPartyClient.disconnect()
        container.hotspotManager.disconnectQuickWifi()
        container.hotspotManager.stopLocalOnlyHotspot()
        container.playerEngine.release()
        container.adManager.release()
    }

    companion object {
        fun factory(container: SyncPartyAppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return SyncPartyViewModel(container) as T
                }
            }
    }
}
