package com.example

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import app.syncparty.dts.ads.manager.AdManager
import java.lang.ref.WeakReference
import com.example.audio.cache.GuestTrackCacheManager
import com.example.audio.player.SyncPartyPlayerEngine
import com.example.audio.receiver.ClientAudioReceiver
import com.example.core.database.SyncPartyDatabase
import com.example.data.local.MusicLibraryRepository
import com.example.data.local.SettingsRepository
import com.example.network.client.GuestPartyClient
import com.example.network.discovery.PartyDiscoveryManager
import com.example.network.hotspot.HotspotManager
import com.example.network.p2p.WifiDirectP2pManager
import com.example.network.server.HostPartyServer
import com.example.online.OnlineMusicManager
import com.example.sync.ClockSyncEngine

class SyncPartyAppContainer(application: Application) {
    val appContext: Application = application
    val database: SyncPartyDatabase = SyncPartyDatabase.getInstance(application)
    val settingsRepository: SettingsRepository = SettingsRepository(application)
    val musicLibraryRepository: MusicLibraryRepository = MusicLibraryRepository(
        context = application,
        trackDao = database.trackDao(),
        playlistDao = database.playlistDao(),
        recentPartyDao = database.recentPartyDao()
    )
    val clockSyncEngine: ClockSyncEngine = ClockSyncEngine()
    val hotspotManager: HotspotManager = HotspotManager(application)
    val wifiDirectManager: WifiDirectP2pManager = WifiDirectP2pManager(application)
    val discoveryManager: PartyDiscoveryManager = PartyDiscoveryManager(application)
    val hostPartyServer: HostPartyServer = HostPartyServer(application)
    val guestPartyClient: GuestPartyClient = GuestPartyClient(
        clockSyncEngine = clockSyncEngine,
        wifiNetworkProvider = { hotspotManager.bindProcessToActiveWifi() }
    )
    val guestTrackCacheManager: GuestTrackCacheManager = GuestTrackCacheManager(application)
    val playerEngine: SyncPartyPlayerEngine = SyncPartyPlayerEngine(
        context = application,
        clockSyncEngine = clockSyncEngine,
        trackCacheManager = guestTrackCacheManager,
        wifiNetworkProvider = { hotspotManager.bindProcessToActiveWifi() }
    )
    val clientAudioReceiver: ClientAudioReceiver = ClientAudioReceiver(playerEngine)
    val onlineMusicManager: OnlineMusicManager = OnlineMusicManager(application)
    val adManager: AdManager = AdManager(application)
}

class SyncPartyApplication : Application(), Application.ActivityLifecycleCallbacks {
    lateinit var container: SyncPartyAppContainer
        private set

    private var currentActivityRef: WeakReference<Activity>? = null
    private var startedActivityCount: Int = 0
    private var backgroundedAtElapsedMs: Long = 0L
    private var coldStartHandled: Boolean = false
    private var appLaunchElapsedMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        container = SyncPartyAppContainer(this)
        appLaunchElapsedMs = SystemClock.elapsedRealtime()
        registerActivityLifecycleCallbacks(this)
    }

    private fun isAdSdkActivity(activity: Activity): Boolean {
        val name = activity.javaClass.name
        return name.startsWith("com.google.android.gms.ads.")
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

    override fun onActivityStarted(activity: Activity) {
        if (isAdSdkActivity(activity)) return
        val wasInBackground = startedActivityCount == 0
        startedActivityCount++
        currentActivityRef = WeakReference(activity)

        if (!coldStartHandled) {
            coldStartHandled = true
            container.adManager.loadAppOpenAd {
                val active = currentActivityRef?.get()
                val withinColdStartWindow =
                    (SystemClock.elapsedRealtime() - appLaunchElapsedMs) <= COLD_START_SHOW_WINDOW_MS
                if (active != null && withinColdStartWindow && startedActivityCount > 0) {
                    container.adManager.showAppOpenAdIfAvailable(active, bypassCooldown = true)
                }
            }
        } else if (wasInBackground) {
            val awayDurationMs = SystemClock.elapsedRealtime() - backgroundedAtElapsedMs
            if (backgroundedAtElapsedMs > 0L && awayDurationMs >= MIN_BACKGROUND_AWAY_MS) {
                container.adManager.showAppOpenAdIfAvailable(activity)
            } else if (container.adManager.canServeAds()) {
                container.adManager.loadAppOpenAd()
            }
        }
    }

    override fun onActivityResumed(activity: Activity) {
        if (!isAdSdkActivity(activity)) {
            currentActivityRef = WeakReference(activity)
        }
    }

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) {
        if (isAdSdkActivity(activity)) return
        startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
        if (startedActivityCount == 0) {
            backgroundedAtElapsedMs = SystemClock.elapsedRealtime()
        }
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    override fun onActivityDestroyed(activity: Activity) {
        if (currentActivityRef?.get() === activity) {
            currentActivityRef = null
        }
    }

    companion object {
        private const val COLD_START_SHOW_WINDOW_MS = 6_000L
        private const val MIN_BACKGROUND_AWAY_MS = 4_000L
    }
}
