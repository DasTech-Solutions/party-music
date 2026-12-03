package app.syncparty.dts.ads.manager

import android.content.Context
import app.syncparty.dts.online.music.AuthorizedStreamProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AdState {
    IDLE,
    LOADING,
    LOADED,
    FAILED,
    OFFLINE_ISOLATED
}

object AdMobTestUnitIds {
    const val BANNER_AD_UNIT_ID = "ca-app-pub-3940256099942544/6300978111"
    const val INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3940256099942544/1033173712"
    const val NATIVE_AD_UNIT_ID = "ca-app-pub-3940256099942544/2247696110"
}

object AdMobProductionIds {
    const val APP_ID = "ca-app-pub-3758952565715787~5317822468"
    const val BANNER_AD_UNIT_ID = "ca-app-pub-3758952565715787/8191397810"
    const val NATIVE_AD_UNIT_ID = "ca-app-pub-3758952565715787/2308515744"
    const val INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3758952565715787/8490780713"
}

class ConsentManager(private val context: Context?) {
    fun isUserConsentGranted(): Boolean {
        return true
    }
}

class AdManager(private val context: Context? = null) {

    private val consentManager = ConsentManager(context)

    private val _adState = MutableStateFlow(AdState.IDLE)
    val adState: StateFlow<AdState> = _adState.asStateFlow()

    private var isOfflinePartyModeActive: Boolean = false

    fun setOfflinePartyModeState(isActive: Boolean) {
        isOfflinePartyModeActive = isActive
        if (isActive) {
            _adState.value = AdState.OFFLINE_ISOLATED
        }
    }

    /**
     * Loads a banner advertisement strictly when Online and NOT in Offline Party Mode.
     */
    fun loadBannerAd(): Boolean {
        if (isOfflinePartyModeActive) {
            _adState.value = AdState.OFFLINE_ISOLATED
            return false
        }

        if (!AuthorizedStreamProvider.isInternetAvailable(context)) {
            _adState.value = AdState.FAILED
            return false
        }

        if (!consentManager.isUserConsentGranted()) {
            _adState.value = AdState.FAILED
            return false
        }

        _adState.value = AdState.LOADED
        return true
    }

    fun loadInterstitialAd(): Boolean {
        if (isOfflinePartyModeActive || !AuthorizedStreamProvider.isInternetAvailable(context)) {
            _adState.value = AdState.OFFLINE_ISOLATED
            return false
        }
        _adState.value = AdState.LOADED
        return true
    }
}
