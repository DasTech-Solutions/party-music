package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.SyncPartyViewModel
import com.example.ui.navigation.SyncPartyAppScaffold
import com.example.ui.theme.SyncPartyTheme
import com.google.android.gms.ads.MobileAds

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Initialize Google Mobile Ads SDK
        MobileAds.initialize(this) {}

        val appContainer = (application as SyncPartyApplication).container

        setContent {
            val viewModel: SyncPartyViewModel = viewModel(
                factory = SyncPartyViewModel.factory(appContainer)
            )
            val settings by viewModel.settings.collectAsStateWithLifecycle()

            SyncPartyTheme(themeMode = settings.themeMode) {
                SyncPartyAppScaffold(
                    container = appContainer,
                    viewModel = viewModel
                )
            }
        }
    }
}
