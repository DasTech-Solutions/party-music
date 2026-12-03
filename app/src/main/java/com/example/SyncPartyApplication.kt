package com.example

import android.app.Application
import app.syncparty.dts.ads.manager.AdManager
import com.example.audio.player.SyncPartyPlayerEngine
import com.example.core.database.SyncPartyDatabase
import com.example.data.local.MusicLibraryRepository
import com.example.data.local.SettingsRepository
import com.example.network.client.GuestPartyClient
import com.example.network.discovery.PartyDiscoveryManager
import com.example.network.hotspot.HotspotManager
import com.example.network.server.HostPartyServer
import com.example.online.OnlineMusicManager
import com.example.sync.ClockSyncEngine

class SyncPartyAppContainer(application: Application) {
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
    val discoveryManager: PartyDiscoveryManager = PartyDiscoveryManager(application)
    val hostPartyServer: HostPartyServer = HostPartyServer(application)
    val guestPartyClient: GuestPartyClient = GuestPartyClient(clockSyncEngine)
    val playerEngine: SyncPartyPlayerEngine = SyncPartyPlayerEngine(application, clockSyncEngine)
    val onlineMusicManager: OnlineMusicManager = OnlineMusicManager(application)
    val adManager: AdManager = AdManager(application)
}

class SyncPartyApplication : Application() {
    lateinit var container: SyncPartyAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = SyncPartyAppContainer(this)
    }
}
