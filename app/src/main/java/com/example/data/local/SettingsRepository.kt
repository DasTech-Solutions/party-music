package com.example.data.local

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.model.AppSettings
import com.example.core.model.AudioQuality
import com.example.core.model.ConnectionMethod
import com.example.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.syncPartyDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "syncparty_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val AUDIO_QUALITY = stringPreferencesKey("audio_quality")
        val CONNECTION_METHOD = stringPreferencesKey("connection_method")
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val BACKGROUND_PLAYBACK = booleanPreferencesKey("background_playback")
        val AUDIO_BUFFER_MS = intPreferencesKey("audio_buffer_ms")
        val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
    }

    private val defaultDeviceName: String =
        "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}".trim()
            .ifBlank { "SyncParty Phone" }

    val settingsFlow: Flow<AppSettings> = context.syncPartyDataStore.data.map { prefs ->
        AppSettings(
            onboardingCompleted = prefs[Keys.ONBOARDING_DONE] ?: false,
            themeMode = prefs[Keys.THEME_MODE]?.let { name ->
                runCatching { ThemeMode.valueOf(name) }.getOrNull()
            } ?: ThemeMode.DARK,
            audioQuality = prefs[Keys.AUDIO_QUALITY]?.let { name ->
                runCatching { AudioQuality.valueOf(name) }.getOrNull()
            } ?: AudioQuality.BALANCED,
            preferredConnectionMethod = prefs[Keys.CONNECTION_METHOD]?.let { name ->
                runCatching { ConnectionMethod.valueOf(name) }.getOrNull()
            } ?: ConnectionMethod.LOCAL_HOTSPOT,
            deviceName = prefs[Keys.DEVICE_NAME]?.takeIf { it.isNotBlank() } ?: defaultDeviceName,
            autoReconnect = prefs[Keys.AUTO_RECONNECT] ?: true,
            backgroundPlayback = prefs[Keys.BACKGROUND_PLAYBACK] ?: true,
            audioBufferMs = (prefs[Keys.AUDIO_BUFFER_MS] ?: 450).coerceIn(200, 1500),
            notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true
        )
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.syncPartyDataStore.edit { it[Keys.ONBOARDING_DONE] = completed }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.syncPartyDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAudioQuality(quality: AudioQuality) {
        context.syncPartyDataStore.edit { it[Keys.AUDIO_QUALITY] = quality.name }
    }

    suspend fun setConnectionMethod(method: ConnectionMethod) {
        context.syncPartyDataStore.edit { it[Keys.CONNECTION_METHOD] = method.name }
    }

    suspend fun setDeviceName(name: String) {
        val clean = name.trim().take(32)
        if (clean.isNotEmpty()) {
            context.syncPartyDataStore.edit { it[Keys.DEVICE_NAME] = clean }
        }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        context.syncPartyDataStore.edit { it[Keys.AUTO_RECONNECT] = enabled }
    }

    suspend fun setBackgroundPlayback(enabled: Boolean) {
        context.syncPartyDataStore.edit { it[Keys.BACKGROUND_PLAYBACK] = enabled }
    }

    suspend fun setAudioBufferMs(bufferMs: Int) {
        context.syncPartyDataStore.edit { it[Keys.AUDIO_BUFFER_MS] = bufferMs.coerceIn(200, 1500) }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.syncPartyDataStore.edit { it[Keys.NOTIFICATIONS_ENABLED] = enabled }
    }
}
