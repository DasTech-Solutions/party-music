package com.example.online

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LicensedProviderStatus(
    val id: String,
    val name: String,
    val summary: String,
    val integrationState: String,
    val complianceNote: String
)

data class OnlineModuleState(
    val isInternetAvailable: Boolean = false,
    val connectionTypeLabel: String = "Offline",
    val providers: List<LicensedProviderStatus> = defaultProviders()
) {
    companion object {
        fun defaultProviders(): List<LicensedProviderStatus> = listOf(
            LicensedProviderStatus(
                id = "licensed_catalog",
                name = "Licensed Audio Catalog API",
                summary = "Direct licensed partner catalog for future online sync sessions.",
                integrationState = "API Credentials Not Configured",
                complianceNote = "Requires authorized partner token; never streams unauthorized audio."
            ),
            LicensedProviderStatus(
                id = "youtube_official",
                name = "Official YouTube Playback",
                summary = "Policy-compliant embedded player integration only.",
                integrationState = "Planned — Policy Compliant",
                complianceNote = "Audio extraction and background stream ripping are strictly disabled by design."
            ),
            LicensedProviderStatus(
                id = "radio_streams",
                name = "Public Creative Commons Streams",
                summary = "Open-licensed internet stations when connected online.",
                integrationState = "Module Isolated from Offline Mode",
                complianceNote = "Zero dependency on Offline Party Mode."
            )
        )
    }
}

/**
 * Strictly isolated Online Music Module.
 * Has zero coupling to Offline Party Mode, HostPartyServer, or Local Audio Streaming.
 */
class OnlineMusicManager(context: Context) {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _state = MutableStateFlow(readCurrentConnectivity())
    val state: StateFlow<OnlineModuleState> = _state.asStateFlow()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = refreshConnectivity()
        override fun onLost(network: Network) = refreshConnectivity()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refreshConnectivity()
    }

    init {
        runCatching {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(req, networkCallback)
        }
    }

    fun refreshConnectivity() {
        _state.value = readCurrentConnectivity()
    }

    private fun readCurrentConnectivity(): OnlineModuleState {
        return runCatching {
            val active = connectivityManager.activeNetwork
            val caps = connectivityManager.getNetworkCapabilities(active)
            val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val transport = when {
                !hasInternet -> "Offline (Local Mode Active)"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Online via Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Online via Cellular"
                else -> "Online"
            }
            OnlineModuleState(
                isInternetAvailable = hasInternet,
                connectionTypeLabel = transport
            )
        }.getOrDefault(OnlineModuleState())
    }
}
