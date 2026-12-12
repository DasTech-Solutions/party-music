package app.syncparty.dts.ads.manager

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.syncparty.dts.online.music.AuthorizedStreamProvider
import com.example.BuildConfig
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.appopen.AppOpenAd
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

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
    const val APP_OPEN_AD_UNIT_ID = "ca-app-pub-3940256099942544/9257395921"
}

object AdMobProductionIds {
    const val APP_ID = "ca-app-pub-3758952565715787~5317822468"
    const val BANNER_AD_UNIT_ID = "ca-app-pub-3758952565715787/2192211075"
    const val NATIVE_AD_UNIT_ID = "ca-app-pub-3758952565715787/8430316360"
    const val INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3758952565715787/2224000663"
    const val APP_OPEN_AD_UNIT_ID = "ca-app-pub-3758952565715787/9332334495"
}

class ConsentManager(private val context: Context?) {
    fun isUserConsentGranted(): Boolean {
        return true
    }
}

class AdManager(private val context: Context? = null) {

    private val consentManager = ConsentManager(context)
    private val sdkInitScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler: Handler? = if (context != null) Handler(Looper.getMainLooper()) else null
    private val sdkInitialized = AtomicBoolean(false)
    private val interstitialLoading = AtomicBoolean(false)
    private val nativeLoading = AtomicBoolean(false)
    private val appOpenLoading = AtomicBoolean(false)
    private val isShowingFullScreenAd = AtomicBoolean(false)

    private val _adState = MutableStateFlow(AdState.IDLE)
    val adState: StateFlow<AdState> = _adState.asStateFlow()

    private val _isOfflineIsolated = MutableStateFlow(false)
    val isOfflineIsolated: StateFlow<Boolean> = _isOfflineIsolated.asStateFlow()

    private val _nativeAd = MutableStateFlow<NativeAd?>(null)
    val nativeAd: StateFlow<NativeAd?> = _nativeAd.asStateFlow()

    private val _isInterstitialReady = MutableStateFlow(false)
    val isInterstitialReady: StateFlow<Boolean> = _isInterstitialReady.asStateFlow()

    private val _isAppOpenReady = MutableStateFlow(false)
    val isAppOpenReady: StateFlow<Boolean> = _isAppOpenReady.asStateFlow()

    private val _lastErrorMessage = MutableStateFlow<String?>(null)
    val lastErrorMessage: StateFlow<String?> = _lastErrorMessage.asStateFlow()

    @Volatile
    private var loadedInterstitial: InterstitialAd? = null

    @Volatile
    private var loadedAppOpenAd: AppOpenAd? = null

    @Volatile
    private var appOpenLoadTimeMs: Long = 0L

    @Volatile
    private var isOfflinePartyModeActive: Boolean = false

    @Volatile
    private var isFullScreenAdsSuppressed: Boolean = false

    @Volatile
    private var nativeAdLoadedAtElapsedMs: Long = 0L

    @Volatile
    private var lastInterstitialShownElapsedMs: Long = 0L

    @Volatile
    private var lastAppOpenShownElapsedMs: Long = 0L

    @Volatile
    private var naturalTransitionCount: Int = 0

    val bannerAdUnitId: String
        get() = if (BuildConfig.DEBUG) AdMobTestUnitIds.BANNER_AD_UNIT_ID else AdMobProductionIds.BANNER_AD_UNIT_ID

    val nativeAdUnitId: String
        get() = if (BuildConfig.DEBUG) AdMobTestUnitIds.NATIVE_AD_UNIT_ID else AdMobProductionIds.NATIVE_AD_UNIT_ID

    val interstitialAdUnitId: String
        get() = if (BuildConfig.DEBUG) AdMobTestUnitIds.INTERSTITIAL_AD_UNIT_ID else AdMobProductionIds.INTERSTITIAL_AD_UNIT_ID

    val appOpenAdUnitId: String
        get() = if (BuildConfig.DEBUG) AdMobTestUnitIds.APP_OPEN_AD_UNIT_ID else AdMobProductionIds.APP_OPEN_AD_UNIT_ID

    val isUsingTestAds: Boolean
        get() = BuildConfig.DEBUG

    /**
     * Skips WebView-backed AdMob initialization on Android emulators where Chromium's
     * variations seed is unsigned (`variations_seed_loader.cc`), while staying 100% active
     * on all real Android phones and in JVM unit tests (`context == null`).
     */
    val isRuntimeSupported: Boolean
        get() = context == null || !isAndroidEmulator()

    fun canServeAds(): Boolean {
        if (!isRuntimeSupported) return false
        if (isOfflinePartyModeActive) return false
        if (!AuthorizedStreamProvider.isInternetAvailable(context)) return false
        if (!consentManager.isUserConsentGranted()) return false
        return true
    }

    fun setOfflinePartyModeState(isActive: Boolean) {
        isOfflinePartyModeActive = isActive
        _isOfflineIsolated.value = isActive
        if (isActive) {
            _adState.value = AdState.OFFLINE_ISOLATED
        } else if (_adState.value == AdState.OFFLINE_ISOLATED) {
            _adState.value = if (_nativeAd.value != null || loadedInterstitial != null) {
                AdState.LOADED
            } else {
                AdState.IDLE
            }
        }
    }

    /**
     * Suppresses intrusive full-screen ads (Interstitial & App Open) while music is playing
     * or a party session is active, without blocking passive non-intrusive Banners or Native cards.
     */
    fun setFullScreenAdsSuppressed(suppressed: Boolean) {
        isFullScreenAdsSuppressed = suppressed
    }

    fun initializeIfAllowed(onReady: (() -> Unit)? = null) {
        val appCtx = context?.applicationContext ?: return
        if (!canServeAds()) return

        if (sdkInitialized.compareAndSet(false, true)) {
            sdkInitScope.launch {
                runCatching {
                    MobileAds.initialize(appCtx) {
                        if (onReady != null) {
                            mainHandler?.post { onReady() }
                        }
                    }
                }.onFailure { err ->
                    sdkInitialized.set(false)
                    _lastErrorMessage.value = err.message
                }
            }
        } else if (onReady != null) {
            mainHandler?.post { onReady() }
        }
    }

    /**
     * Validates banner eligibility and initializes the Mobile Ads SDK.
     * Actual Banner rendering uses AdaptiveBannerAdSlot with [bannerAdUnitId].
     */
    fun loadBannerAd(): Boolean {
        if (isOfflinePartyModeActive) {
            _adState.value = AdState.OFFLINE_ISOLATED
            return false
        }

        if (!isRuntimeSupported) {
            _adState.value = AdState.IDLE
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

        initializeIfAllowed()
        _adState.value = AdState.LOADING
        return true
    }

    fun onBannerLoadResult(success: Boolean, errorMessage: String? = null) {
        if (isOfflinePartyModeActive) {
            _adState.value = AdState.OFFLINE_ISOLATED
            return
        }
        if (success) {
            _lastErrorMessage.value = null
            _adState.value = AdState.LOADED
        } else {
            _lastErrorMessage.value = errorMessage
            if (_nativeAd.value == null && loadedInterstitial == null) {
                _adState.value = AdState.FAILED
            }
        }
    }

    /**
     * Loads a real NativeAd for Home dashboard placement when online and idle.
     */
    fun loadNativeAd(forceReload: Boolean = false): Boolean {
        if (isOfflinePartyModeActive) {
            _adState.value = AdState.OFFLINE_ISOLATED
            return false
        }
        if (!isRuntimeSupported) {
            return false
        }
        if (!AuthorizedStreamProvider.isInternetAvailable(context) || !consentManager.isUserConsentGranted()) {
            return false
        }
        if (!forceReload && _nativeAd.value != null) {
            return true
        }
        val appCtx = context?.applicationContext ?: return false
        if (!nativeLoading.compareAndSet(false, true)) {
            return true
        }

        _adState.value = AdState.LOADING
        initializeIfAllowed {
            if (!canServeAds()) {
                nativeLoading.set(false)
                return@initializeIfAllowed
            }
            val adLoader = AdLoader.Builder(appCtx, nativeAdUnitId)
                .forNativeAd { ad ->
                    nativeLoading.set(false)
                    if (isOfflinePartyModeActive) {
                        ad.destroy()
                        _adState.value = AdState.OFFLINE_ISOLATED
                        return@forNativeAd
                    }
                    val previous = _nativeAd.value
                    _nativeAd.value = ad
                    nativeAdLoadedAtElapsedMs = SystemClock.elapsedRealtime()
                    previous?.destroy()
                    _lastErrorMessage.value = null
                    _adState.value = AdState.LOADED
                }
                .withAdListener(object : AdListener() {
                    override fun onAdFailedToLoad(adError: LoadAdError) {
                        nativeLoading.set(false)
                        _lastErrorMessage.value = adError.message
                        if (loadedInterstitial == null && _nativeAd.value == null) {
                            _adState.value = AdState.FAILED
                        }
                    }
                })
                .withNativeAdOptions(
                    NativeAdOptions.Builder()
                        .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
                        .build()
                )
                .build()

            adLoader.loadAd(AdRequest.Builder().build())
        }
        return true
    }

    /**
     * Refreshes the cached NativeAd in the background once it ages past [maxAgeMs]
     * so users browsing multiple feeds see fresh, high-eCPM native creatives without jank.
     */
    fun refreshNativeAdIfStale(maxAgeMs: Long = NATIVE_REFRESH_INTERVAL_MS): Boolean {
        if (!canServeAds()) return false
        val current = _nativeAd.value
        if (current == null) {
            return loadNativeAd(forceReload = false)
        }
        val ageMs = SystemClock.elapsedRealtime() - nativeAdLoadedAtElapsedMs
        return if (nativeAdLoadedAtElapsedMs == 0L || ageMs >= maxAgeMs) {
            loadNativeAd(forceReload = true)
        } else {
            false
        }
    }

    /**
     * Preloads a real InterstitialAd strictly when online and NOT in Offline Party Mode.
     */
    fun loadInterstitialAd(): Boolean {
        if (isOfflinePartyModeActive || !AuthorizedStreamProvider.isInternetAvailable(context)) {
            _adState.value = AdState.OFFLINE_ISOLATED
            return false
        }
        if (!isRuntimeSupported) {
            return false
        }
        if (!consentManager.isUserConsentGranted()) {
            _adState.value = AdState.FAILED
            return false
        }
        if (loadedInterstitial != null) {
            _isInterstitialReady.value = true
            _adState.value = AdState.LOADED
            return true
        }
        val appCtx = context?.applicationContext ?: return false
        if (!interstitialLoading.compareAndSet(false, true)) {
            return true
        }

        _adState.value = AdState.LOADING
        initializeIfAllowed {
            if (!canServeAds()) {
                interstitialLoading.set(false)
                return@initializeIfAllowed
            }
            InterstitialAd.load(
                appCtx,
                interstitialAdUnitId,
                AdRequest.Builder().build(),
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        interstitialLoading.set(false)
                        if (isOfflinePartyModeActive) {
                            loadedInterstitial = null
                            _isInterstitialReady.value = false
                            _adState.value = AdState.OFFLINE_ISOLATED
                            return
                        }
                        loadedInterstitial = ad
                        _isInterstitialReady.value = true
                        _lastErrorMessage.value = null
                        _adState.value = AdState.LOADED
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        interstitialLoading.set(false)
                        loadedInterstitial = null
                        _isInterstitialReady.value = false
                        _lastErrorMessage.value = error.message
                        if (_nativeAd.value == null) {
                            _adState.value = AdState.FAILED
                        }
                    }
                }
            )
        }
        return true
    }

    /**
     * Shows a preloaded InterstitialAd at natural non-intrusive moments (e.g. after leaving a party)
     * with a frequency cap so users are never interrupted repeatedly.
     */
    fun showInterstitialIfReady(
        activity: Activity?,
        bypassCooldown: Boolean = false,
        onComplete: () -> Unit = {}
    ): Boolean {
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            onComplete()
            return false
        }
        if (!canServeAds() || isFullScreenAdsSuppressed || isShowingFullScreenAd.get()) {
            onComplete()
            return false
        }

        val now = SystemClock.elapsedRealtime()
        // Never stack an Interstitial immediately after an App Open Ad
        if (!bypassCooldown &&
            lastAppOpenShownElapsedMs > 0L &&
            (now - lastAppOpenShownElapsedMs) < MIN_GAP_AFTER_APP_OPEN_MS
        ) {
            onComplete()
            return false
        }

        if (!bypassCooldown &&
            lastInterstitialShownElapsedMs > 0L &&
            (now - lastInterstitialShownElapsedMs) < MIN_INTERSTITIAL_INTERVAL_MS
        ) {
            onComplete()
            return false
        }

        val ad = loadedInterstitial
        if (ad == null) {
            loadInterstitialAd()
            onComplete()
            return false
        }

        loadedInterstitial = null
        _isInterstitialReady.value = false
        lastInterstitialShownElapsedMs = now
        naturalTransitionCount = 0
        isShowingFullScreenAd.set(true)

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                isShowingFullScreenAd.set(false)
                onComplete()
                if (canServeAds()) {
                    loadInterstitialAd()
                }
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                isShowingFullScreenAd.set(false)
                _lastErrorMessage.value = adError.message
                onComplete()
                if (canServeAds()) {
                    loadInterstitialAd()
                }
            }
        }

        ad.show(activity)
        return true
    }

    /**
     * Tracks natural browse transitions (e.g., entering Playlists/Radio/Settings while idle)
     * and shows a preloaded Interstitial only every [requiredSteps] transitions AND after cooldown,
     * keeping revenue strong while ensuring users never feel spammed.
     */
    fun showNaturalTransitionInterstitial(
        activity: Activity?,
        requiredSteps: Int = NATURAL_TRANSITION_STEP_THRESHOLD,
        onComplete: () -> Unit = {}
    ): Boolean {
        if (!canServeAds() || isFullScreenAdsSuppressed || isShowingFullScreenAd.get()) {
            onComplete()
            return false
        }
        naturalTransitionCount++
        if (naturalTransitionCount < requiredSteps) {
            if (loadedInterstitial == null) {
                loadInterstitialAd()
            }
            onComplete()
            return false
        }
        return showInterstitialIfReady(
            activity = activity,
            bypassCooldown = false,
            onComplete = onComplete
        )
    }

    private fun isAppOpenAdValid(): Boolean {
        if (loadedAppOpenAd == null) return false
        val ageMs = System.currentTimeMillis() - appOpenLoadTimeMs
        return ageMs in 0L until APP_OPEN_EXPIRATION_MS
    }

    /**
     * Preloads a real AdMob App Open Ad strictly when online and NOT in Offline Party Mode.
     */
    fun loadAppOpenAd(onLoaded: (() -> Unit)? = null): Boolean {
        if (isOfflinePartyModeActive || !AuthorizedStreamProvider.isInternetAvailable(context)) {
            _adState.value = AdState.OFFLINE_ISOLATED
            return false
        }
        if (!isRuntimeSupported) {
            return false
        }
        if (!consentManager.isUserConsentGranted()) {
            return false
        }
        if (isAppOpenAdValid()) {
            _isAppOpenReady.value = true
            onLoaded?.invoke()
            return true
        }
        val appCtx = context?.applicationContext ?: return false
        if (!appOpenLoading.compareAndSet(false, true)) {
            return true
        }

        initializeIfAllowed {
            if (!canServeAds()) {
                appOpenLoading.set(false)
                return@initializeIfAllowed
            }
            AppOpenAd.load(
                appCtx,
                appOpenAdUnitId,
                AdRequest.Builder().build(),
                object : AppOpenAd.AppOpenAdLoadCallback() {
                    override fun onAdLoaded(ad: AppOpenAd) {
                        appOpenLoading.set(false)
                        if (isOfflinePartyModeActive) {
                            loadedAppOpenAd = null
                            _isAppOpenReady.value = false
                            _adState.value = AdState.OFFLINE_ISOLATED
                            return
                        }
                        loadedAppOpenAd = ad
                        appOpenLoadTimeMs = System.currentTimeMillis()
                        _isAppOpenReady.value = true
                        _lastErrorMessage.value = null
                        _adState.value = AdState.LOADED
                        onLoaded?.invoke()
                    }

                    override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                        appOpenLoading.set(false)
                        loadedAppOpenAd = null
                        _isAppOpenReady.value = false
                        _lastErrorMessage.value = loadAdError.message
                    }
                }
            )
        }
        return true
    }

    /**
     * Shows the App Open Ad on cold launch or foreground resume when online and idle.
     * Respects Offline Party Mode isolation, shared full-screen ad lock, and cooldown.
     */
    fun showAppOpenAdIfAvailable(
        activity: Activity?,
        bypassCooldown: Boolean = false,
        onComplete: () -> Unit = {}
    ): Boolean {
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            onComplete()
            return false
        }
        if (!canServeAds() || isFullScreenAdsSuppressed || isShowingFullScreenAd.get()) {
            onComplete()
            return false
        }

        val now = SystemClock.elapsedRealtime()
        if (!bypassCooldown &&
            lastAppOpenShownElapsedMs > 0L &&
            (now - lastAppOpenShownElapsedMs) < MIN_APP_OPEN_INTERVAL_MS
        ) {
            onComplete()
            return false
        }

        if (!isAppOpenAdValid()) {
            loadedAppOpenAd = null
            _isAppOpenReady.value = false
            loadAppOpenAd()
            onComplete()
            return false
        }

        val ad = loadedAppOpenAd ?: run {
            onComplete()
            return false
        }

        loadedAppOpenAd = null
        _isAppOpenReady.value = false
        lastAppOpenShownElapsedMs = now
        isShowingFullScreenAd.set(true)

        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                isShowingFullScreenAd.set(false)
                onComplete()
                if (canServeAds()) {
                    loadAppOpenAd()
                }
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                isShowingFullScreenAd.set(false)
                _lastErrorMessage.value = adError.message
                onComplete()
                if (canServeAds()) {
                    loadAppOpenAd()
                }
            }
        }

        ad.show(activity)
        return true
    }

    fun release() {
        loadedInterstitial = null
        loadedAppOpenAd = null
        _isInterstitialReady.value = false
        _isAppOpenReady.value = false
        _nativeAd.value?.destroy()
        _nativeAd.value = null
    }

    companion object {
        const val MIN_INTERSTITIAL_INTERVAL_MS = 90_000L // 90s cooldown so users are never spammed
        const val MIN_APP_OPEN_INTERVAL_MS = 60_000L // 1 minute cooldown between App Open ads
        const val MIN_GAP_AFTER_APP_OPEN_MS = 45_000L // Never show Interstitial right after App Open
        const val NATIVE_REFRESH_INTERVAL_MS = 90_000L // Refresh cached Native Ad every 90s when online
        const val NATURAL_TRANSITION_STEP_THRESHOLD = 3 // Show natural-break Interstitial at most every 3 transitions
        private const val APP_OPEN_EXPIRATION_MS = 4L * 60L * 60L * 1000L // 4 hours per AdMob policy

        internal fun isAndroidEmulator(): Boolean {
            val fingerprint = Build.FINGERPRINT ?: return false
            val model = Build.MODEL.orEmpty()
            val manufacturer = Build.MANUFACTURER.orEmpty()
            val brand = Build.BRAND.orEmpty()
            val device = Build.DEVICE.orEmpty()
            val product = Build.PRODUCT.orEmpty()
            val hardware = Build.HARDWARE.orEmpty()
            return fingerprint.startsWith("generic") ||
                fingerprint.startsWith("unknown") ||
                model.contains("google_sdk") ||
                model.contains("Emulator", ignoreCase = true) ||
                model.contains("Android SDK built for", ignoreCase = true) ||
                manufacturer.contains("Genymotion", ignoreCase = true) ||
                (brand.startsWith("generic") && device.startsWith("generic")) ||
                product.contains("sdk_gphone", ignoreCase = true) ||
                product.contains("emulator", ignoreCase = true) ||
                product == "google_sdk" ||
                hardware.contains("goldfish", ignoreCase = true) ||
                hardware.contains("ranchu", ignoreCase = true)
        }
    }
}
