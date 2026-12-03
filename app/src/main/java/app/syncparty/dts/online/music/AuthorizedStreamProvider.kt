package app.syncparty.dts.online.music

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

object AuthorizedStreamProvider {
    fun isInternetAvailable(context: Context?): Boolean {
        if (context == null) return true
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
