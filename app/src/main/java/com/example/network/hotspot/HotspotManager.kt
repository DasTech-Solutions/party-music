package com.example.network.hotspot

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.core.common.DiagnosticLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.atomic.AtomicBoolean

data class LocalNetworkInfo(
    val ipAddress: String,
    val interfaceName: String,
    val isHotspotInterface: Boolean
)

sealed class WifiQuickConnectState {
    data object Idle : WifiQuickConnectState()
    data class ProbingCurrentWifi(val roomName: String) : WifiQuickConnectState()
    data class RequestingWifi(val ssid: String, val roomName: String) : WifiQuickConnectState()
    data class Connected(val ssid: String) : WifiQuickConnectState()
    data class Failed(val message: String) : WifiQuickConnectState()
}

data class HotspotState(
    val isLocalOnlyHotspotActive: Boolean = false,
    val isStarting: Boolean = false,
    val isWifiEnabled: Boolean = false,
    val isBluetoothEnabled: Boolean = false,
    val ssid: String = "",
    val passphrase: String = "",
    val securityType: String = "wpa2",
    val statusMessage: String = "Ready — Start Local Hotspot or connect both phones to the same Wi-Fi/Hotspot",
    val lastErrorMessage: String? = null,
    val localNetwork: LocalNetworkInfo = LocalNetworkInfo("127.0.0.1", "Loopback", false)
)

class HotspotManager(private val context: Context) {

    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val connectivityManager = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val bluetoothManager = context.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val locationManager = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null
    private val isStartingHotspot = AtomicBoolean(false)
    private var hotspotStartWatchdog: Runnable? = null
    private var activeQuickWifiCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var activeQuickWifiNetwork: Network? = null

    private val _state = MutableStateFlow(
        HotspotState(
            isWifiEnabled = queryWifiEnabled(),
            isBluetoothEnabled = queryBluetoothEnabled(),
            localNetwork = detectLocalNetwork()
        )
    )
    val state: StateFlow<HotspotState> = _state.asStateFlow()

    private val _quickConnectState = MutableStateFlow<WifiQuickConnectState>(WifiQuickConnectState.Idle)
    val quickConnectState: StateFlow<WifiQuickConnectState> = _quickConnectState.asStateFlow()

    fun refreshNetworkInterface(): LocalNetworkInfo {
        val info = detectLocalNetwork(preferHotspot = hotspotReservation != null)
        val clearError = info.isHotspotInterface && info.ipAddress != "127.0.0.1"
        _state.value = _state.value.copy(
            isWifiEnabled = queryWifiEnabled(),
            isBluetoothEnabled = queryBluetoothEnabled(),
            lastErrorMessage = if (clearError) null else _state.value.lastErrorMessage,
            localNetwork = info
        )
        return info
    }

    fun hasLocalHotspotPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    fun isLocationServiceEnabled(): Boolean {
        return runCatching {
            val lm = locationManager ?: return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lm.isLocationEnabled
            } else {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
        }.getOrDefault(true)
    }

    fun isLocationEnabledForLegacyWifi(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return true
        return isLocationServiceEnabled()
    }

    fun queryWifiEnabled(): Boolean {
        return runCatching { wifiManager.isWifiEnabled }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun queryBluetoothEnabled(): Boolean {
        return runCatching {
            val adapter = bluetoothManager?.adapter ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                return adapter.isEnabled
            }
            adapter.isEnabled
        }.getOrDefault(false)
    }

    /**
     * Finds the active Wi-Fi Network (preferring any WifiNetworkSpecifier network), binds the
     * app process to it so TCP/UDP/ExoPlayer HTTP streams route over offline Wi-Fi/Hotspot
     * instead of leaking onto 4G/5G Mobile Data, and returns that Network.
     */
    @Suppress("DEPRECATION")
    fun bindProcessToActiveWifi(): Network? {
        val wifiNet = findActiveWifiNetwork()
        if (wifiNet != null) {
            runCatching { connectivityManager.bindProcessToNetwork(wifiNet) }
        }
        return wifiNet
    }

    @Suppress("DEPRECATION")
    fun findActiveWifiNetwork(): Network? {
        val quickNet = activeQuickWifiNetwork
        if (quickNet != null) {
            val caps = runCatching { connectivityManager.getNetworkCapabilities(quickNet) }.getOrNull()
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                return quickNet
            }
        }
        return runCatching {
            connectivityManager.allNetworks.firstOrNull { net ->
                val caps = connectivityManager.getNetworkCapabilities(net)
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun getCurrentConnectedSsid(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wifiNet = findActiveWifiNetwork()
            val caps = wifiNet?.let { runCatching { connectivityManager.getNetworkCapabilities(it) }.getOrNull() }
            val info = caps?.transportInfo as? WifiInfo
            val fromCaps = info?.ssid?.trim()?.removeSurrounding("\"")
            if (!fromCaps.isNullOrBlank() && !fromCaps.equals("<unknown ssid>", ignoreCase = true)) {
                return fromCaps
            }
        }
        val legacy = runCatching {
            wifiManager.connectionInfo?.ssid?.trim()?.removeSurrounding("\"")
        }.getOrNull()
        return legacy?.takeIf { it.isNotBlank() && !it.equals("<unknown ssid>", ignoreCase = true) }
    }

    fun setQuickConnectProbing(roomName: String) {
        _quickConnectState.value = WifiQuickConnectState.ProbingCurrentWifi(roomName)
    }

    fun clearQuickConnectStatus() {
        _quickConnectState.value = WifiQuickConnectState.Idle
    }

    /**
     * Extracts the IPv4 DHCP Gateway IP (which IS the Host phone's Hotspot AP IP when Guest is
     * connected to Host's Hotspot) from ConnectivityManager LinkProperties or WifiManager DhcpInfo.
     */
    @Suppress("DEPRECATION")
    fun detectWifiGatewayIp(network: Network? = findActiveWifiNetwork()): String? {
        if (network != null) {
            val lp = runCatching { connectivityManager.getLinkProperties(network) }.getOrNull()
            val fromRoutes = extractGatewayFromLinkProperties(lp)
            if (!fromRoutes.isNullOrBlank()) return fromRoutes
        }
        return runCatching {
            val gw = wifiManager.dhcpInfo?.gateway ?: 0
            if (gw == 0) {
                null
            } else {
                val ip = "${gw and 0xff}.${(gw shr 8) and 0xff}.${(gw shr 16) and 0xff}.${(gw shr 24) and 0xff}"
                ip.takeIf { it != "0.0.0.0" && it != "127.0.0.1" }
            }
        }.getOrNull()
    }

    private fun extractGatewayFromLinkProperties(lp: LinkProperties?): String? {
        if (lp == null) return null
        val routeGateway = lp.routes
            .mapNotNull { it.gateway as? Inet4Address }
            .mapNotNull { it.hostAddress }
            .firstOrNull { it != "0.0.0.0" && it != "127.0.0.1" }
        if (!routeGateway.isNullOrBlank()) return routeGateway

        // Fallback: if DHCP didn't populate a default gateway route (no-internet LocalOnlyHotspot),
        // derive the standard SoftAP .1 host IP from our assigned IPv4 subnet (e.g. 192.168.43.42 -> 192.168.43.1)
        val localIpv4 = lp.linkAddresses
            .mapNotNull { it.address as? Inet4Address }
            .mapNotNull { it.hostAddress }
            .firstOrNull { !it.startsWith("127.") }
        if (!localIpv4.isNullOrBlank()) {
            val parts = localIpv4.split('.')
            if (parts.size == 4 && parts[3] != "1") {
                return "${parts[0]}.${parts[1]}.${parts[2]}.1"
            }
        }
        return null
    }

    /**
     * QuickShare-style in-app Wi-Fi control:
     * - Android 10+ (API 29+): returns Settings.Panel.ACTION_WIFI to open the native in-app bottom sheet.
     * - Android 9 and below (API <= 28): directly toggles Wi-Fi state in-app without leaving SyncParty.
     */
    @Suppress("DEPRECATION")
    fun toggleOrCreateWifiPanelIntent(): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            val toggled = runCatching {
                val target = !wifiManager.isWifiEnabled
                wifiManager.isWifiEnabled = target
                _state.value = _state.value.copy(
                    isWifiEnabled = target,
                    statusMessage = if (target) "Wi-Fi enabled directly." else "Wi-Fi disabled."
                )
                true
            }.getOrDefault(false)
            if (toggled) null else createOpenWifiSettingsIntent()
        }
    }

    /**
     * Ensures Wi-Fi is ON without accidentally toggling it OFF:
     * - Already ON -> returns null immediately.
     * - Android 9 and below -> turns Wi-Fi ON directly in-app and returns null.
     * - Android 10+ -> returns Android's native in-app Settings.Panel.ACTION_WIFI bottom sheet.
     */
    @Suppress("DEPRECATION")
    fun ensureWifiEnabledOrPanelIntent(): Intent? {
        if (queryWifiEnabled()) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            val enabled = runCatching {
                wifiManager.isWifiEnabled = true
                _state.value = _state.value.copy(
                    isWifiEnabled = true,
                    statusMessage = "Wi-Fi turned ON automatically."
                )
                true
            }.getOrDefault(false)
            if (enabled) null else createOpenWifiSettingsIntent()
        }
    }

    fun needsLegacyLocationEnabled(): Boolean = !isLocationEnabledForLegacyWifi()

    fun createLocationSettingsIntent(): Intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)

    fun createBluetoothEnableIntent(): Intent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)

    fun requiresBluetoothConnectPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED

    /**
     * QuickShare / Nearby Share style 1-Tap Wi-Fi Join via Android WifiNetworkSpecifier API:
     * - Android 10+ (API 29+): Displays native in-app system dialog ("Connect to <SSID>? [Connect]")
     *   without leaving the app, waits for IPv4 LinkProperties, binds the app process to the local
     *   hotspot network so TCP/UDP/HTTP streams bypass cellular data, and invokes [onConnected]
     *   with the discovered Host AP gateway IP.
     * - Android 9 and below (API <= 28): Connects directly via WifiConfiguration.
     */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun connectToHotspotWifi(
        ssid: String,
        passphrase: String,
        securityType: String = "wpa2",
        roomName: String = "SyncParty",
        onConnected: (gatewayIp: String?) -> Unit,
        onFailed: (String) -> Unit
    ) {
        val cleanSsid = ssid.trim().removeSurrounding("\"")
        if (cleanSsid.isBlank()) {
            val wifiNet = bindProcessToActiveWifi()
            onConnected(detectWifiGatewayIp(wifiNet))
            return
        }

        // If already on the exact target hotspot SSID, bind process to Wi-Fi and join immediately
        val currentSsid = getCurrentConnectedSsid()
        if (!currentSsid.isNullOrBlank() && currentSsid == cleanSsid) {
            val wifiNet = bindProcessToActiveWifi()
            val gatewayIp = detectWifiGatewayIp(wifiNet)
            _quickConnectState.value = WifiQuickConnectState.Connected(cleanSsid)
            DiagnosticLogger.info("QuickWiFi", "Already connected to '$cleanSsid' (gateway=$gatewayIp) — joining Party Room directly.")
            onConnected(gatewayIp)
            return
        }

        disconnectQuickWifi()
        _quickConnectState.value = WifiQuickConnectState.RequestingWifi(cleanSsid, roomName)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            requestSpecifierWifi(
                cleanSsid = cleanSsid,
                passphrase = passphrase,
                securityType = securityType,
                roomName = roomName,
                allowWpa2Fallback = securityType.equals("wpa3", ignoreCase = true) && passphrase.isNotBlank(),
                onConnected = onConnected,
                onFailed = onFailed
            )
        } else {
            // Android 9 (Pie) and below: direct WifiConfiguration connect
            try {
                if (!wifiManager.isWifiEnabled) {
                    wifiManager.isWifiEnabled = true
                }
                val wifiConfig = WifiConfiguration().apply {
                    SSID = "\"$cleanSsid\""
                    if (passphrase.isNotBlank()) {
                        preSharedKey = "\"$passphrase\""
                    } else {
                        allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                    }
                }
                val netId = wifiManager.addNetwork(wifiConfig)
                if (netId == -1) {
                    val msg = "Unable to add Wi-Fi '$cleanSsid' on Android 9. Connect manually via Wi-Fi."
                    _quickConnectState.value = WifiQuickConnectState.Failed(msg)
                    onFailed(msg)
                    return
                }
                wifiManager.disconnect()
                wifiManager.enableNetwork(netId, true)
                wifiManager.reconnect()
                mainHandler.postDelayed({
                    val wifiNet = bindProcessToActiveWifi()
                    val gatewayIp = detectWifiGatewayIp(wifiNet)
                    _quickConnectState.value = WifiQuickConnectState.Connected(cleanSsid)
                    refreshNetworkInterface()
                    onConnected(gatewayIp)
                }, 2400L)
            } catch (e: Exception) {
                val msg = "Legacy Wi-Fi connect failed (${e.message})."
                _quickConnectState.value = WifiQuickConnectState.Failed(msg)
                onFailed(msg)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestSpecifierWifi(
        cleanSsid: String,
        passphrase: String,
        securityType: String,
        roomName: String,
        allowWpa2Fallback: Boolean,
        onConnected: (gatewayIp: String?) -> Unit,
        onFailed: (String) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            val specifierBuilder = WifiNetworkSpecifier.Builder()
                .setSsid(cleanSsid)
            if (passphrase.isNotBlank()) {
                if (securityType.equals("wpa3", ignoreCase = true)) {
                    specifierBuilder.setWpa3Passphrase(passphrase)
                } else {
                    specifierBuilder.setWpa2Passphrase(passphrase)
                }
            }

            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifierBuilder.build())
                .build()

            val completed = AtomicBoolean(false)

            fun completeConnection(network: Network, linkProps: LinkProperties?) {
                if (!completed.compareAndSet(false, true)) return
                activeQuickWifiNetwork = network
                connectivityManager.bindProcessToNetwork(network)
                val gatewayIp = extractGatewayFromLinkProperties(linkProps)
                    ?: detectWifiGatewayIp(network)
                _quickConnectState.value = WifiQuickConnectState.Connected(cleanSsid)
                refreshNetworkInterface()
                DiagnosticLogger.info(
                    "QuickWiFi",
                    "WifiNetworkSpecifier connected to '$cleanSsid' (gateway=$gatewayIp) & bound process to Wi-Fi."
                )
                mainHandler.postDelayed({ onConnected(gatewayIp) }, 250L)
            }

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    super.onAvailable(network)
                    activeQuickWifiNetwork = network
                    connectivityManager.bindProcessToNetwork(network)
                    val lp = runCatching { connectivityManager.getLinkProperties(network) }.getOrNull()
                    val hasIpv4 = lp?.linkAddresses?.any { it.address is Inet4Address } == true
                    if (hasIpv4) {
                        completeConnection(network, lp)
                    } else {
                        mainHandler.postDelayed({
                            val refreshedLp = runCatching { connectivityManager.getLinkProperties(network) }.getOrNull()
                            completeConnection(network, refreshedLp)
                        }, 950L)
                    }
                }

                override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                    super.onLinkPropertiesChanged(network, linkProperties)
                    val hasIpv4 = linkProperties.linkAddresses.any { it.address is Inet4Address }
                    if (hasIpv4) {
                        completeConnection(network, linkProperties)
                    }
                }

                override fun onUnavailable() {
                    super.onUnavailable()
                    if (allowWpa2Fallback && completed.compareAndSet(false, true)) {
                        DiagnosticLogger.warn("QuickWiFi", "WPA3 specifier unavailable for '$cleanSsid'; retrying with WPA2…")
                        runCatching { connectivityManager.unregisterNetworkCallback(this) }
                        activeQuickWifiCallback = null
                        mainHandler.post {
                            requestSpecifierWifi(
                                cleanSsid = cleanSsid,
                                passphrase = passphrase,
                                securityType = "wpa2",
                                roomName = roomName,
                                allowWpa2Fallback = false,
                                onConnected = onConnected,
                                onFailed = onFailed
                            )
                        }
                        return
                    }
                    activeQuickWifiNetwork = null
                    connectivityManager.bindProcessToNetwork(null)
                    val gpsHint = if (!isLocationServiceEnabled()) " Turn ON Location (GPS) or" else ""
                    val msg = "Quick Wi-Fi could not switch to '$cleanSsid'.$gpsHint Tap 'Join on Current Wi-Fi' if already connected, or open Wi-Fi Settings."
                    _quickConnectState.value = WifiQuickConnectState.Failed(msg)
                    DiagnosticLogger.warn("QuickWiFi", msg)
                    if (completed.compareAndSet(false, true)) {
                        mainHandler.post { onFailed(msg) }
                    }
                }

                override fun onLost(network: Network) {
                    super.onLost(network)
                    if (activeQuickWifiNetwork == network) {
                        activeQuickWifiNetwork = null
                        connectivityManager.bindProcessToNetwork(null)
                    }
                    DiagnosticLogger.info("QuickWiFi", "Lost quick-connect Wi-Fi '$cleanSsid'; unbound process network.")
                    if (_quickConnectState.value is WifiQuickConnectState.Connected) {
                        _quickConnectState.value = WifiQuickConnectState.Idle
                    }
                }
            }

            activeQuickWifiCallback = callback
            DiagnosticLogger.info("QuickWiFi", "Requesting 1-tap WifiNetworkSpecifier connection to '$cleanSsid' ($securityType)…")
            connectivityManager.requestNetwork(request, callback, 30_000)
        } catch (e: Exception) {
            val msg = "In-app Wi-Fi connection failed (${e.message}). Connect to '$cleanSsid' via Wi-Fi Settings."
            _quickConnectState.value = WifiQuickConnectState.Failed(msg)
            DiagnosticLogger.error("QuickWiFi", msg)
            onFailed(msg)
        }
    }

    fun disconnectQuickWifi() {
        val cb = activeQuickWifiCallback
        activeQuickWifiCallback = null
        activeQuickWifiNetwork = null
        if (cb != null) {
            runCatching { connectivityManager.unregisterNetworkCallback(cb) }
        }
        runCatching { connectivityManager.bindProcessToNetwork(null) }
        _quickConnectState.value = WifiQuickConnectState.Idle
    }

    @SuppressLint("MissingPermission")
    fun startLocalOnlyHotspot(
        onStarted: (ssid: String, passphrase: String) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            val msg = "Local-Only Hotspot requires Android 8.0+. Turn ON Phone Hotspot manually."
            _state.value = _state.value.copy(
                isStarting = false,
                statusMessage = msg,
                lastErrorMessage = msg
            )
            onError(msg)
            return
        }

        if (hotspotReservation != null) {
            val current = _state.value
            isStartingHotspot.set(false)
            cancelHotspotWatchdog()
            refreshNetworkInterface()
            onStarted(current.ssid, current.passphrase)
            return
        }

        // Prevent Android's "Caller already has an active LocalOnlyHotspot request" IllegalStateException
        if (!isStartingHotspot.compareAndSet(false, true)) {
            DiagnosticLogger.info("Hotspot", "Local-Only Hotspot request already in progress; coalescing duplicate call.")
            return
        }

        if (!isLocationEnabledForLegacyWifi()) {
            isStartingHotspot.set(false)
            val msg = "Turn ON Location (GPS) on Android 12 or lower to start Local-Only Hotspot."
            _state.value = _state.value.copy(
                isStarting = false,
                statusMessage = msg,
                lastErrorMessage = msg
            )
            DiagnosticLogger.warn("Hotspot", msg)
            onError(msg)
            return
        }

        _state.value = _state.value.copy(
            isStarting = true,
            lastErrorMessage = null,
            statusMessage = "Starting Local-Only Hotspot…"
        )

        // Safety watchdog: if an OEM ROM drops the callback without invoking onStarted/onFailed, stop spinning cleanly
        cancelHotspotWatchdog()
        val watchdog = Runnable {
            if (isStartingHotspot.compareAndSet(true, false) && hotspotReservation == null) {
                val msg = "Hotspot did not respond on this phone. Tap Phone Hotspot to turn ON Personal Hotspot."
                _state.value = _state.value.copy(
                    isStarting = false,
                    statusMessage = msg,
                    lastErrorMessage = msg
                )
                DiagnosticLogger.warn("Hotspot", msg)
                onError(msg)
            }
        }
        hotspotStartWatchdog = watchdog
        mainHandler.postDelayed(watchdog, 10_000L)

        try {
            wifiManager.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                        isStartingHotspot.set(false)
                        cancelHotspotWatchdog()
                        hotspotReservation = reservation
                        val creds = extractCredentials(reservation)
                        val net = detectLocalNetwork(preferHotspot = true)
                        _state.value = HotspotState(
                            isLocalOnlyHotspotActive = true,
                            isStarting = false,
                            isWifiEnabled = queryWifiEnabled(),
                            isBluetoothEnabled = queryBluetoothEnabled(),
                            ssid = creds.ssid,
                            passphrase = creds.passphrase,
                            securityType = creds.securityType,
                            statusMessage = "Local-Only Hotspot active (${creds.ssid})",
                            lastErrorMessage = null,
                            localNetwork = net
                        )
                        DiagnosticLogger.info(
                            "Hotspot",
                            "Local-Only Hotspot started: SSID=${creds.ssid} sec=${creds.securityType} IP=${net.ipAddress} (${net.interfaceName})"
                        )
                        onStarted(creds.ssid, creds.passphrase)

                        // SoftAP interface DHCP IP can take 0.5s–2.5s to appear on Android 11–15
                        listOf(550L, 1400L, 2600L).forEach { delayMs ->
                            mainHandler.postDelayed({
                                if (hotspotReservation != null) {
                                    val updatedNet = detectLocalNetwork(preferHotspot = true)
                                    if (updatedNet.ipAddress != _state.value.localNetwork.ipAddress ||
                                        updatedNet.isHotspotInterface != _state.value.localNetwork.isHotspotInterface
                                    ) {
                                        _state.value = _state.value.copy(localNetwork = updatedNet)
                                        DiagnosticLogger.info(
                                            "Hotspot",
                                            "Refreshed Hotspot IP after ${delayMs}ms: ${updatedNet.ipAddress} (${updatedNet.interfaceName})"
                                        )
                                    }
                                }
                            }, delayMs)
                        }
                    }

                    override fun onStopped() {
                        isStartingHotspot.set(false)
                        cancelHotspotWatchdog()
                        hotspotReservation = null
                        val net = detectLocalNetwork(preferHotspot = false)
                        _state.value = HotspotState(
                            isLocalOnlyHotspotActive = false,
                            isStarting = false,
                            isWifiEnabled = queryWifiEnabled(),
                            isBluetoothEnabled = queryBluetoothEnabled(),
                            statusMessage = "Local-Only Hotspot stopped.",
                            lastErrorMessage = null,
                            localNetwork = net
                        )
                        DiagnosticLogger.info("Hotspot", "Local-Only Hotspot stopped by system.")
                    }

                    override fun onFailed(reason: Int) {
                        isStartingHotspot.set(false)
                        cancelHotspotWatchdog()
                        hotspotReservation = null
                        val locationOffHint = if (!isLocationServiceEnabled()) {
                            " Turn ON Location (GPS) or use Phone Hotspot."
                        } else {
                            ""
                        }
                        val friendly = when (reason) {
                            ERROR_NO_CHANNEL -> "No Wi-Fi channel available (turn ON Wi-Fi or Phone Hotspot).$locationOffHint"
                            ERROR_GENERIC -> "Phone blocked auto Local Hotspot.$locationOffHint Tap Phone Hotspot below to turn it ON."
                            ERROR_INCOMPATIBLE_MODE -> "Phone Hotspot is already ON — SyncParty will use it directly."
                            ERROR_TETHERING_DISALLOWED -> "Hotspot is restricted by device policy."
                            else -> "Unable to auto-start Hotspot (code $reason). Tap Phone Hotspot below."
                        }
                        val net = detectLocalNetwork(preferHotspot = true)
                        val alreadyHasSystemAp = reason == ERROR_INCOMPATIBLE_MODE ||
                            (net.isHotspotInterface && net.ipAddress != "127.0.0.1")
                        _state.value = _state.value.copy(
                            isLocalOnlyHotspotActive = false,
                            isStarting = false,
                            statusMessage = friendly,
                            lastErrorMessage = if (alreadyHasSystemAp) null else friendly,
                            localNetwork = net
                        )
                        DiagnosticLogger.warn("Hotspot", friendly)
                        onError(friendly)
                    }
                },
                mainHandler
            )
        } catch (se: SecurityException) {
            isStartingHotspot.set(false)
            cancelHotspotWatchdog()
            val msg = "Nearby Wi-Fi / Location permission is needed to start Local-Only Hotspot."
            _state.value = _state.value.copy(
                isStarting = false,
                statusMessage = msg,
                lastErrorMessage = msg
            )
            DiagnosticLogger.warn("Hotspot", msg)
            onError(msg)
        } catch (e: Exception) {
            isStartingHotspot.set(false)
            cancelHotspotWatchdog()
            val msg = "Auto Hotspot unavailable on this device (${e.message}). Tap Phone Hotspot below."
            _state.value = _state.value.copy(
                isStarting = false,
                statusMessage = msg,
                lastErrorMessage = msg
            )
            DiagnosticLogger.warn("Hotspot", msg)
            onError(msg)
        }
    }

    private fun cancelHotspotWatchdog() {
        hotspotStartWatchdog?.let { mainHandler.removeCallbacks(it) }
        hotspotStartWatchdog = null
    }

    fun stopLocalOnlyHotspot() {
        isStartingHotspot.set(false)
        cancelHotspotWatchdog()
        runCatching { hotspotReservation?.close() }
        hotspotReservation = null
        _state.value = _state.value.copy(
            isLocalOnlyHotspotActive = false,
            isStarting = false,
            ssid = "",
            passphrase = "",
            securityType = "wpa2",
            statusMessage = "Hotspot stopped.",
            lastErrorMessage = null,
            localNetwork = detectLocalNetwork(preferHotspot = false)
        )
    }

    private data class ExtractedHotspotCredentials(
        val ssid: String,
        val passphrase: String,
        val securityType: String
    )

    @Suppress("DEPRECATION")
    private fun extractCredentials(reservation: WifiManager.LocalOnlyHotspotReservation): ExtractedHotspotCredentials {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val config = reservation.softApConfiguration
            val rawSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                config.wifiSsid?.bytes?.toString(Charsets.UTF_8) ?: config.ssid
            } else {
                config.ssid
            }
            val ssid = rawSsid?.trim()?.removeSurrounding("\"").orEmpty().ifBlank { "SyncParty_Hotspot" }
            val pass = config.passphrase ?: ""
            val sec = when (config.securityType) {
                SoftApConfiguration.SECURITY_TYPE_OPEN -> "open"
                SoftApConfiguration.SECURITY_TYPE_WPA3_SAE -> "wpa3"
                // WPA2_PSK and WPA3_SAE_TRANSITION both work cleanly with setWpa2Passphrase
                else -> "wpa2"
            }
            ExtractedHotspotCredentials(ssid, pass, sec)
        } else {
            val config = reservation.wifiConfiguration
            val ssid = config?.SSID?.trim()?.removeSurrounding("\"").orEmpty().ifBlank { "SyncParty_Hotspot" }
            val pass = config?.preSharedKey?.removeSurrounding("\"") ?: ""
            val sec = if (pass.isBlank()) "open" else "wpa2"
            ExtractedHotspotCredentials(ssid, pass, sec)
        }
    }

    fun detectLocalNetwork(preferHotspot: Boolean = hotspotReservation != null): LocalNetworkInfo {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            var explicitAp: LocalNetworkInfo? = null
            var secondaryWlanAp: LocalNetworkInfo? = null
            var primaryWifi: LocalNetworkInfo? = null
            var otherLan: LocalNetworkInfo? = null

            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                // Skip cellular interfaces (rmnet, ccmni, pdp, clat, tun)
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("clat") || name.startsWith("tun") || name.startsWith("dummy")) {
                    continue
                }
                val isExplicitAp = name.contains("ap") || name.contains("swlan") || name.contains("softap") ||
                    name.contains("tether") || name.startsWith("p2p")
                val isSecondaryWlan = name.startsWith("wlan") && name != "wlan0"
                val isWifi = name.contains("wlan") || name.contains("wifi") || name.contains("eth")

                for (addr in nif.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val looksLikeApGatewayIp = ip.startsWith("192.168.43.") ||
                            ip.startsWith("192.168.49.") ||
                            ip.startsWith("192.168.137.") ||
                            (preferHotspot && ip.startsWith("192.168.") && ip.endsWith(".1"))

                        if (isExplicitAp || looksLikeApGatewayIp) {
                            explicitAp = LocalNetworkInfo(ip, nif.name, true)
                        } else if (isSecondaryWlan) {
                            secondaryWlanAp = LocalNetworkInfo(ip, nif.name, true)
                        } else if (isWifi) {
                            primaryWifi = LocalNetworkInfo(ip, nif.name, false)
                        } else if (otherLan == null && (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172."))) {
                            otherLan = LocalNetworkInfo(ip, nif.name, false)
                        }
                    }
                }
            }

            explicitAp
                ?: secondaryWlanAp
                ?: primaryWifi
                ?: otherLan
                ?: LocalNetworkInfo("127.0.0.1", "Loopback (Turn ON Hotspot or Wi-Fi)", false)
        } catch (e: Exception) {
            DiagnosticLogger.warn("Hotspot", "Interface detection fallback: ${e.message}")
            LocalNetworkInfo("127.0.0.1", "Unavailable", false)
        }
    }

    /**
     * Returns all active non-cellular local IPv4 addresses (e.g. both LocalOnlyHotspot SoftAP IP
     * AND home Wi-Fi `wlan0` IP on STA+AP devices) so QR codes can include a secondary LAN IP.
     */
    fun detectAllLocalIpv4Addresses(): List<String> {
        return try {
            val results = mutableListOf<String>()
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("clat") || name.startsWith("tun") || name.startsWith("dummy")) {
                    continue
                }
                for (addr in nif.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip != "127.0.0.1" && ip != "0.0.0.0") {
                            results += ip
                        }
                    }
                }
            }
            results.distinct()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun createOpenWifiSettingsIntent(): Intent =
        Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * 1-Click Tethering / Personal Hotspot launcher:
     * Attempts to jump directly to Android's Personal Hotspot & Tethering screen,
     * gracefully falling back to Wireless Settings on OEMs with custom package paths.
     */
    fun createOpenHotspotSettingsIntent(): Intent {
        val tetherIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName("com.android.settings", "com.android.settings.TetherSettings")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val canResolve = runCatching {
            context.packageManager.resolveActivity(tetherIntent, 0) != null
        }.getOrDefault(false)
        return if (canResolve) {
            tetherIntent
        } else {
            Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
