package com.example.ui.navigation

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalSyncPartyDimens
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
import com.example.ui.components.AdaptiveBannerAdSlot
import com.example.ui.components.MiniPlayerBar
import com.example.ui.components.findActivity
import com.google.android.gms.ads.nativead.NativeAd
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
    val wifiQuickConnectState by viewModel.wifiQuickConnectState.collectAsStateWithLifecycle()
    val pendingQrPayload by viewModel.pendingQrPayload.collectAsStateWithLifecycle()
    val wifiDirectState by viewModel.wifiDirectState.collectAsStateWithLifecycle()
    val discoveredParties by viewModel.discoveredParties.collectAsStateWithLifecycle()
    val connectedDevices by viewModel.connectedDevices.collectAsStateWithLifecycle()
    val sharedGuestTracks by viewModel.sharedGuestTracks.collectAsStateWithLifecycle()
    val guestUploadState by viewModel.guestUploadState.collectAsStateWithLifecycle()
    val networkHealth by viewModel.networkHealth.collectAsStateWithLifecycle()
    val allTracks by viewModel.allTracks.collectAsStateWithLifecycle()
    val recentTracks by viewModel.recentTracks.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val localVolume by viewModel.localVolume.collectAsStateWithLifecycle()
    val diagnostics by viewModel.syncDiagnostics.collectAsStateWithLifecycle()
    val diagnosticLogs by viewModel.diagnosticLogs.collectAsStateWithLifecycle()
    val onlineState by viewModel.onlineState.collectAsStateWithLifecycle()
    val selectedRadioCategory by viewModel.selectedRadioCategory.collectAsStateWithLifecycle()
    val radioSearchQuery by viewModel.radioSearchQuery.collectAsStateWithLifecycle()
    val radioCatalogState by viewModel.radioCatalogState.collectAsStateWithLifecycle()
    val nativeAd by viewModel.nativeAd.collectAsStateWithLifecycle()
    val isPassiveAdsEligible by viewModel.isPassiveAdsEligible.collectAsStateWithLifecycle()
    val isAdsEligible by viewModel.isAdsEligible.collectAsStateWithLifecycle()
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

    val dimens = LocalSyncPartyDimens.current

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 640.dp

        Row(modifier = Modifier.fillMaxSize()) {
            if (showChrome && useNavigationRail) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                    topDestinations.forEach { item ->
                        NavigationRailItem(
                            selected = currentRoute == item.route,
                            onClick = { navigateTopLevel(item.route) },
                            icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                            label = {
                                Text(
                                    text = stringResource(item.labelRes),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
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
                    val showAnchoredBanner = isPassiveAdsEligible && currentRoute in setOf(
                        SyncPartyRoutes.HOME,
                        SyncPartyRoutes.MUSIC_LIBRARY,
                        SyncPartyRoutes.PLAYLISTS,
                        SyncPartyRoutes.CREATE_PARTY,
                        SyncPartyRoutes.JOIN_PARTY,
                        SyncPartyRoutes.QR_CODE,
                        SyncPartyRoutes.CONNECTED_DEVICES,
                        SyncPartyRoutes.HOST_PLAYER,
                        SyncPartyRoutes.LISTENER_PLAYER,
                        SyncPartyRoutes.ONLINE_MUSIC,
                        SyncPartyRoutes.HOTSPOT_SETUP,
                        SyncPartyRoutes.DIAGNOSTICS,
                        SyncPartyRoutes.SETTINGS,
                        SyncPartyRoutes.ABOUT
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (showMiniPlayer) {
                            MiniPlayerBar(
                                playbackState = playbackState,
                                role = role,
                                onOpenPlayer = { navController.navigate(activePlayerRoute) },
                                onTogglePlayPause = { viewModel.toggleHostPlayPause() },
                                modifier = Modifier.widthIn(max = dimens.contentMaxWidth)
                            )
                        }
                        if (showAnchoredBanner) {
                            AdaptiveBannerAdSlot(
                                adUnitId = viewModel.bannerAdUnitId,
                                enabled = true,
                                onLoadResult = { ok, err -> viewModel.onBannerLoadResult(ok, err) },
                                modifier = if (!showChrome || useNavigationRail) {
                                    Modifier.navigationBarsPadding()
                                } else {
                                    Modifier
                                },
                                testTagName = "scaffold_adaptive_banner"
                            )
                        }
                        if (showChrome && !useNavigationRail) {
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 2.dp
                            ) {
                                topDestinations.forEach { item ->
                                    NavigationBarItem(
                                        selected = currentRoute == item.route,
                                        onClick = { navigateTopLevel(item.route) },
                                        icon = { Icon(item.icon, contentDescription = stringResource(item.labelRes)) },
                                        label = {
                                            Text(
                                                text = stringResource(item.labelRes),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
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
                    wifiQuickConnectState = wifiQuickConnectState,
                    pendingQrPayload = pendingQrPayload,
                    wifiDirectState = wifiDirectState,
                    discoveredParties = discoveredParties,
                    connectedDevices = connectedDevices,
                    sharedGuestTracks = sharedGuestTracks,
                    guestUploadState = guestUploadState,
                    networkHealth = networkHealth,
                    allTracks = allTracks,
                    recentTracks = recentTracks,
                    playlists = playlists,
                    playbackState = playbackState,
                    localVolume = localVolume,
                    diagnostics = diagnostics,
                    diagnosticLogs = diagnosticLogs,
                    onlineState = onlineState,
                    selectedRadioCategory = selectedRadioCategory,
                    radioSearchQuery = radioSearchQuery,
                    radioCatalogState = radioCatalogState,
                    nativeAd = nativeAd,
                    isPassiveAdsEligible = isPassiveAdsEligible,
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
    wifiQuickConnectState: com.example.network.hotspot.WifiQuickConnectState,
    pendingQrPayload: com.example.core.model.QrJoinPayload?,
    wifiDirectState: com.example.core.model.WifiDirectState,
    discoveredParties: List<com.example.core.model.DiscoveredParty>,
    connectedDevices: List<com.example.core.model.ConnectedDevice>,
    sharedGuestTracks: List<com.example.core.model.Track>,
    guestUploadState: com.example.network.client.GuestSongUploadState,
    networkHealth: com.example.core.model.NetworkHealth,
    allTracks: List<com.example.core.model.Track>,
    recentTracks: List<com.example.core.model.Track>,
    playlists: List<com.example.core.model.Playlist>,
    playbackState: com.example.core.model.PlaybackState,
    localVolume: Float,
    diagnostics: com.example.core.model.SyncDiagnostics,
    diagnosticLogs: List<com.example.core.model.DiagnosticLogEntry>,
    onlineState: com.example.online.OnlineModuleState,
    selectedRadioCategory: com.example.online.RadioCategory,
    radioSearchQuery: String,
    radioCatalogState: com.example.online.RadioCatalogState,
    nativeAd: NativeAd?,
    isPassiveAdsEligible: Boolean,
    cacheSizeBytes: Long,
    activePlayerRoute: String
) {
    val activity = LocalContext.current.findActivity()
    val navigateWithNaturalPacing: (String) -> Unit = { destination ->
        viewModel.onNaturalBrowseTransition(activity) {
            navController.navigate(destination)
        }
    }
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
                nativeAd = nativeAd,
                adsEnabled = isPassiveAdsEligible,
                onCreateParty = { navController.navigate(SyncPartyRoutes.CREATE_PARTY) },
                onJoinParty = { navController.navigate(SyncPartyRoutes.JOIN_PARTY) },
                onQuickScan = { navController.navigate(SyncPartyRoutes.JOIN_PARTY_QUICK_SCAN) },
                onOpenActivePlayer = { navController.navigate(activePlayerRoute) },
                onOpenDevices = { navigateWithNaturalPacing(SyncPartyRoutes.CONNECTED_DEVICES) },
                onOpenQrCode = { navController.navigate(SyncPartyRoutes.QR_CODE) },
                onOpenLibrary = { navigateWithNaturalPacing(SyncPartyRoutes.MUSIC_LIBRARY) },
                onOpenPlaylists = { navigateWithNaturalPacing(SyncPartyRoutes.PLAYLISTS) },
                onOpenOnlineMusic = { navigateWithNaturalPacing(SyncPartyRoutes.ONLINE_MUSIC) },
                onOpenSettings = { navigateWithNaturalPacing(SyncPartyRoutes.SETTINGS) },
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
                hotspotManager = container.hotspotManager,
                wifiDirectState = wifiDirectState,
                activeHostRoom = activeHostRoom,
                onBack = { navController.popBackStack() },
                onRefreshNetwork = { viewModel.refreshNetworkInterface() },
                onOpenHotspotSetup = { navController.navigate(SyncPartyRoutes.HOTSPOT_SETUP) },
                onStartLocalHotspot = { viewModel.startLocalHotspot() },
                onStopLocalHotspot = { viewModel.stopLocalHotspot() },
                onStartWifiDirectGroup = { viewModel.startWifiDirectHostGroup() },
                onStopWifiDirectGroup = { viewModel.stopWifiDirectGroup() },
                onLaunchParty = { name, approval, code, ssid, pass ->
                    viewModel.createPartyRoom(name, approval, code, ssid, pass)
                },
                onCloseParty = { viewModel.leaveOrCloseParty() },
                onOpenQrCode = { navController.navigate(SyncPartyRoutes.QR_CODE) },
                onOpenHostPlayer = { navController.navigate(SyncPartyRoutes.HOST_PLAYER) }
            )
        }

        composable(SyncPartyRoutes.JOIN_PARTY) {
            JoinPartyScreen(
                discoveredParties = discoveredParties,
                hotspotState = hotspotState,
                wifiQuickConnectState = wifiQuickConnectState,
                hotspotManager = container.hotspotManager,
                wifiDirectState = wifiDirectState,
                guestState = guestState,
                pendingQrPayload = pendingQrPayload,
                autoOpenScanner = false,
                onBack = { navController.popBackStack() },
                onRefreshNetwork = { viewModel.refreshNetworkInterface() },
                onStartDiscovery = { viewModel.startDiscoveryScan() },
                onStopDiscovery = { viewModel.stopDiscoveryScan() },
                onStartWifiDirectScan = { viewModel.startWifiDirectDiscovery() },
                onStopWifiDirectScan = { viewModel.stopWifiDirectDiscovery() },
                onConnectWifiDirectPeer = { peer -> viewModel.connectToWifiDirectPeer(peer) },
                onDisconnectWifiDirect = { viewModel.stopWifiDirectGroup() },
                onJoinManual = { ip, code -> viewModel.joinPartyManual(ip, code) },
                onJoinDiscovered = { party -> viewModel.joinPartyFromDiscovered(party) },
                onQrScanned = { raw -> viewModel.joinPartyFromQr(raw) != null },
                onRetryPendingQrDirect = { silent -> viewModel.retryPendingQrDirectJoin(silentIfUnreachable = silent) },
                onRetryPendingQrQuickWifi = { viewModel.retryPendingQrQuickWifi() },
                onCopyFeedback = { msg -> viewModel.showMessage(msg) },
                onOpenListenerPlayer = {
                    navController.navigate(SyncPartyRoutes.LISTENER_PLAYER) {
                        launchSingleTop = true
                    }
                },
                onDisconnect = { viewModel.leaveOrCloseParty() }
            )
        }

        composable(SyncPartyRoutes.JOIN_PARTY_QUICK_SCAN) {
            JoinPartyScreen(
                discoveredParties = discoveredParties,
                hotspotState = hotspotState,
                wifiQuickConnectState = wifiQuickConnectState,
                hotspotManager = container.hotspotManager,
                wifiDirectState = wifiDirectState,
                guestState = guestState,
                pendingQrPayload = pendingQrPayload,
                autoOpenScanner = true,
                onBack = { navController.popBackStack() },
                onRefreshNetwork = { viewModel.refreshNetworkInterface() },
                onStartDiscovery = { viewModel.startDiscoveryScan() },
                onStopDiscovery = { viewModel.stopDiscoveryScan() },
                onStartWifiDirectScan = { viewModel.startWifiDirectDiscovery() },
                onStopWifiDirectScan = { viewModel.stopWifiDirectDiscovery() },
                onConnectWifiDirectPeer = { peer -> viewModel.connectToWifiDirectPeer(peer) },
                onDisconnectWifiDirect = { viewModel.stopWifiDirectGroup() },
                onJoinManual = { ip, code -> viewModel.joinPartyManual(ip, code) },
                onJoinDiscovered = { party -> viewModel.joinPartyFromDiscovered(party) },
                onQrScanned = { raw -> viewModel.joinPartyFromQr(raw) != null },
                onRetryPendingQrDirect = { silent -> viewModel.retryPendingQrDirectJoin(silentIfUnreachable = silent) },
                onRetryPendingQrQuickWifi = { viewModel.retryPendingQrQuickWifi() },
                onCopyFeedback = { msg -> viewModel.showMessage(msg) },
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
                wifiDirectState = wifiDirectState,
                hotspotManager = container.hotspotManager,
                onBack = { navController.popBackStack() },
                onStartLocalHotspot = { viewModel.startLocalHotspot() },
                onStopLocalHotspot = { viewModel.stopLocalHotspot() },
                onStartWifiDirectGroup = { viewModel.startWifiDirectHostGroup() },
                onStopWifiDirectGroup = { viewModel.stopWifiDirectGroup() },
                onRefreshInterface = { viewModel.refreshNetworkInterface() }
            )
        }

        composable(SyncPartyRoutes.QR_CODE) {
            QrCodeScreen(
                activeHostRoom = activeHostRoom,
                connectedCount = connectedDevices.size,
                onBack = { navController.popBackStack() },
                onStartLocalHotspot = { viewModel.startLocalHotspot() },
                onRefreshNetwork = { viewModel.refreshNetworkInterface() },
                onOpenHotspotSettings = { navController.navigate(SyncPartyRoutes.HOTSPOT_SETUP) },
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
                nativeAd = nativeAd,
                adsEnabled = isPassiveAdsEligible,
                onBack = null,
                onImportAudioUris = { viewModel.importAudioUris(it) },
                onScanDeviceAudio = { viewModel.scanMediaStoreAudio() },
                onPlayTrack = { track, queue ->
                    viewModel.playHostTrack(track, queue)
                    navController.navigate(SyncPartyRoutes.HOST_PLAYER)
                },
                onRemoveTrack = { viewModel.removeTrack(it) },
                onAddTrackToPlaylist = { pid, tid -> viewModel.addTrackToPlaylist(pid, tid) },
                onOpenPlaylists = { navigateWithNaturalPacing(SyncPartyRoutes.PLAYLISTS) }
            )
        }

        composable(SyncPartyRoutes.PLAYLISTS) {
            PlaylistScreen(
                playlists = playlists,
                nativeAd = nativeAd,
                adsEnabled = isPassiveAdsEligible,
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
                sharedGuestTracks = sharedGuestTracks,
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
                onPlaySharedTrack = { viewModel.playSharedGuestTrack(it) },
                onOpenLibrary = { navController.navigate(SyncPartyRoutes.MUSIC_LIBRARY) },
                onOpenRadioList = { navController.navigate(SyncPartyRoutes.ONLINE_MUSIC) },
                onOpenDevices = { navController.navigate(SyncPartyRoutes.CONNECTED_DEVICES) },
                onOpenQrCode = { navController.navigate(SyncPartyRoutes.QR_CODE) },
                onOpenDiagnostics = { navController.navigate(SyncPartyRoutes.DIAGNOSTICS) },
                onCloseParty = {
                    viewModel.leaveOrCloseParty()
                    navController.navigate(SyncPartyRoutes.HOME) {
                        popUpTo(SyncPartyRoutes.HOME) { inclusive = true }
                    }
                    viewModel.showInterstitialIfReady(activity)
                }
            )
        }

        composable(SyncPartyRoutes.LISTENER_PLAYER) {
            ListenerMusicPlayerScreen(
                guestState = guestState,
                playbackState = playbackState,
                diagnostics = diagnostics,
                localVolume = localVolume,
                uploadState = guestUploadState,
                onBack = { navController.popBackStack() },
                onVolumeChange = { viewModel.setLocalVolume(it) },
                onSendSongToHost = { uri -> viewModel.uploadSongToHost(uri) },
                onForceResync = { viewModel.forceGuestResync() },
                onOpenDiagnostics = { navController.navigate(SyncPartyRoutes.DIAGNOSTICS) },
                onLeaveParty = {
                    viewModel.leaveOrCloseParty()
                    navController.navigate(SyncPartyRoutes.HOME) {
                        popUpTo(SyncPartyRoutes.HOME) { inclusive = true }
                    }
                    viewModel.showInterstitialIfReady(activity)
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
                selectedCategory = selectedRadioCategory,
                searchQuery = radioSearchQuery,
                radioState = radioCatalogState,
                currentPlayingTrackId = playbackState.currentTrack?.id,
                isHostPartyActive = role == PartyRole.HOST,
                nativeAd = nativeAd,
                adsEnabled = isPassiveAdsEligible,
                onBack = { navController.popBackStack() },
                onRefreshConnectivity = { viewModel.refreshOnlineStatus() },
                onSelectCategory = { viewModel.loadRadioCategory(it) },
                onSearchQueryChange = { viewModel.updateRadioSearchQuery(it) },
                onSearchSubmit = { viewModel.searchRadioStations() },
                onPlayStation = { station ->
                    viewModel.playRadioStation(station)
                    if (!navController.popBackStack(SyncPartyRoutes.HOST_PLAYER, inclusive = false)) {
                        navController.navigate(SyncPartyRoutes.HOST_PLAYER) {
                            launchSingleTop = true
                        }
                    }
                }
            )
        }
    }
}
