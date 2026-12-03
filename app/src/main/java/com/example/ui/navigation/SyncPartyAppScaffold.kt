package com.example.ui.navigation

import androidx.compose.foundation.layout.BoxWithConstraints
import app.syncparty.dts.ads.manager.AdState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.SyncPartyAppContainer
import com.example.core.model.PartyRole
import com.example.ui.SyncPartyViewModel
import com.example.ui.components.MiniPlayerBar
import com.example.ui.devices.ConnectedDevicesScreen
import com.example.ui.diagnostics.ConnectionDiagnosticsScreen
import com.example.ui.home.HomeDashboardScreen
import com.example.ui.library.MusicLibraryScreen
import com.example.ui.library.PlaylistScreen
import com.example.ui.onboarding.OnboardingScreen
import com.example.ui.onboarding.SplashScreen
import com.example.ui.online.OnlineMusicScreen
import com.example.ui.party.CreatePartyScreen
import com.example.ui.party.HotspotSetupScreen
import com.example.ui.party.JoinPartyScreen
import com.example.ui.party.QrCodeScreen
import com.example.ui.player.HostMusicPlayerScreen
import com.example.ui.player.ListenerMusicPlayerScreen
import com.example.ui.settings.AboutSyncPartyScreen
import com.example.ui.settings.PrivacyPolicyScreen
import com.example.ui.settings.SettingsScreen

private data class TopNavItem(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
    val testTag: String
)

@Composable
fun SyncPartyAppScaffold(
    container: SyncPartyAppContainer,
    viewModel: SyncPartyViewModel
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val role by viewModel.partyRole.collectAsStateWithLifecycle()
    val activeHostRoom by viewModel.activeHostRoom.collectAsStateWithLifecycle()
    val guestState by viewModel.guestConnectionState.collectAsStateWithLifecycle()
    val hotspotState by viewModel.hotspotState.collectAsStateWithLifecycle()
    val discoveredParties by viewModel.discoveredParties.collectAsStateWithLifecycle()
    val connectedDevices by viewModel.connectedDevices.collectAsStateWithLifecycle()
    val networkHealth by viewModel.networkHealth.collectAsStateWithLifecycle()
    val allTracks by viewModel.allTracks.collectAsStateWithLifecycle()
    val recentTracks by viewModel.recentTracks.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val localVolume by viewModel.localVolume.collectAsStateWithLifecycle()
    val diagnostics by viewModel.syncDiagnostics.collectAsStateWithLifecycle()
    val diagnosticLogs by viewModel.diagnosticLogs.collectAsStateWithLifecycle()
    val onlineState by viewModel.onlineState.collectAsStateWithLifecycle()
    val adState by viewModel.adState.collectAsStateWithLifecycle()
    val cacheSizeBytes by viewModel.cacheSizeBytes.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.userBannerMessage.collectAsStateWithLifecycle()

    LaunchedEffect(bannerMessage) {
        val msg = bannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearBannerMessage()
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val activePlayerRoute = if (role == PartyRole.LISTENER) {
        SyncPartyRoutes.LISTENER_PLAYER
    } else {
        SyncPartyRoutes.HOST_PLAYER
    }

    val topDestinations = remember(activePlayerRoute) {
        listOf(
            TopNavItem(SyncPartyRoutes.HOME, R.string.nav_home, Icons.Rounded.Home, "nav_home"),
            TopNavItem(SyncPartyRoutes.MUSIC_LIBRARY, R.string.nav_library, Icons.Rounded.LibraryMusic, "nav_library"),
            TopNavItem(activePlayerRoute, R.string.nav_party, Icons.Rounded.GraphicEq, "nav_party"),
            TopNavItem(SyncPartyRoutes.SETTINGS, R.string.nav_settings, Icons.Rounded.Settings, "nav_settings")
        )
    }

    val showChrome = currentRoute in setOf(
        SyncPartyRoutes.HOME,
        SyncPartyRoutes.MUSIC_LIBRARY,
        SyncPartyRoutes.SETTINGS
    )

    val showMiniPlayer = playbackState.currentTrack != null &&
        currentRoute !in setOf(
            SyncPartyRoutes.SPLASH,
            SyncPartyRoutes.ONBOARDING,
            SyncPartyRoutes.HOST_PLAYER,
            SyncPartyRoutes.LISTENER_PLAYER
        )

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 680.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (showChrome && useNavigationRail) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    topDestinations.forEach { item ->
                        NavigationRailItem(
                            selected = currentRoute == item.route,
                            onClick = { navigateTopLevel(item.route) },
                            icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                            label = { Text(stringResource(item.labelRes)) },
                            modifier = Modifier.testTag(item.testTag)
                        )
                    }
                }
            }

            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    Column {
                        if (showMiniPlayer) {
                            MiniPlayerBar(
                                playbackState = playbackState,
                                role = role,
                                onOpenPlayer = { navController.navigate(activePlayerRoute) },
                                onTogglePlayPause = { viewModel.toggleHostPlayPause() }
                            )
                        }
                        if (showChrome && !useNavigationRail) {
                            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                                topDestinations.forEach { item ->
                                    NavigationBarItem(
                                        selected = currentRoute == item.route,
                                        onClick = { navigateTopLevel(item.route) },
                                        icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                                        label = { Text(stringResource(item.labelRes)) },
                                        modifier = Modifier.testTag(item.testTag)
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                SyncPartyNavHost(
                    navController = navController,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    container = container,
                    viewModel = viewModel,
                    settings = settings,
                    role = role,
                    activeHostRoom = activeHostRoom,
                    guestState = guestState,
                    hotspotState = hotspotState,
                    discoveredParties = discoveredParties,
                    connectedDevices = connectedDevices,
                    networkHealth = networkHealth,
                    allTracks = allTracks,
                    recentTracks = recentTracks,
                    playlists = playlists,
                    playbackState = playbackState,
                    localVolume = localVolume,
                    diagnostics = diagnostics,
                    diagnosticLogs = diagnosticLogs,
                    onlineState = onlineState,
                    adState = adState,
                    cacheSizeBytes = cacheSizeBytes,
                    activePlayerRoute = activePlayerRoute
                )
            }
        }
    }
}

@Composable
private fun SyncPartyNavHost(
    navController: NavHostController,
    modifier: Modifier,
    container: SyncPartyAppContainer,
    viewModel: SyncPartyViewModel,
    settings: com.example.core.model.AppSettings,
    role: PartyRole,
    activeHostRoom: com.example.core.model.PartyRoom?,
    guestState: com.example.network.client.GuestConnectionState,
    hotspotState: com.example.network.hotspot.HotspotState,
    discoveredParties: List<com.example.core.model.DiscoveredParty>,
    connectedDevices: List<com.example.core.model.ConnectedDevice>,
    networkHealth: com.example.core.model.NetworkHealth,
    allTracks: List<com.example.core.model.Track>,
    recentTracks: List<com.example.core.model.Track>,
    playlists: List<com.example.core.model.Playlist>,
    playbackState: com.example.core.model.PlaybackState,
    localVolume: Float,
    diagnostics: com.example.core.model.SyncDiagnostics,
    diagnosticLogs: List<com.example.core.model.DiagnosticLogEntry>,
    onlineState: com.example.online.OnlineModuleState,
    adState: AdState,
    cacheSizeBytes: Long,
    activePlayerRoute: String
) {
    NavHost(
        navController = navController,
        startDestination = SyncPartyRoutes.SPLASH,
        modifier = modifier
    ) {
        composable(SyncPartyRoutes.SPLASH) {
            SplashScreen(
                onboardingCompleted = settings.onboardingCompleted,
                onNavigateToOnboarding = {
                    navController.navigate(SyncPartyRoutes.ONBOARDING) {
                        popUpTo(SyncPartyRoutes.SPLASH) { inclusive = true }
                    }
                },
                onNavigateToHome = {
                    navController.navigate(SyncPartyRoutes.HOME) {
                        popUpTo(SyncPartyRoutes.SPLASH) { inclusive = true }
                    }
                }
            )
        }

        composable(SyncPartyRoutes.ONBOARDING) {
            OnboardingScreen(
                onFinished = {
                    viewModel.completeOnboarding()
                    navController.navigate(SyncPartyRoutes.HOME) {
                        popUpTo(SyncPartyRoutes.ONBOARDING) { inclusive = true }
                    }
                }
            )
        }

        composable(SyncPartyRoutes.HOME) {
            HomeDashboardScreen(
                role = role,
                activeHostRoom = activeHostRoom,
                guestState = guestState,
                connectedDevices = connectedDevices,
                hotspotState = hotspotState,
                recentTracks = recentTracks,
                allTracksCount = allTracks.size,
                onlineState = onlineState,
                onCreateParty = { navController.navigate(SyncPartyRoutes.CREATE_PARTY) },
                onJoinParty = { navController.navigate(SyncPartyRoutes.JOIN_PARTY) },
                onOpenActivePlayer = { navController.navigate(activePlayerRoute) },
                onOpenDevices = { navController.navigate(SyncPartyRoutes.CONNECTED_DEVICES) },
                onOpenQrCode = { navController.navigate(SyncPartyRoutes.QR_CODE) },
                onOpenLibrary = { navController.navigate(SyncPartyRoutes.MUSIC_LIBRARY) },
                onOpenPlaylists = { navController.navigate(SyncPartyRoutes.PLAYLISTS) },
                onOpenHotspotSetup = { navController.navigate(SyncPartyRoutes.HOTSPOT_SETUP) },
                onOpenDiagnostics = { navController.navigate(SyncPartyRoutes.DIAGNOSTICS) },
                onOpenOnlineMusic = { navController.navigate(SyncPartyRoutes.ONLINE_MUSIC) },
                onOpenSettings = { navController.navigate(SyncPartyRoutes.SETTINGS) },
                onPlayTrack = { track ->
                    viewModel.playHostTrack(track, allTracks)
                    navController.navigate(SyncPartyRoutes.HOST_PLAYER)
                }
            )
        }

        composable(SyncPartyRoutes.CREATE_PARTY) {
            CreatePartyScreen(
                defaultHostName = settings.deviceName,
                hotspotState = hotspotState,
                activeHostRoom = activeHostRoom,
                onBack = { navController.popBackStack() },
                onRefreshNetwork = { viewModel.refreshNetworkInterface() },
                onOpenHotspotSetup = { navController.navigate(SyncPartyRoutes.HOTSPOT_SETUP) },
                onLaunchParty = { name, approval, code ->
                    viewModel.createPartyRoom(name, approval, code)
                },
                onCloseParty = { viewModel.leaveOrCloseParty() },
                onOpenQrCode = { navController.navigate(SyncPartyRoutes.QR_CODE) },
                onOpenHostPlayer = { navController.navigate(SyncPartyRoutes.HOST_PLAYER) }
            )
        }

        composable(SyncPartyRoutes.JOIN_PARTY) {
            JoinPartyScreen(
                discoveredParties = discoveredParties,
                guestState = guestState,
                onBack = { navController.popBackStack() },
                onStartDiscovery = { viewModel.startDiscoveryScan() },
                onStopDiscovery = { viewModel.stopDiscoveryScan() },
                onJoinManual = { ip, code -> viewModel.joinPartyManual(ip, code) },
                onJoinDiscovered = { party -> viewModel.joinPartyFromDiscovered(party) },
                onQrScanned = { raw -> viewModel.joinPartyFromQr(raw) != null },
                onOpenListenerPlayer = {
                    navController.navigate(SyncPartyRoutes.LISTENER_PLAYER) {
                        launchSingleTop = true
                    }
                },
                onDisconnect = { viewModel.leaveOrCloseParty() }
            )
        }

        composable(SyncPartyRoutes.HOTSPOT_SETUP) {
            HotspotSetupScreen(
                hotspotState = hotspotState,
                hotspotManager = container.hotspotManager,
                onBack = { navController.popBackStack() },
                onStartLocalHotspot = { viewModel.startLocalHotspot() },
                onStopLocalHotspot = { viewModel.stopLocalHotspot() },
                onRefreshInterface = { viewModel.refreshNetworkInterface() }
            )
        }

        composable(SyncPartyRoutes.QR_CODE) {
            QrCodeScreen(
                activeHostRoom = activeHostRoom,
                connectedCount = connectedDevices.size,
                onBack = { navController.popBackStack() },
                onOpenHostPlayer = { navController.navigate(SyncPartyRoutes.HOST_PLAYER) },
                onOpenConnectedDevices = { navController.navigate(SyncPartyRoutes.CONNECTED_DEVICES) },
                onCopySuccess = { viewModel.showMessage(it) }
            )
        }

        composable(SyncPartyRoutes.CONNECTED_DEVICES) {
            ConnectedDevicesScreen(
                activeHostRoom = activeHostRoom,
                devices = connectedDevices,
                networkHealth = networkHealth,
                onBack = { navController.popBackStack() },
                onApproveDevice = { viewModel.approveDevice(it) },
                onRemoveDevice = { viewModel.removeDevice(it) },
                onOpenQrCode = { navController.navigate(SyncPartyRoutes.QR_CODE) }
            )
        }

        composable(SyncPartyRoutes.MUSIC_LIBRARY) {
            MusicLibraryScreen(
                tracks = allTracks,
                playlists = playlists,
                currentTrackId = playbackState.currentTrack?.id,
                onBack = null,
                onImportAudioUris = { viewModel.importAudioUris(it) },
                onScanDeviceAudio = { viewModel.scanMediaStoreAudio() },
                onPlayTrack = { track, queue ->
                    viewModel.playHostTrack(track, queue)
                    navController.navigate(SyncPartyRoutes.HOST_PLAYER)
                },
                onRemoveTrack = { viewModel.removeTrack(it) },
                onAddTrackToPlaylist = { pid, tid -> viewModel.addTrackToPlaylist(pid, tid) },
                onOpenPlaylists = { navController.navigate(SyncPartyRoutes.PLAYLISTS) }
            )
        }

        composable(SyncPartyRoutes.PLAYLISTS) {
            PlaylistScreen(
                playlists = playlists,
                observePlaylistTracks = { viewModel.observePlaylistTracks(it) },
                onBack = { navController.popBackStack() },
                onCreatePlaylist = { n, d -> viewModel.createPlaylist(n, d) },
                onDeletePlaylist = { viewModel.deletePlaylist(it) },
                onRemoveTrackFromPlaylist = { pid, tid -> viewModel.removeTrackFromPlaylist(pid, tid) },
                onPlayTrack = { track, queue ->
                    viewModel.playHostTrack(track, queue)
                    navController.navigate(SyncPartyRoutes.HOST_PLAYER)
                }
            )
        }

        composable(SyncPartyRoutes.HOST_PLAYER) {
            HostMusicPlayerScreen(
                activeHostRoom = activeHostRoom,
                connectedDeviceCount = connectedDevices.size,
                playbackState = playbackState,
                localVolume = localVolume,
                onBack = { navController.popBackStack() },
                onTogglePlayPause = { viewModel.toggleHostPlayPause() },
                onSkipNext = { viewModel.skipNext() },
                onSkipPrevious = { viewModel.skipPrevious() },
                onSeekTo = { viewModel.seekHostTo(it) },
                onToggleShuffle = { viewModel.toggleShuffle() },
                onCycleRepeat = { viewModel.cycleRepeatMode() },
                onVolumeChange = { viewModel.setMasterVolume(it) },
                onOpenLibrary = { navController.navigate(SyncPartyRoutes.MUSIC_LIBRARY) },
                onOpenDevices = { navController.navigate(SyncPartyRoutes.CONNECTED_DEVICES) },
                onOpenQrCode = { navController.navigate(SyncPartyRoutes.QR_CODE) },
                onOpenDiagnostics = { navController.navigate(SyncPartyRoutes.DIAGNOSTICS) },
                onCloseParty = {
                    viewModel.leaveOrCloseParty()
                    navController.navigate(SyncPartyRoutes.HOME) {
                        popUpTo(SyncPartyRoutes.HOME) { inclusive = true }
                    }
                }
            )
        }

        composable(SyncPartyRoutes.LISTENER_PLAYER) {
            ListenerMusicPlayerScreen(
                guestState = guestState,
                playbackState = playbackState,
                diagnostics = diagnostics,
                localVolume = localVolume,
                onBack = { navController.popBackStack() },
                onVolumeChange = { viewModel.setLocalVolume(it) },
                onForceResync = { viewModel.forceGuestResync() },
                onOpenDiagnostics = { navController.navigate(SyncPartyRoutes.DIAGNOSTICS) },
                onLeaveParty = {
                    viewModel.leaveOrCloseParty()
                    navController.navigate(SyncPartyRoutes.HOME) {
                        popUpTo(SyncPartyRoutes.HOME) { inclusive = true }
                    }
                }
            )
        }

        composable(SyncPartyRoutes.DIAGNOSTICS) {
            ConnectionDiagnosticsScreen(
                diagnostics = diagnostics,
                networkHealth = networkHealth,
                logs = diagnosticLogs,
                onBack = { navController.popBackStack() },
                onClearLogs = { viewModel.clearDiagnosticLogs() }
            )
        }

        composable(SyncPartyRoutes.SETTINGS) {
            SettingsScreen(
                settings = settings,
                hotspotState = hotspotState,
                cacheSizeBytes = cacheSizeBytes,
                onBack = null,
                onUpdateTheme = { viewModel.updateThemeMode(it) },
                onUpdateAudioQuality = { viewModel.updateAudioQuality(it) },
                onUpdateConnectionMethod = { viewModel.updateConnectionMethod(it) },
                onUpdateDeviceName = { viewModel.updateDeviceName(it) },
                onUpdateAutoReconnect = { viewModel.updateAutoReconnect(it) },
                onUpdateBackgroundPlayback = { viewModel.updateBackgroundPlayback(it) },
                onUpdateAudioBufferMs = { viewModel.updateAudioBufferMs(it) },
                onUpdateNotifications = { viewModel.updateNotificationsEnabled(it) },
                onRefreshCacheSize = { viewModel.refreshCacheSize() },
                onClearCache = { viewModel.clearLocalCache() },
                onOpenHotspotSetup = { navController.navigate(SyncPartyRoutes.HOTSPOT_SETUP) },
                onOpenPrivacyPolicy = { navController.navigate(SyncPartyRoutes.PRIVACY_POLICY) },
                onOpenAbout = { navController.navigate(SyncPartyRoutes.ABOUT) }
            )
        }

        composable(SyncPartyRoutes.ABOUT) {
            AboutSyncPartyScreen(onBack = { navController.popBackStack() })
        }

        composable(SyncPartyRoutes.PRIVACY_POLICY) {
            PrivacyPolicyScreen(onBack = { navController.popBackStack() })
        }

        composable(SyncPartyRoutes.ONLINE_MUSIC) {
            OnlineMusicScreen(
                onlineState = onlineState,
                adState = adState,
                onBack = { navController.popBackStack() },
                onRefreshConnectivity = { viewModel.refreshOnlineStatus() },
                onLoadBanner = { viewModel.loadBannerAd() },
                onLoadInterstitial = { viewModel.loadInterstitialAd() }
            )
        }
    }
}
