package com.example.network.hotspot

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import com.example.core.common.DiagnosticLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface

data class LocalNetworkInfo(
    val ipAddress: String,
    val interfaceName: String,
    val isHotspotInterface: Boolean
)

data class HotspotState(
    val isLocalOnlyHotspotActive: Boolean = false,
    val ssid: String = "",
    val passphrase: String = "",
    val statusMessage: String = "Ready — Start Local Hotspot or connect both phones to the same Wi-Fi/Hotspot",
    val localNetwork: LocalNetworkInfo = LocalNetworkInfo("127.0.0.1", "Loopback", false)
)

class HotspotManager(private val context: Context) {

    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var hotspotReservation: WifiManager.LocalOnlyHotspotReservation? = null

    private val _state = MutableStateFlow(HotspotState(localNetwork = detectLocalNetwork()))
    val state: StateFlow<HotspotState> = _state.asStateFlow()

    fun refreshNetworkInterface(): LocalNetworkInfo {
        val info = detectLocalNetwork()
        _state.value = _state.value.copy(localNetwork = info)
        return info
    }

    @SuppressLint("MissingPermission")
    fun startLocalOnlyHotspot(
        onStarted: (ssid: String, passphrase: String) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            val msg = "Local-Only Hotspot requires Android 8.0+. Enable your phone's System Hotspot manually."
            _state.value = _state.value.copy(statusMessage = msg)
            onError(msg)
            return
        }

        if (hotspotReservation != null) {
            val current = _state.value
            onStarted(current.ssid, current.passphrase)
            return
        }

        try {
            wifiManager.startLocalOnlyHotspot(
                object : WifiManager.LocalOnlyHotspotCallback() {
                    override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                        hotspotReservation = reservation
                        val (ssid, passphrase) = extractCredentials(reservation)
                        val net = detectLocalNetwork()
                        _state.value = HotspotState(
                            isLocalOnlyHotspotActive = true,
                            ssid = ssid,
                            passphrase = passphrase,
                            statusMessage = "Local-Only Hotspot active ($ssid)",
                            localNetwork = net
                        )
                        DiagnosticLogger.info("Hotspot", "Local-Only Hotspot started: SSID=$ssid IP=${net.ipAddress}")
                        onStarted(ssid, passphrase)
                    }

                    override fun onStopped() {
                        hotspotReservation = null
                        val net = detectLocalNetwork()
                        _state.value = HotspotState(
                            isLocalOnlyHotspotActive = false,
                            statusMessage = "Local-Only Hotspot stopped.",
                            localNetwork = net
                        )
                        DiagnosticLogger.info("Hotspot", "Local-Only Hotspot stopped by system.")
                    }

                    override fun onFailed(reason: Int) {
                        hotspotReservation = null
                        val friendly = when (reason) {
                            ERROR_NO_CHANNEL -> "No Wi-Fi channel available. Turn on Wi-Fi or use System Hotspot."
                            ERROR_GENERIC -> "Hotspot could not start on this device. Open System Hotspot Settings as fallback."
                            ERROR_INCOMPATIBLE_MODE -> "Turn off existing Wi-Fi Hotspot/Tethering first, or use it directly."
                            ERROR_TETHERING_DISALLOWED -> "Hotspot is restricted by device policy."
                            else -> "Unable to start Local-Only Hotspot (code $reason). Use System Hotspot."
                        }
                        _state.value = _state.value.copy(
                            isLocalOnlyHotspotActive = false,
                            statusMessage = friendly,
                            localNetwork = detectLocalNetwork()
                        )
                        DiagnosticLogger.warn("Hotspot", friendly)
                        onError(friendly)
                    }
                },
                Handler(Looper.getMainLooper())
            )
        } catch (se: SecurityException) {
            val msg = "Nearby Wi-Fi / Location permission is needed to start Local-Only Hotspot."
            _state.value = _state.value.copy(statusMessage = msg)
            DiagnosticLogger.warn("Hotspot", msg)
            onError(msg)
        } catch (e: Exception) {
            val msg = "Local-Only Hotspot unavailable here (${e.message}). Use Manual System Hotspot."
            _state.value = _state.value.copy(statusMessage = msg)
            DiagnosticLogger.warn("Hotspot", msg)
            onError(msg)
        }
    }

    fun stopLocalOnlyHotspot() {
        runCatching { hotspotReservation?.close() }
        hotspotReservation = null
        _state.value = _state.value.copy(
            isLocalOnlyHotspotActive = false,
            ssid = "",
            passphrase = "",
            statusMessage = "Hotspot stopped.",
            localNetwork = detectLocalNetwork()
        )
    }

    @Suppress("DEPRECATION")
    private fun extractCredentials(reservation: WifiManager.LocalOnlyHotspotReservation): Pair<String, String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val config = reservation.softApConfiguration
            val ssid = config.ssid ?: "SyncParty_Hotspot"
            val pass = config.passphrase ?: ""
            ssid to pass
        } else {
            val config = reservation.wifiConfiguration
            val ssid = config?.SSID ?: "SyncParty_Hotspot"
            val pass = config?.preSharedKey ?: ""
            ssid to pass
        }
    }

    fun detectLocalNetwork(): LocalNetworkInfo {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            var bestFallback: LocalNetworkInfo? = null

            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                val isAp = name.contains("ap") || name.contains("swlan") || name.contains("softap") || name.contains("tether")
                val isWifi = name.contains("wlan") || name.contains("wifi") || name.contains("eth")

                for (addr in nif.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (isAp) {
                            return LocalNetworkInfo(ip, nif.name, true)
                        }
                        if (isWifi) {
                            bestFallback = LocalNetworkInfo(ip, nif.name, ip.startsWith("192.168.43.") || ip.startsWith("192.168.49."))
                        } else if (bestFallback == null && (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172."))) {
                            bestFallback = LocalNetworkInfo(ip, nif.name, false)
                        }
                    }
                }
            }
            bestFallback ?: LocalNetworkInfo("127.0.0.1", "Loopback (Connect Wi-Fi/Hotspot)", false)
        } catch (e: Exception) {
            DiagnosticLogger.warn("Hotspot", "Interface detection fallback: ${e.message}")
            LocalNetworkInfo("127.0.0.1", "Unavailable", false)
        }
    }

    fun createOpenWifiSettingsIntent(): Intent =
        Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun createOpenHotspotSettingsIntent(): Intent {
        val intent = Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent
    }
}
