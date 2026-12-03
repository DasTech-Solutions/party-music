package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.SyncPartyAppContainer
import app.syncparty.dts.ads.manager.AdState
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
import com.example.network.client.GuestConnectionState
import com.example.network.hotspot.HotspotState
import com.example.network.protocol.PartyProtocol
import com.example.online.OnlineModuleState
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
    val discoveredParties: StateFlow<List<DiscoveredParty>> = container.discoveryManager.discoveredParties
    val connectedDevices: StateFlow<List<ConnectedDevice>> = container.hostPartyServer.connectedDevices
    val networkHealth: StateFlow<NetworkHealth> = container.hostPartyServer.networkHealth
    val guestConnectionState: StateFlow<GuestConnectionState> = container.guestPartyClient.connectionState
    val playbackState: StateFlow<PlaybackState> = container.playerEngine.playbackState
    val localVolume: StateFlow<Float> = container.playerEngine.localVolume
    val onlineState: StateFlow<OnlineModuleState> = container.onlineMusicManager.state
    val adState: StateFlow<AdState> = container.adManager.adState
    val diagnosticLogs: StateFlow<List<DiagnosticLogEntry>> = DiagnosticLogger.logs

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

    init {
        wireGuestClientCallbacks()
        wirePlayerTrackEnd()
        startDiagnosticsTicker()
        observeAdIsolationContext()
        refreshCacheSize()
    }

    private fun wireGuestClientCallbacks() {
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
            combine(playbackState, partyRole) { playback, role ->
                role != PartyRole.NONE || playback.isPlaying
            }.collect { partyBusy ->
                container.adManager.setOfflinePartyModeState(partyBusy)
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
        container.hotspotManager.startLocalOnlyHotspot(
            onStarted = { ssid, _ ->
                showMessage("Local-Only Hotspot started: $ssid")
            },
            onError = { err ->
                showMessage(err)
            }
        )
    }

    fun stopLocalHotspot() {
        container.hotspotManager.stopLocalOnlyHotspot()
        showMessage("Local-Only Hotspot stopped.")
    }

    fun startDiscoveryScan() {
        container.discoveryManager.startListening()
    }

    fun stopDiscoveryScan() {
        container.discoveryManager.stopListening()
    }

    // --- Host Party Lifecycle ---
    fun createPartyRoom(
        roomName: String,
        requireApproval: Boolean,
        customRoomCode: String? = null
    ): Boolean {
        leaveOrCloseParty()

        val netInfo = container.hotspotManager.refreshNetworkInterface()
        val hs = hotspotState.value
        val code = customRoomCode?.takeIf { PartyProtocol.isValidRoomCode(it) }
            ?: PartyProtocol.generateRoomCode()
        val roomDraft = PartyRoom(
            roomCode = code,
            roomName = roomName.trim().ifBlank { "${settings.value.deviceName}'s Party" },
            hostName = settings.value.deviceName,
            hostIp = netInfo.ipAddress,
            controlPort = PartyProtocol.DEFAULT_CONTROL_PORT,
            streamPort = PartyProtocol.DEFAULT_STREAM_PORT,
            udpSyncPort = PartyProtocol.DEFAULT_UDP_SYNC_PORT,
            sessionToken = PartyProtocol.generateSessionToken(),
            hotspotSsid = hs.ssid,
            hotspotPassword = hs.passphrase,
            requireApproval = requireApproval
        )

        val result = container.hostPartyServer.start(roomDraft)
        return result.fold(
            onSuccess = { startedRoom ->
                _activeHostRoom.value = startedRoom
                _partyRole.value = PartyRole.HOST
                container.discoveryManager.startBroadcasting(
                    roomProvider = { _activeHostRoom.value },
                    clientCountProvider = { connectedDevices.value.size }
                )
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
    fun joinPartyManual(hostIp: String, roomCode: String, controlPort: Int = PartyProtocol.DEFAULT_CONTROL_PORT, sessionToken: String = "") {
        val cleanIp = hostIp.trim()
        val cleanCode = roomCode.trim()
        if (!PartyProtocol.isValidRoomCode(cleanCode)) {
            showMessage("Please enter a valid 6-digit Room Code.")
            return
        }
        if (cleanIp.isBlank()) {
            showMessage("Please enter the Host's local IP address or select a discovered party.")
            return
        }

        leaveOrCloseParty()
        _partyRole.value = PartyRole.LISTENER
        container.guestPartyClient.connect(
            hostIp = cleanIp,
            controlPort = controlPort,
            roomCode = cleanCode,
            sessionToken = sessionToken,
            deviceName = settings.value.deviceName,
            autoReconnect = settings.value.autoReconnect
        )
        viewModelScope.launch {
            container.musicLibraryRepository.saveRecentParty(
                roomCode = cleanCode,
                roomName = "Party $cleanCode",
                hostIp = cleanIp,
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

    fun joinPartyFromQr(rawQrText: String): QrJoinPayload? {
        val parsed = QrCodeUtils.decodePayload(rawQrText)
        if (parsed == null) {
            showMessage("QR code is not a valid SyncParty room invite.")
            return null
        }
        joinPartyManual(
            hostIp = parsed.hostIp,
            roomCode = parsed.roomCode,
            controlPort = parsed.controlPort,
            sessionToken = parsed.sessionToken
        )
        return parsed
    }

    fun leaveOrCloseParty() {
        container.discoveryManager.stopBroadcasting()
        container.hostPartyServer.stop()
        container.guestPartyClient.disconnect()
        container.playerEngine.stopAndClear()
        _activeHostRoom.value = null
        _partyRole.value = PartyRole.NONE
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

        viewModelScope.launch {
            container.musicLibraryRepository.markTrackPlayed(track.id)
        }

        container.playerEngine.playHostTrack(
            track = track,
            queue = effectiveQueue,
            queueIndex = index,
            scheduleLeadMs = leadMs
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
    }

    fun toggleHostPlayPause() {
        if (_partyRole.value == PartyRole.LISTENER) return
        val currentTrack = playbackState.value.currentTrack ?: run {
            allTracks.value.firstOrNull()?.let { playHostTrack(it, allTracks.value) }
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
        val queue = state.queue.ifEmpty { allTracks.value }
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
        val queue = state.queue.ifEmpty { allTracks.value }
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

    // --- Online & Isolated Ads ---
    fun refreshOnlineStatus() = container.onlineMusicManager.refreshConnectivity()

    fun loadBannerAd() {
        container.adManager.loadBannerAd()
    }

    fun loadInterstitialAd() {
        container.adManager.loadInterstitialAd()
    }

    fun clearDiagnosticLogs() = DiagnosticLogger.clear()

    override fun onCleared() {
        super.onCleared()
        container.discoveryManager.stopListening()
        container.discoveryManager.stopBroadcasting()
        container.hostPartyServer.stop()
        container.guestPartyClient.disconnect()
        container.hotspotManager.stopLocalOnlyHotspot()
        container.playerEngine.release()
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
