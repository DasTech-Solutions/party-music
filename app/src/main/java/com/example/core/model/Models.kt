package com.example.core.model

enum class PartyRole {
    NONE,
    HOST,
    LISTENER
}

enum class ThemeMode(val label: String) {
    DARK("Midnight Dark"),
    LIGHT("Daylight"),
    SYSTEM("Follow System")
}

enum class AudioQuality(val label: String, val targetBitrateKbps: Int, val description: String) {
    HIGH("Studio High", 256, "Original source passthrough (best for 1–8 phones)"),
    BALANCED("Balanced Party", 160, "Adaptive Wi-Fi pacing (recommended)"),
    DATA_SAVER("Crowd Mode", 96, "Lower bandwidth footprint for larger groups")
}

enum class ConnectionMethod(val label: String) {
    WIFI_DIRECT("Wi-Fi Direct (P2P)"),
    LOCAL_HOTSPOT("Local-Only Hotspot"),
    MANUAL_HOTSPOT("Manual System Hotspot"),
    LOCAL_WIFI("Shared Local Wi-Fi")
}

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

enum class DeviceApprovalStatus {
    PENDING,
    APPROVED,
    REJECTED
}

enum class NetworkLoadLevel(val label: String) {
    OPTIMAL("Optimal"),
    MODERATE("Moderate Load"),
    HIGH("High Load"),
    OVERLOADED("Overloaded — Pausing Joins")
}

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val uriString: String,
    val mimeType: String = "audio/mpeg",
    val sizeBytes: Long = 0L,
    val artworkUri: String? = null,
    val addedAtMs: Long = System.currentTimeMillis()
)

data class Playlist(
    val id: Long = 0L,
    val name: String,
    val description: String = "",
    val trackCount: Int = 0,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class PartyRoom(
    val roomCode: String,
    val roomName: String,
    val hostName: String,
    val hostIp: String,
    val secondaryHostIp: String = "",
    val controlPort: Int,
    val streamPort: Int,
    val udpSyncPort: Int,
    val sessionToken: String,
    val hotspotSsid: String = "",
    val hotspotPassword: String = "",
    val hotspotSecurityType: String = "wpa2",
    val requireApproval: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class DiscoveredParty(
    val roomCode: String,
    val roomName: String,
    val hostName: String,
    val hostIp: String,
    val controlPort: Int,
    val streamPort: Int,
    val udpSyncPort: Int,
    val connectedCount: Int,
    val lastSeenMs: Long
)

data class ConnectedDevice(
    val deviceId: String,
    val deviceName: String,
    val ipAddress: String,
    val approvalStatus: DeviceApprovalStatus = DeviceApprovalStatus.APPROVED,
    val rttMs: Long = 0L,
    val clockOffsetMs: Long = 0L,
    val bufferPercent: Int = 0,
    val driftMs: Long = 0L,
    val isReady: Boolean = false,
    val connectedAtMs: Long = System.currentTimeMillis(),
    val lastHeartbeatMs: Long = System.currentTimeMillis()
)

data class PlaybackState(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    val scheduledStartHostTimeMs: Long = 0L,
    val playbackSpeed: Float = 1.0f
)

data class NetworkHealth(
    val localIp: String = "Unavailable",
    val networkInterfaceName: String = "None",
    val isHotspotActive: Boolean = false,
    val hotspotSsid: String = "",
    val hotspotPassphrase: String = "",
    val activeClientCount: Int = 0,
    val estimatedBandwidthKbps: Int = 0,
    val heapUsedMb: Int = 0,
    val heapMaxMb: Int = 0,
    val loadLevel: NetworkLoadLevel = NetworkLoadLevel.OPTIMAL,
    val capacityWarning: String? = null,
    val acceptingNewConnections: Boolean = true
)

data class SyncDiagnostics(
    val role: PartyRole = PartyRole.NONE,
    val hostPlaybackPositionMs: Long = 0L,
    val clientPlaybackPositionMs: Long = 0L,
    val clockOffsetMs: Long = 0L,
    val networkLatencyRttMs: Long = 0L,
    val jitterMs: Long = 0L,
    val bufferLevelPercent: Int = 0,
    val estimatedSyncErrorMs: Long = 0L,
    val driftCorrectionsApplied: Int = 0,
    val packetsSent: Long = 0L,
    val packetsReceived: Long = 0L,
    val activeStreamBitrateKbps: Int = 0,
    val connectionStateText: String = "Idle"
)

data class DiagnosticLogEntry(
    val timestampMs: Long = System.currentTimeMillis(),
    val tag: String,
    val level: String,
    val message: String
)

data class AppSettings(
    val onboardingCompleted: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val audioQuality: AudioQuality = AudioQuality.BALANCED,
    val preferredConnectionMethod: ConnectionMethod = ConnectionMethod.LOCAL_HOTSPOT,
    val deviceName: String = "SyncParty Phone",
    val autoReconnect: Boolean = true,
    val backgroundPlayback: Boolean = true,
    val audioBufferMs: Int = 450,
    val notificationsEnabled: Boolean = true
)

data class QrJoinPayload(
    val roomCode: String,
    val hostIp: String,
    val secondaryHostIp: String = "",
    val controlPort: Int,
    val streamPort: Int,
    val udpSyncPort: Int,
    val sessionToken: String,
    val ssid: String = "",
    val passphrase: String = "",
    val securityType: String = "wpa2",
    val roomName: String = ""
)

enum class WifiDirectPeerStatus(val label: String) {
    AVAILABLE("Available"),
    INVITED("Invited"),
    CONNECTED("Connected"),
    FAILED("Failed"),
    UNAVAILABLE("Unavailable")
}

data class WifiDirectPeer(
    val deviceAddress: String,
    val deviceName: String,
    val status: WifiDirectPeerStatus = WifiDirectPeerStatus.AVAILABLE,
    val isGroupOwner: Boolean = false,
    val primaryDeviceType: String = "",
    val partyRoomCode: String? = null,
    val partyRoomName: String? = null,
    val partyHostName: String? = null,
    val controlPort: Int? = null
) {
    val isSyncPartyHost: Boolean
        get() = !partyRoomCode.isNullOrBlank()
}

data class WifiDirectState(
    val isSupported: Boolean = true,
    val isP2pEnabled: Boolean = false,
    val isDiscovering: Boolean = false,
    val isAdvertisingService: Boolean = false,
    val isGroupFormed: Boolean = false,
    val isGroupOwner: Boolean = false,
    val groupOwnerIp: String = "",
    val groupNetworkName: String = "",
    val groupPassphrase: String = "",
    val connectedPeerAddress: String? = null,
    val connectedPeerName: String? = null,
    val peers: List<WifiDirectPeer> = emptyList(),
    val statusMessage: String = "Tap Scan to find nearby phones via Wi-Fi Direct (no router needed)"
)

